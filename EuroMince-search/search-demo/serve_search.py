"""Local search API for the frontend demo. Standard library HTTP, no new dependencies.

    python serve_search.py --port 8787

GET /api/search?q=<text>&mode=ai|hybrid|rerank|experimental returns up to 5 coins as JSON.
  ai      the trained generator's picks, in its order
  hybrid  the generator's picks fused with BM25 (reciprocal rank fusion, k=60)
  rerank  the pipeline in pipeline.py: BM25 (and the generator, if --generator-k is above 0)
          fill a pool that the embedding reranker orders by cosine. --rerank yesno switches
          to the yes/no LLM reranker.
  experimental  Searcher.experimental() in pipeline.py: embedding + BM25 pick 10 coins, the
          generator reorders them. Each result carries "score", the reranker's probability.

Each answer has "lang": "sk" or "en", the language detected for the query (language.py).
Results for a Slovak query carry Slovak descriptions (translations/descriptions-sk.jsonl, made by
translate.py --descriptions) when that file has them. With --slovak-only every query is treated
as Slovak. Slovak queries are translated into English with opus-mt on the CPU (translate_opus.py);
--translate 0 turns it off.

Add &stream=1 to get one JSON line per stage as soon as it is ready:
  {"stage": "keyword", ...}  BM25 alone, a few milliseconds after the request
  {"stage": "ai", ...}       the generator fused with BM25 (rerank mode only)
  {"stage": "candidates", ...}  embedding + BM25, before the reranker (experimental mode only)
  {"stage": "final", ...}    the answer for the mode
The page shows each stage as it arrives, so it never waits on the slowest model.

Only the newest query runs. When a new query arrives, the pending one is dropped and a
running one stops after its current step. Dropped requests get HTTP 409, or a stream that ends.
Finished answers are cached, so a repeated query returns at once.
"""

import argparse
import collections
import json
import os
import queue
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import mlx.core as mx  # noqa: E402

from ask_mlx import Cancelled  # noqa: E402
from language import Detector  # noqa: E402
from make_pairs import load_coins  # noqa: E402
from pipeline import TOP, Config, Searcher, add_config_args, fuse, make_retriever  # noqa: E402
from translate import load_slovak_descriptions  # noqa: E402

DATA_DIR = os.path.join(HERE, "..", "data")
MODES = ("ai", "hybrid", "rerank", "experimental")
AI_K = 20  # names the generator returns in the ai and hybrid modes
REQUEST_TIMEOUT_S = 120
CACHE_SIZE = 256


class Job:
    def __init__(self, query, mode, keyword, lang):
        self.query = query
        self.mode = mode
        self.keyword = keyword  # BM25 product IDs, computed before the job is queued
        self.lang = lang
        self.cancelled = False
        self.events = queue.Queue()  # (stage, body) pairs, then None when the job ends
        self.final = None
        self.error = None
        self.timings = {}

    def emit(self, stage, body):
        if stage == "final":
            self.final = body
        self.events.put((stage, body))

    def close(self):
        self.events.put(None)


class Worker(threading.Thread):
    """Owns every MLX call.

    MLX streams are per thread, so the models load and run on this thread only.
    The worker runs the newest pending job and cancels anything older.
    """

    def __init__(self, args):
        super().__init__(daemon=True)
        self.args = args
        self.loaded = threading.Event()
        self.load_error = None
        self.cond = threading.Condition()
        self.pending = None
        self.running = None

    def submit(self, job):
        with self.cond:
            self._cancel_locked()
            self.pending = job
            self.cond.notify()
        return job

    def cancel_all(self):
        with self.cond:
            self._cancel_locked()

    def _cancel_locked(self):
        if self.pending is not None:
            self.pending.cancelled = True
            self.pending.close()
            self.pending = None
        if self.running is not None:
            self.running.cancelled = True

    def load(self):
        cap = int(self.args.cap_gb * 2**30)
        mx.set_memory_limit(cap)
        # Freed GPU buffers are kept for reuse up to this size; the rest goes back to macOS.
        mx.set_cache_limit(min(cap // 4, 512 * 2**20))
        print(f"loading models: {self.app.config}", flush=True)
        self.searcher = Searcher(self.app.coins, self.app.config, retriever=self.app.retriever, load_generator=True)
        # Throwaway queries compile the GPU kernels, so the first real search is not slow.
        self.searcher.warm_up()
        self.searcher.search("minca", lang="sk")
        self.searcher.experimental("minca", lang="sk")
        self.searcher.asker.ask("warm up", k=AI_K)

    def run(self):
        try:
            self.load()
        except Exception as error:
            self.load_error = error
            self.loaded.set()
            return
        self.loaded.set()

        while True:
            with self.cond:
                while self.pending is None:
                    self.cond.wait()
                job = self.pending
                self.pending = None
                self.running = job
            try:
                self.answer(job)
            except Cancelled:
                job.cancelled = True
            except Exception as error:
                job.error = str(error)
            finally:
                with self.cond:
                    self.running = None
                job.close()

    def answer(self, job):
        app, searcher, is_cancelled = self.app, self.searcher, (lambda: job.cancelled)
        if is_cancelled():
            raise Cancelled("superseded")
        if job.mode == "rerank":
            def emit(stage, pids):
                if stage != "keyword":  # the request thread already sent the keyword stage
                    job.emit(stage, app.body(pids, job.mode, job.lang))

            result = searcher.search(job.query, keyword=job.keyword, lang=job.lang, emit=emit, is_cancelled=is_cancelled)
            job.timings.update((k, v) for k, v in result["timings"].items() if k != "total")
            return
        if job.mode == "experimental":
            def emit(stage, pids, scores=None):
                if stage != "keyword":
                    job.emit(stage, app.body(pids, job.mode, job.lang, scores))

            result = searcher.experimental(job.query, keyword=job.keyword, lang=job.lang, emit=emit,
                                           is_cancelled=is_cancelled)
            job.timings.update((k, v) for k, v in result["timings"].items() if k != "total")
            return

        english, keyword = job.query, job.keyword
        if job.lang == "sk" and searcher.translator is not None:
            started = time.perf_counter()
            english = searcher.to_english(job.query)
            keyword = searcher.keyword(f"{job.query} {english}")
            job.timings["translate"] = time.perf_counter() - started
        started = time.perf_counter()
        names = [name for name, _ in searcher.asker.ask(english, k=AI_K, is_cancelled=is_cancelled)]
        generated = [searcher.pid_of[name] for name in names]
        job.timings["generator"] = time.perf_counter() - started
        if job.mode == "ai":
            return job.emit("final", app.body(generated[:TOP], job.mode, job.lang))
        job.emit("final", app.body(fuse([generated, keyword])[:TOP], job.mode, job.lang))


class App:
    """Catalog lookups shared by the request threads and the worker. Read-only after start."""

    def __init__(self, args):
        from make_pairs import answers

        self.coins = load_coins(args.data_dir)
        self.config = Config.from_args(args)
        self.names = answers(self.coins)
        self.by_pid = {c["product_id"]: c for c in self.coins}
        self.retriever = make_retriever(self.coins, self.config)
        self.detector = Detector()
        self.slovak_only = args.slovak_only
        self.slovak = load_slovak_descriptions()
        if not self.slovak:
            print("no Slovak descriptions yet; Slovak queries get English descriptions. "
                  "Make them with: python translate.py --descriptions", flush=True)
        self.cache = collections.OrderedDict()
        self.cache_lock = threading.Lock()

    def lang(self, query):
        return "sk" if self.slovak_only else self.detector.detect(query)

    def body(self, pids, mode, lang, scores=None):
        """scores, when given, maps product ID to a probability; each result then carries it."""
        def description(pid):
            english = self.by_pid[pid].get("description") or ""
            return self.slovak.get(pid, english) if lang == "sk" else english

        results = []
        for pid in pids:
            row = {"id": pid, "name": self.names[pid], "url": self.by_pid[pid]["url"], "description": description(pid)}
            if scores is not None:
                row["score"] = round(scores[pid], 4)
            results.append(row)
        return {"results": results, "mode": mode, "lang": lang}

    def cached(self, key):
        with self.cache_lock:
            if key in self.cache:
                self.cache.move_to_end(key)
                return self.cache[key]
        return None

    def remember(self, key, body):
        with self.cache_lock:
            self.cache[key] = body
            self.cache.move_to_end(key)
            while len(self.cache) > CACHE_SIZE:
                self.cache.popitem(last=False)


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        url = urlparse(self.path)
        if url.path != "/api/search":
            return self.send_json(404, {"error": "not found"})

        params = parse_qs(url.query)
        query = params.get("q", [""])[0].strip()
        mode = params.get("mode", ["ai"])[0]
        stream = params.get("stream", ["0"])[0] == "1"
        if mode not in MODES:
            return self.send_json(400, {"error": "mode must be " + ", ".join(MODES)})
        app, worker = self.server.app, self.server.worker
        if not query:
            worker.cancel_all()
            return self.send_json(200, {"results": []})

        started = time.perf_counter()
        print(f"-> {mode} {query!r}", flush=True)
        key = (mode, query.lower())
        hit = app.cached(key)
        if hit is not None:
            # A cached answer replaces whatever was running, so the worker stops wasting time on it.
            worker.cancel_all()
            print(f"<- {mode} {query!r} from cache", flush=True)
            if stream:
                return self.send_stream([("final", hit)])
            return self.send_json(200, hit)

        lang = app.lang(query)
        keyword = [coin["product_id"] for coin, _ in app.retriever.search(query, app.config.bm25_n)]
        keyword_ms = (time.perf_counter() - started) * 1000
        job = worker.submit(Job(query, mode, keyword, lang))

        if stream:
            if not self.start_stream():
                return worker.cancel_all()
            if not self.write_line({"stage": "keyword", **app.body(keyword[:TOP], mode, lang)}):
                job.cancelled = True
                return
        deadline = time.monotonic() + REQUEST_TIMEOUT_S
        while True:
            try:
                event = job.events.get(timeout=max(0.0, deadline - time.monotonic()))
            except queue.Empty:
                job.cancelled = True
                if not stream:
                    self.send_json(504, {"error": "search timed out"})
                return
            if event is None:
                break
            stage, body = event
            if stream and not self.write_line({"stage": stage, **body}):
                job.cancelled = True  # the page closed the request, so stop the models too
                return

        total = time.perf_counter() - started
        if job.cancelled:
            print(f"<- {mode} {query!r} superseded after {total:.2f}s", flush=True)
            if not stream:
                self.send_json(409, {"error": "superseded by a newer query"})
            return
        if job.error:
            print(f"<- {mode} {query!r} failed: {job.error}", flush=True)
            if stream:
                self.write_line({"stage": "error", "error": job.error})
            else:
                self.send_json(500, {"error": job.error})
            return
        app.remember(key, job.final)
        parts = [f"keyword {keyword_ms:.0f}ms"] + [f"{name} {s * 1000:.0f}ms" for name, s in job.timings.items()]
        print(f"<- {mode} {query!r} [{lang}] in {total:.2f}s ({', '.join(parts)})", flush=True)
        if not stream:
            self.send_json(200, job.final)

    def start_stream(self):
        self.send_response(200)
        self.send_header("Content-Type", "application/x-ndjson; charset=utf-8")
        self.send_header("Cache-Control", "no-cache")
        try:
            self.end_headers()
            return True
        except (BrokenPipeError, ConnectionResetError):
            return False

    def write_line(self, body):
        """Send one JSON line now. False when the browser has gone away."""
        try:
            self.wfile.write(json.dumps(body, ensure_ascii=False).encode("utf-8") + b"\n")
            self.wfile.flush()
            return True
        except (BrokenPipeError, ConnectionResetError):
            return False

    def send_stream(self, events):
        if self.start_stream():
            for stage, body in events:
                self.write_line({"stage": stage, **body})

    def send_json(self, status, body):
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        try:
            self.end_headers()
            self.wfile.write(data)
        except (BrokenPipeError, ConnectionResetError):
            # The browser already aborted this request because a newer query replaced it.
            pass

    def log_message(self, fmt, *args):
        # do_GET prints its own lines when a request arrives and when it ends.
        pass


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8787)
    parser.add_argument("--slovak-only", action="store_true",
                        help="treat every query as Slovak: translate it, and answer with Slovak descriptions")
    parser.add_argument("--data-dir", default=DATA_DIR)
    parser.add_argument("--cap-gb", type=float, default=3.0, help="MLX memory limit")
    add_config_args(parser)
    args = parser.parse_args(argv)

    app = App(args)
    worker = Worker(args)
    worker.app = app
    worker.start()
    worker.loaded.wait()
    if worker.load_error is not None:
        raise worker.load_error

    server = ThreadingHTTPServer((args.host, args.port), Handler)
    server.app = app
    server.worker = worker
    print(f"listening on http://{args.host}:{args.port}/api/search", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("stopped", flush=True)


if __name__ == "__main__":
    main()
