"""Local search API for the frontend demo. Standard library HTTP, no new dependencies.

    python serve_search.py --port 8787

GET /api/search?q=<text>&mode=ai|hybrid|rerank returns up to 10 coins as JSON.
  ai      the trained generator's picks, in its order
  hybrid  the generator's picks fused with BM25 (reciprocal rank fusion, k=60)
  rerank  the generator's top 20 and BM25's top 20, ranked by the prompted reranker in one pass

Only the newest query runs. When a new query arrives, the pending one is dropped and a
running one stops after its current token. Dropped requests get HTTP 409.

The generator only names coins from its training set, so coins trained on later are
missing until a full adapter is trained.
"""

import argparse
import itertools
import json
import os
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import mlx.core as mx  # noqa: E402

from ask_mlx import Asker, Cancelled  # noqa: E402
from make_pairs import answers, load_coins  # noqa: E402
from rerank import Reranker  # noqa: E402
from retrieve import Retriever  # noqa: E402
from search_demo import card  # noqa: E402
from train_mlx import DEFAULT_ADAPTER  # noqa: E402

DATA_DIR = os.path.join(HERE, "..", "data")
MODES = ("ai", "hybrid", "rerank")
TOP = 5
GENERATOR_K = 20
BM25_N = 50
POOL = 20  # per source, for rerank mode
RRF_K = 60
REQUEST_TIMEOUT_S = 120


def fuse(lists, k=RRF_K):
    """Reciprocal rank fusion. Each list adds 1 / (k + rank) to every coin it contains."""
    score = {}
    for ranked in lists:
        for rank, pid in enumerate(ranked, 1):
            score[pid] = score.get(pid, 0) + 1 / (k + rank)
    return [pid for pid, _ in sorted(score.items(), key=lambda item: -item[1])]


class Job:
    def __init__(self, query, mode):
        self.query = query
        self.mode = mode
        self.cancelled = False
        self.finished = threading.Event()
        self.body = None
        self.error = None


class Worker(threading.Thread):
    """Owns every MLX call.

    MLX streams are per thread, so the models load and run on this thread only.
    Requests wait on their job's event. The worker runs the newest pending job and
    cancels anything older.
    """

    def __init__(self, args):
        super().__init__(daemon=True)
        self.args = args
        self.loaded = threading.Event()
        self.load_error = None
        self.cond = threading.Condition()
        self.pending = None
        self.running = None

    def submit(self, query, mode):
        job = Job(query, mode)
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
            self.pending.finished.set()
            self.pending = None
        if self.running is not None:
            self.running.cancelled = True

    def load(self):
        mx.set_memory_limit(int(self.args.cap_gb * 2**30))
        coins = load_coins(self.args.data_dir)
        names = answers(coins)
        self.by_pid = {c["product_id"]: c for c in coins}
        self.names = names
        self.pid_of = {name: pid for pid, name in names.items()}
        self.retriever = Retriever(coins)
        print(f"loading generator from {self.args.adapter}", flush=True)
        self.asker = Asker(self.args.base, self.args.adapter, list(names.values()))
        print(f"loading reranker {self.args.rerank_base}", flush=True)
        self.reranker = Reranker(self.args.rerank_base)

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
                job.body = self.answer(job)
            except Cancelled:
                job.cancelled = True
            except Exception as error:
                job.error = str(error)
            finally:
                with self.cond:
                    self.running = None
                job.finished.set()

    def answer(self, job):
        pids, raw = self.find(job.query, job.mode, lambda: job.cancelled)
        results = [
            {
                "id": pid,
                "name": self.names[pid],
                "url": self.by_pid[pid]["url"],
                "description": self.by_pid[pid].get("description") or "",
            }
            for pid in pids
        ]
        body = {"results": results, "mode": job.mode}
        if raw is not None:
            body["model_output"] = raw  # what the reranker wrote, for checking its order
        return body

    def find(self, query, mode, is_cancelled):
        """Ranked product IDs for one query, plus the reranker's raw text when it ran."""
        if is_cancelled():
            raise Cancelled("superseded")
        names = [name for name, _ in self.asker.ask(query, k=GENERATOR_K, is_cancelled=is_cancelled)]
        generated = [self.pid_of[name] for name in names]
        if mode == "ai":
            return generated[:TOP], None
        keyword = [coin["product_id"] for coin, _ in self.retriever.search(query, BM25_N)]
        if mode == "hybrid":
            return fuse([generated, keyword])[:TOP], None

        # Alternate the two sources (AI 1, keyword 1, AI 2, keyword 2, ...), without repeats.
        # The reranker copies list order, so this gives both sources a place near the top.
        pool = list(dict.fromkeys(
            pid
            for pair in itertools.zip_longest(generated[:POOL], keyword[:POOL])
            for pid in pair
            if pid is not None
        ))
        texts = [card(self.by_pid[pid]) for pid in pool]
        # One generation orders all candidates. The model writes the order, so no per-coin calls.
        order, raw = self.reranker.rank_in_one_pass(query, texts, is_cancelled=is_cancelled)
        return [pool[i] for i in order][:TOP], raw


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        url = urlparse(self.path)
        if url.path != "/api/search":
            return self.send_json(404, {"error": "not found"})

        params = parse_qs(url.query)
        query = params.get("q", [""])[0].strip()
        mode = params.get("mode", ["ai"])[0]
        if mode not in MODES:
            return self.send_json(400, {"error": "mode must be ai, hybrid or rerank"})
        worker = self.server.worker
        if not query:
            worker.cancel_all()
            return self.send_json(200, {"results": []})

        job = worker.submit(query, mode)
        if not job.finished.wait(timeout=REQUEST_TIMEOUT_S):
            return self.send_json(504, {"error": "search timed out"})
        if job.cancelled:
            return self.send_json(409, {"error": "superseded by a newer query"})
        if job.error:
            return self.send_json(500, {"error": job.error})
        self.send_json(200, job.body)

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
        # A 409 is a query that a newer one replaced. The browser has already dropped it, so it is not logged.
        if len(args) > 1 and str(args[1]) == "409":
            return
        print(f"{self.address_string()} {fmt % args}", flush=True)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8787)
    parser.add_argument("--base", default="Qwen/Qwen2.5-0.5B")
    parser.add_argument("--adapter", default=DEFAULT_ADAPTER)
    parser.add_argument("--rerank-base", default="mlx-community/Qwen2.5-3B-Instruct-4bit")
    parser.add_argument("--data-dir", default=DATA_DIR)
    parser.add_argument("--cap-gb", type=float, default=4.7, help="MLX memory limit")
    args = parser.parse_args(argv)

    worker = Worker(args)
    worker.start()
    worker.loaded.wait()
    if worker.load_error is not None:
        raise worker.load_error

    server = ThreadingHTTPServer((args.host, args.port), Handler)
    server.worker = worker
    print(f"listening on http://{args.host}:{args.port}/api/search", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("stopped", flush=True)


if __name__ == "__main__":
    main()
