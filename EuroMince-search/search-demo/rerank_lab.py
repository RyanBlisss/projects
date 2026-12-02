"""Compare rerankers on fixed candidate lists, without rerunning retrieval.

    python rerank_lab.py pools --out runs/lab/pools.jsonl            # candidates for every eval query
    python rerank_lab.py score --pools runs/lab/pools.jsonl --reranker ce:BAAI/bge-reranker-v2-m3 \
        --card sk --out runs/lab/bge-sk.jsonl
    python rerank_lab.py report --pools runs/lab/pools.jsonl runs/lab/bge-sk.jsonl runs/lab/other.jsonl

pools stores the first --n (20) experimental candidates of each query, so a reranker can be tried
on 10 and on more. score writes one score per candidate. report prints top-1, top-5 and MRR for
the retrieval order and for each score file, alone and fused with the retrieval rank, per set and
language. The sets are the ones in eval_search.py.
"""

import argparse
import json
import os
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from eval_search import DATA_DIR, first_hit, load_sets  # noqa: E402
from make_pairs import load_coins  # noqa: E402

RRF_K = 60


def make_pools(args):
    from pipeline import Config, Searcher

    coins = load_coins(DATA_DIR)
    sets = load_sets(coins, args.sets.split(","))
    searcher = Searcher(coins, Config(generator_k=0, pool_gen=0))
    os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as out:
        for name, rows in sets.items():
            for row in rows:
                timings = {}
                keyword = searcher.keyword(row["query"])
                candidates, english, dense, keyword = searcher.candidates(row["query"], keyword, row["lang"], args.n,
                                                                         timings)
                out.write(json.dumps({"set": name, "query": row["query"], "lang": row["lang"], "english": english,
                                      "accept": sorted(row["accept"]), "candidates": candidates}, ensure_ascii=False)
                          + "\n")
            print(f"{name}: {len(rows)} queries", flush=True)


def read(path):
    with open(path, encoding="utf-8") as f:
        return [json.loads(line) for line in f]


def score(args):
    from rerankers import make_reranker

    coins = load_coins(DATA_DIR)
    pools = read(args.pools)
    kwargs = {"use_english": args.english} if args.reranker.startswith("ce:") else {}
    reranker = make_reranker(args.reranker, coins, card=args.card, **kwargs)
    reranker.score(pools[0]["query"], pools[0]["english"], pools[0]["candidates"][: args.n])  # load and warm up
    took = []
    with open(args.out, "w", encoding="utf-8") as out:
        for i, pool in enumerate(pools, 1):
            pids = pool["candidates"][: args.n]
            started = time.perf_counter()
            values = reranker.score(pool["query"], pool["english"], pids)
            took.append(time.perf_counter() - started)
            out.write(json.dumps({"set": pool["set"], "query": pool["query"],
                                  "scores": dict(zip(map(str, pids), values))}) + "\n")
            if i % 100 == 0:
                print(f"  {i}/{len(pools)}", flush=True)
    took.sort()
    print(f"{args.reranker} card={args.card}: p50 {took[len(took) // 2] * 1000:.0f} ms, "
          f"p95 {took[int(len(took) * 0.95)] * 1000:.0f} ms for {args.n} candidates", flush=True)


def ordered(pids, scores, fusion):
    """pids by score; with fusion > 0, by 1/(K + score rank) + fusion/(K + retrieval rank)."""
    by_score = sorted(pids, key=lambda p: -scores[p])
    if not fusion:
        return by_score
    rank = {p: r for r, p in enumerate(by_score, 1)}
    return sorted(pids, key=lambda p: -(1 / (RRF_K + rank[p]) + fusion / (RRF_K + pids.index(p) + 1)))


def with_facts(final, wanted, coin_facts, mode):
    """Reorder by the fact check, keeping the given order among ties. mode "conflicts" puts coins
    with fewer conflicts first; "net" orders by matches minus conflicts."""
    if mode == "none":
        return final
    counts = {pid: coin_facts.compare(wanted, pid) for pid in final}
    if mode == "conflicts":
        return sorted(final, key=lambda p: counts[p][1])
    return sorted(final, key=lambda p: counts[p][1] - counts[p][0])


def report(args):
    from facts import CoinFacts, query_facts

    pools = read(args.pools[0])
    modes = args.facts.split(",")
    coin_facts = CoinFacts(load_coins(DATA_DIR)) if modes != ["none"] else None
    wanted = [query_facts(p["query"]) for p in pools] if coin_facts else None
    runs = [("retrieval order", None)] + [(os.path.basename(p), read(p)) for p in args.pools[1:]]
    groups = []
    for name in dict.fromkeys(p["set"] for p in pools):
        if args.sets and name not in args.sets.split(","):
            continue
        groups.append((name, None))
        langs = sorted({p["lang"] for p in pools if p["set"] == name})
        if len(langs) > 1:
            groups += [(name, lang) for lang in langs]
    fusions = [float(f) for f in args.fusion.split(",")]
    for name, lang in groups:
        idx = [i for i, p in enumerate(pools) if p["set"] == name and (lang is None or p["lang"] == lang)]
        n = len(idx)
        recall = sum(bool(set(pools[i]["accept"]) & set(pools[i]["candidates"][: args.n])) for i in idx) / n
        print(f"{name}{'/' + lang if lang else ''}  n={n}  right coin in the {args.n} candidates: {recall:.3f}")
        for label, run in runs:
            for fusion in ([0.0] if run is None else fusions):
                for mode in modes:
                    ranks = []
                    for i in idx:
                        pids = pools[i]["candidates"][: args.n]
                        if run is None:
                            final = pids
                        else:
                            scores = {int(k): v for k, v in run[i]["scores"].items()}
                            final = ordered(pids, scores, fusion)
                        if coin_facts:
                            final = with_facts(final, wanted[i], coin_facts, mode)
                        ranks.append(first_hit(final, set(pools[i]["accept"])))
                    top1 = sum(r == 1 for r in ranks) / n
                    top5 = sum(r is not None and r <= 5 for r in ranks) / n
                    mrr = sum(1 / r for r in ranks if r) / n
                    tag = label if run is None or not fusion else f"{label} + fusion {fusion:g}"
                    if mode != "none":
                        tag += f" + facts:{mode}"
                    print(f"   {tag:<56} top-1 {top1:.3f}  top-5 {top5:.3f}  MRR {mrr:.3f}")
        print()


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    commands = parser.add_subparsers(dest="command", required=True)
    p = commands.add_parser("pools", help="save the candidates of every eval query")
    p.add_argument("--out", required=True)
    p.add_argument("--n", type=int, default=20)
    p.add_argument("--sets", default="realistic,benchmark,heldout")
    s = commands.add_parser("score", help="score saved candidates with one reranker")
    s.add_argument("--pools", required=True)
    s.add_argument("--reranker", required=True, help='"generator" or "ce:<model id>"')
    s.add_argument("--card", default="en", choices=["en", "sk", "both"])
    s.add_argument("--english", action="store_true", help="give the reranker the English translation")
    s.add_argument("--n", type=int, default=20)
    s.add_argument("--out", required=True)
    r = commands.add_parser("report", help="compare the retrieval order with score files")
    r.add_argument("pools", nargs="+", help="the pools file, then score files")
    r.add_argument("--n", type=int, default=10, help="candidates the reranker orders")
    r.add_argument("--fusion", default="0,1,2", help="retrieval-rank fusion weights to try")
    r.add_argument("--facts", default="none,conflicts,net", help="fact-check modes to try (facts.py)")
    r.add_argument("--sets", help="only these sets, comma-separated")
    args = parser.parse_args(argv)
    {"pools": make_pools, "score": score, "report": report}[args.command](args)


if __name__ == "__main__":
    main()
