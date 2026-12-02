"""Measure rerank search on two query sets, with one command.

    python eval_search.py                      # the server's default setup, both sets
    python eval_search.py --bm25-only          # keyword stage only, no MLX
    python eval_search.py --dump runs/x.jsonl  # also save every query's lists and scores
    python eval_search.py --experimental       # the Experimental mode: embedding + BM25, then the reranker

The two sets:
  heldout    200 rows of pairs/eval.jsonl (random seed 0, the sample the earlier numbers used).
             Each query is held-out sentences of one coin's description. Only that coin counts.
  realistic  eval_queries.txt: short typed queries written by hand from catalog facts, in
             English and Slovak, with and without diacritics, some misspelled. A result counts
             when it is the same design as the coin the query was written from (see accepted()).

  benchmark  eval_benchmark.json: 40 Slovak queries a coworker wrote for his own demo, each with
             one expected product ID. Queries whose coin is not in our catalog are skipped.
             Only that exact product ID counts, as in his scoring. Keep it out of tuning: it is
             the check that a change did not just fit the realistic set.

Reported per set: top-1, top-5, MRR, pool recall (the right coin reached the reranker),
and p50 and p95 latency for each stage.
"""

import argparse
import json
import os
import random
import re
import statistics
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from make_pairs import load_coins, read_rows  # noqa: E402

DATA_DIR = os.path.join(HERE, "..", "data")
HELDOUT = os.path.join(HERE, "pairs", "eval.jsonl")
REALISTIC = os.path.join(HERE, "eval_queries.txt")
BENCHMARK = os.path.join(HERE, "eval_benchmark.json")
HELDOUT_N = 200

QUALITY = {"unc": "unc", "bu": "bu", "proof": "proof"}
MINT_MARK = re.compile(r'"([^"]*)"')
TRAILING_PAREN = re.compile(r"\s*\(([^()]*)\)\s*$")


def design_key(name):
    """The name without its quality suffix and mint mark, so siblings of one design share it.

    2 Euro Nemecko 2008 "A" Hamburg: kostol sv. Michala (UNC) and the "D" (UNC) and (BU karta)
    versions all give "2 euro nemecko 2008 hamburg: kostol sv. michala".
    """
    key = TRAILING_PAREN.sub("", name)
    key = MINT_MARK.sub(" ", key)
    key = key.replace(" - ", " ").replace("-", " ")
    return " ".join(key.lower().split())


def quality_of(name):
    """unc, bu or proof from the trailing (...) of the name, or None."""
    found = TRAILING_PAREN.search(name)
    text = found.group(1).lower() if found else ""
    for word in ("proof", "bu", "unc"):
        if re.search(rf"\b{word}\b", text):
            return word
    return None


def mints_of(name):
    found = MINT_MARK.search(name)
    return set(found.group(1).replace(" ", "").upper()[:5]) if found else set()


def accepted(target, coins_by_key, quality=None, mint=None):
    """Product IDs that answer a query written from `target`: same design key, narrowed to the
    quality and mint letter the query names."""
    out = set()
    for coin in coins_by_key[design_key(target["name"])]:
        if quality and quality_of(coin["name"]) != quality:
            continue
        if mint and mint.upper() not in mints_of(coin["name"]):
            continue
        out.add(coin["product_id"])
    out.add(target["product_id"])
    return out


def load_sets(coins, which=("heldout", "realistic")):
    from language import Detector

    detector = Detector()
    by_pid = {c["product_id"]: c for c in coins}
    by_key = {}
    for coin in coins:
        by_key.setdefault(design_key(coin["name"]), []).append(coin)
    sets = {}
    if "heldout" in which:
        rows = random.Random(0).sample(read_rows(HELDOUT), HELDOUT_N)
        descriptions = [" ".join((c.get("description") or "").split()) for c in coins]
        sets["heldout"] = []
        for row in rows:
            text = " ".join(row["query"].split())
            sets["heldout"].append({
                "query": row["query"],
                "target": row["product_id"],
                "accept": {row["product_id"]},
                # Coins whose description contains the query word for word. 1 means only the
                # right coin could match, more means the query cannot tell them apart.
                "verbatim": sum(text in d for d in descriptions),
                "lang": detector.detect(row["query"]),
            })
    if "realistic" in which:
        sets["realistic"] = []
        with open(REALISTIC, encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if not line or line.startswith("#"):
                    continue
                pid, quality, mint, query = line.split("|", 3)
                target = by_pid[int(pid)]
                sets["realistic"].append({
                    "query": query,
                    "target": target["product_id"],
                    "accept": accepted(target, by_key, QUALITY.get(quality), mint or None),
                    "lang": detector.detect(query),
                })
    if "benchmark" in which:
        with open(BENCHMARK, encoding="utf-8") as f:
            cases = json.load(f)
        sets["benchmark"] = [
            {"query": case["query"], "target": case["ids"][0], "accept": {case["ids"][0]},
             "lang": detector.detect(case["query"])}
            for case in cases
            if "status" not in case and case["ids"][0] in by_pid
        ]
    return sets


def first_hit(ranked, accept):
    for rank, pid in enumerate(ranked, 1):
        if pid in accept:
            return rank
    return None


def percentile(values, q):
    if not values:
        return float("nan")
    values = sorted(values)
    return values[min(len(values) - 1, int(round(q * (len(values) - 1))))]


def summarize(rows, results):
    """results: one dict per row with 'final' (ranked IDs), 'pool' (IDs the reranker saw) and
    'timings' (seconds per stage)."""
    n = max(len(rows), 1)
    ranks = [first_hit(r["final"], row["accept"]) for row, r in zip(rows, results)]
    out = {
        "n": n,
        "top1": sum(rank == 1 for rank in ranks) / n,
        "top5": sum(rank is not None and rank <= 5 for rank in ranks) / n,
        "mrr": sum(1 / rank for rank in ranks if rank) / n,
        "pool_recall": sum(bool(row["accept"] & set(r["pool"])) for row, r in zip(rows, results)) / n,
        "latency": {},
    }
    stages = sorted({s for r in results for s in r["timings"]})
    for stage in stages:
        values = [r["timings"][stage] for r in results if stage in r["timings"]]
        out["latency"][stage] = (percentile(values, 0.5), percentile(values, 0.95))
    return out


def print_summary(name, s):
    print(f"{name:<22} n={s['n']:<4} top-1 {s['top1']:.3f}  top-5 {s['top5']:.3f}  "
          f"MRR {s['mrr']:.3f}  pool recall {s['pool_recall']:.3f}")
    for stage, (p50, p95) in s["latency"].items():
        print(f"{'':<22} {stage:<10} p50 {p50 * 1000:7.0f} ms   p95 {p95 * 1000:7.0f} ms")


def report(sets, all_results):
    summary = {}
    for name, rows in sets.items():
        results = all_results[name]
        summary[name] = summarize(rows, results)
        print_summary(name, summary[name])
        if name == "heldout":
            unique = [i for i, row in enumerate(rows) if row["verbatim"] == 1]
            sub = summarize([rows[i] for i in unique], [results[i] for i in unique])
            summary["heldout_unique"] = sub
            print_summary("  heldout, unique text", sub)
        if name == "realistic":
            for lang in ("sk", "en"):
                idx = [i for i, row in enumerate(rows) if row["lang"] == lang]
                sub = summarize([rows[i] for i in idx], [results[i] for i in idx])
                summary[f"realistic_{lang}"] = sub
                print_summary(f"  realistic, {lang}", sub)
    return summary


def run_bm25(sets, coins, depth, features=None):
    from retrieve import FEATURES, Retriever

    retriever = Retriever(coins, FEATURES if features is None else [f for f in features.split(",") if f])
    out = {}
    for name, rows in sets.items():
        out[name] = []
        for row in rows:
            started = time.perf_counter()
            ranked = [c["product_id"] for c, _ in retriever.search(row["query"], depth)]
            out[name].append({"final": ranked, "pool": ranked, "timings": {"keyword": time.perf_counter() - started}})
    return out


def run_pipeline(sets, coins, args):
    import mlx.core as mx

    from pipeline import Config, Searcher

    cap = int(args.cap_gb * 2**30)
    mx.set_memory_limit(cap)
    mx.set_cache_limit(min(cap // 4, 512 * 2**20))
    config = Config.from_args(args)
    print(f"config: {config}", flush=True)
    searcher = Searcher(coins, config, load_generator=args.experimental)
    searcher.warm_up()
    run = searcher.experimental if args.experimental else searcher.search
    dump = open(args.dump, "w", encoding="utf-8") if args.dump else None
    out = {}
    started = time.time()
    for name, rows in sets.items():
        out[name] = []
        for i, row in enumerate(rows, 1):
            lang = "sk" if args.slovak_only else row["lang"]
            result = run(row["query"], lang=lang, detail=bool(dump))
            out[name].append(result)
            gpu_pause(result["timings"]["total"], args.gpu_share)
            if dump:
                dump.write(json.dumps({"set": name, "query": row["query"], "accept": sorted(row["accept"]),
                                       **result}, ensure_ascii=False) + "\n")
            if i % 25 == 0:
                print(f"  {name} {i}/{len(rows)}  {time.time() - started:.0f}s", flush=True)
    if dump:
        dump.close()
    return out


def gpu_pause(busy, share):
    """Sleep so the GPU works at most `share` of the wall time, and the Mac stays responsive."""
    if 0 < share < 1:
        time.sleep(busy * (1 - share) / share)


def run_wide(sets, coins, args):
    """Score one wide pool per query and save it, so pool sizes and fusions replay offline.

    The reranker scores each candidate alone, so a candidate's probability does not depend on
    which other coins share its pool. The pool here is the generator's top --wide-gen names and
    the top --wide-bm25 coins of plain BM25 and of BM25 with every retrieve.py feature.
    """
    import mlx.core as mx

    from pipeline import Config, Searcher
    from retrieve import FEATURES, Retriever

    cap = int(args.cap_gb * 2**30)
    mx.set_memory_limit(cap)
    mx.set_cache_limit(min(cap // 4, 512 * 2**20))
    config = Config.from_args(args)
    if config.rerank != "yesno":
        raise SystemExit("--wide scores its pools with the yes/no reranker; drop --rerank embed")
    print(f"config: {config}", flush=True)
    previous = {}
    if args.reuse_generator:
        with open(args.reuse_generator, encoding="utf-8") as f:
            for line in f:
                row = json.loads(line)
                previous[(row["set"], row["query"])] = row
        config.generator_k = 0  # the names come from the earlier dump, so the generator is not loaded
    searcher = Searcher(coins, config)
    retrievers = {"plain": Retriever(coins, ()), "full": Retriever(coins, FEATURES)}
    depth = {"plain": min(20, args.wide_bm25), "full": args.wide_bm25}  # plain BM25 only rebuilds the old pools
    done = set()
    if os.path.exists(args.wide):  # resume: keep the rows a killed run already wrote
        with open(args.wide, encoding="utf-8") as f:
            done = {(r["set"], r["query"]) for r in map(json.loads, f)}
        print(f"resuming, {len(done)} queries already scored", flush=True)
    searcher.warm_up()
    started = time.time()
    with open(args.wide, "a", encoding="utf-8") as out:
        for name, rows in sets.items():
            for i, row in enumerate(rows, 1):
                query = row["query"]
                if (name, query) in done:
                    continue
                busy = time.perf_counter()
                keyword = {k: [c["product_id"] for c, _ in r.search(query, depth[k])] for k, r in retrievers.items()}
                timings = {}
                if (name, query) in previous:
                    generated = previous[(name, query)]["generated"]
                    timings["generator"] = previous[(name, query)]["timings"].get("generator")
                else:
                    t = time.perf_counter()
                    names = [n for n, _ in searcher.asker.ask(query, k=args.wide_gen)]
                    timings["generator"] = time.perf_counter() - t
                    generated = [searcher.pid_of[n] for n in names]
                pool = list(dict.fromkeys(generated + keyword["plain"] + keyword["full"]))
                t = time.perf_counter()
                probs = searcher.reranker.score(query, [searcher.card_of(pid) for pid in pool], batch=20)
                timings["reranker_wide"] = time.perf_counter() - t
                out.write(json.dumps({"set": name, "query": query, "accept": sorted(row["accept"]),
                                      "generated": generated, "keyword": keyword,
                                      "probs": {str(p): v for p, v in zip(pool, probs)},
                                      "timings": timings}, ensure_ascii=False) + "\n")
                done.add((name, query))
                gpu_pause(time.perf_counter() - busy, args.gpu_share)
                if i % 25 == 0:
                    out.flush()
                    print(f"  peak MLX memory {mx.get_peak_memory() / 2**30:.2f} GB", flush=True)
                    print(f"  {name} {i}/{len(rows)}  {time.time() - started:.0f}s", flush=True)


def replay(path, sets, pool_gen, pool_bm25, keyword="full", fusion=0.0):
    """Rerank results rebuilt from a --wide dump, for one pool setup.

    fusion > 0 adds fusion / (RRF_K + BM25 rank) to the reranker's probability.
    """
    from pipeline import RRF_K, interleave

    by_query = {}
    with open(path, encoding="utf-8") as f:
        for line in f:
            row = json.loads(line)
            by_query[(row["set"], row["query"])] = row
    out = {}
    for name, rows in sets.items():
        out[name] = []
        for row in rows:
            d = by_query[(name, row["query"])]
            kw = d["keyword"][keyword]
            pool = interleave(d["generated"], kw, pool_gen, pool_bm25)
            bm25_rank = {pid: r for r, pid in enumerate(kw, 1)}
            def score(pid):
                bonus = fusion / (RRF_K + bm25_rank[pid]) if pid in bm25_rank and fusion else 0.0
                return d["probs"][str(pid)] + bonus
            final = sorted(pool, key=lambda pid: -score(pid))
            out[name].append({"final": final, "pool": pool, "timings": {}})
    return out


def main(argv=None):
    from pipeline import add_config_args

    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--sets", default="heldout,realistic")
    parser.add_argument("--bm25-only", action="store_true", help="rank by the keyword stage alone, no MLX")
    parser.add_argument("--experimental", action="store_true",
                        help="run Searcher.experimental: embedding + BM25 candidates, then the reranker")
    parser.add_argument("--dump", help="write each query's lists, scores and timings to this JSONL file")
    parser.add_argument("--save", help="write the summary as JSON to this file")
    parser.add_argument("--limit", type=int, default=0, help="use only the first N rows of each set")
    parser.add_argument("--slovak-only", action="store_true", help="treat every query as Slovak")
    parser.add_argument("--only-lang", help="keep only the rows detected as this language (sk or en)")
    parser.add_argument("--wide", help="score a wide pool per query and save it to this JSONL file")
    parser.add_argument("--wide-gen", type=int, default=20)
    parser.add_argument("--wide-bm25", type=int, default=40)
    parser.add_argument("--reuse-generator", help="a --wide dump whose generator names to reuse")
    parser.add_argument("--replay", help="a --wide dump to rebuild results from, with --pool-gen and --pool-bm25")
    parser.add_argument("--replay-keyword", default="full", help="plain or full BM25 in the replayed pool")
    parser.add_argument("--fusion", type=float, default=0.0, help="replay only: weight of BM25 rank fusion")
    parser.add_argument("--data-dir", default=DATA_DIR)
    parser.add_argument("--cap-gb", type=float, default=3.0, help="MLX memory limit")
    parser.add_argument("--gpu-share", type=float, default=0.6,
                        help="share of wall time the GPU may work; it sleeps the rest (1 for no pause)")
    add_config_args(parser)
    args = parser.parse_args(argv)

    coins = load_coins(args.data_dir)
    sets = load_sets(coins, args.sets.split(","))
    if args.only_lang:
        sets = {name: [r for r in rows if r["lang"] == args.only_lang] for name, rows in sets.items()}
    if args.limit:
        sets = {name: rows[: args.limit] for name, rows in sets.items()}
    if args.wide:
        return run_wide(sets, coins, args)
    if args.replay:
        results = replay(args.replay, sets, args.pool_gen if args.pool_gen is not None else 10,
                         args.pool_bm25 if args.pool_bm25 is not None else 10, args.replay_keyword, args.fusion)
    elif args.bm25_only:
        results = run_bm25(sets, coins, 100, args.bm25_features)
    else:
        results = run_pipeline(sets, coins, args)
    summary = report(sets, results)
    if args.save:
        os.makedirs(os.path.dirname(os.path.abspath(args.save)), exist_ok=True)
        with open(args.save, "w") as f:
            json.dump(summary, f, indent=1)


if __name__ == "__main__":
    main()
