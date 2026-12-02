"""Compare pool setups offline, from a --wide dump of eval_search.py. No MLX.

    python sweep.py runs/wide-base.jsonl

For each setup it prints top-1, top-5, MRR and pool recall on every set in the dump, so one
dump answers: is the loss in the pool or in the order, does the generator add recall, and
how large a pool is worth its latency.
"""

import argparse
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from eval_search import load_sets, replay, summarize  # noqa: E402
from make_pairs import load_coins  # noqa: E402

SETUPS = [
    # (label, pool_gen, pool_bm25, keyword list, fusion weight)
    ("old BM25, gen 10 + bm25 10 (old server)", 10, 10, "plain", 0.0),
    ("old BM25, gen 20 + bm25 20", 20, 20, "plain", 0.0),
    ("new BM25, gen 10 + bm25 10", 10, 10, "full", 0.0),
    ("new BM25, gen 20 + bm25 20", 20, 20, "full", 0.0),
    ("new BM25, gen 10 + bm25 30", 10, 30, "full", 0.0),
    ("new BM25, gen 20 + bm25 40", 20, 40, "full", 0.0),
    ("new BM25 only, 10", 0, 10, "full", 0.0),
    ("new BM25 only, 20", 0, 20, "full", 0.0),
    ("new BM25 only, 30", 0, 30, "full", 0.0),
    ("new BM25 only, 40", 0, 40, "full", 0.0),
]


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("dump")
    parser.add_argument("--fusion", default="", help="comma-separated fusion weights to try on the best setups")
    args = parser.parse_args(argv)

    with open(args.dump, encoding="utf-8") as f:
        present = {json.loads(line)["set"] for line in f}
    coins = load_coins(os.path.join(HERE, "..", "data"))
    sets = {k: v for k, v in load_sets(coins, sorted(present)).items()}
    with open(args.dump, encoding="utf-8") as f:
        scored = {(r["set"], r["query"]) for r in map(json.loads, f)}
    sets = {name: [r for r in rows if (name, r["query"]) in scored] for name, rows in sets.items()}
    setups = list(SETUPS)
    for weight in [float(w) for w in args.fusion.split(",") if w]:
        setups += [(f"new BM25 only, 20, fusion {weight}", 0, 20, "full", weight),
                   (f"new BM25 only, 30, fusion {weight}", 0, 30, "full", weight),
                   (f"new BM25, gen 10 + bm25 30, fusion {weight}", 10, 30, "full", weight)]
    print(f"{'setup':<44}" + "".join(f"{name + ' (' + str(len(rows)) + ')':>34}" for name, rows in sets.items()))
    print(f"{'':<44}" + "".join(f"{'top1  top5   MRR  pool':>34}" for _ in sets))
    for label, pool_gen, pool_bm25, keyword, fusion in setups:
        results = replay(args.dump, sets, pool_gen, pool_bm25, keyword, fusion)
        cells = []
        for name, rows in sets.items():
            s = summarize(rows, results[name])
            cells.append(f"{s['top1']:.3f} {s['top5']:.3f} {s['mrr']:.3f} {s['pool_recall']:.3f}")
        print(f"{label:<44}" + "".join(f"{c:>34}" for c in cells))


if __name__ == "__main__":
    main()
