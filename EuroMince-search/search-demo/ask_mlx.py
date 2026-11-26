"""Ask the MLX fine-tuned model for a coin. It answers with the name of one catalog coin.

The decoder may only follow a trie of the tokenized catalog names, so every
answer is a real coin. Beam search keeps the k most likely names, and each comes
with its probability under the model.

    python ask_mlx.py "a horse and stars on a coin"
    python ask_mlx.py --eval pairs/eval.jsonl --limit 300
"""

import argparse
import heapq
import json
import math
import os
import random
import sys
import time

import mlx.core as mx
import numpy as np
from mlx_lm import load
from mlx_lm.models.cache import make_prompt_cache

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from make_pairs import PROMPT, answers, load_coins  # noqa: E402
from train_mlx import DEFAULT_ADAPTER  # noqa: E402

DATA_DIR = os.path.join(HERE, "..", "data")


class Cancelled(Exception):
    """Raised when a search stops early because the caller no longer needs it."""


def build_trie(tok, names):
    """Nested dicts keyed by token ID. Each path ends with EOS, whose node holds the name."""
    root = {}
    for name in names:
        node = root
        for token in tok(" " + name, add_special_tokens=False).input_ids:
            node = node.setdefault(token, {})
        node[tok.eos_token_id] = name
    return root


def log_probs(logits):
    logits = logits.astype(mx.float32)
    return np.array(logits - mx.logsumexp(logits, axis=-1, keepdims=True))


class Asker:
    def __init__(self, base, adapter, names, dtype="float16"):
        self.model, wrapper = load(base, adapter_path=adapter)
        self.model.set_dtype(getattr(mx, dtype))
        self.model.eval()
        self.tok = wrapper._tokenizer
        self.eos = self.tok.eos_token_id
        self.trie = build_trie(self.tok, names)

    def ask(self, query, k=5, max_tokens=64, is_cancelled=lambda: False):
        """Return up to k (name, probability) pairs, most likely first.

        is_cancelled is checked before every decoding step. When it returns True, Cancelled is raised.
        """
        prompt = self.tok(PROMPT.format(query=query), add_special_tokens=False).input_ids
        cache = make_prompt_cache(self.model)
        lp = log_probs(self.model(mx.array([prompt]), cache=cache)[:, -1, :])

        # A beam is (score, node in the trie). Row i of the cache belongs to beam i.
        beams = [(0.0, self.trie)]
        rows = lp
        finished = []
        for _ in range(max_tokens):
            if is_cancelled():
                raise Cancelled("superseded")
            candidates = []
            for i, (score, node) in enumerate(beams):
                for token, child in node.items():
                    candidates.append((score + float(rows[i, token]), i, token, child))
            best = heapq.nlargest(k, candidates, key=lambda c: c[0])
            keep = []
            for score, i, token, child in best:
                if token == self.eos:
                    finished.append((score, child))
                else:
                    keep.append((score, i, token, child))
            finished = heapq.nlargest(k, finished, key=lambda f: f[0])
            # Scores only fall as names grow, so a beam below the k-th finished name cannot win.
            if len(finished) == k:
                keep = [b for b in keep if b[0] > finished[-1][0]]
            if not keep:
                break
            index = mx.array([b[1] for b in keep])
            for layer in cache:
                layer.keys = layer.keys[index]
                layer.values = layer.values[index]
            beams = [(b[0], b[3]) for b in keep]
            step = mx.array([[b[2]] for b in keep])
            rows = log_probs(self.model(step, cache=cache)[:, -1, :])
        return [(name, math.exp(score)) for score, name in finished]


def evaluate(asker, path, limit, seed, k):
    with open(path, encoding="utf-8") as f:
        rows = [json.loads(line) for line in f]
    if limit:
        rows = random.Random(seed).sample(rows, min(limit, len(rows)))
    top1 = top5 = recall = long_n = long_top1 = 0
    started = time.time()
    for row in rows:
        names = [name for name, _ in asker.ask(row["query"], k=k)]
        hit1 = names[:1] == [row["answer"]]
        top1 += hit1
        top5 += row["answer"] in names[:5]
        recall += row["answer"] in names
        if len(row["query"].split()) >= 20:
            long_n += 1
            long_top1 += hit1
    n = len(rows)
    print(f"queries: {n}  top-1: {top1 / n:.3f}  top-5: {top5 / n:.3f}  "
          f"recall@{k}: {recall / n:.3f}  {(time.time() - started) / n:.2f}s per query")
    if long_n:
        print(f"queries of 20 words or more: {long_n}  top-1: {long_top1 / long_n:.3f}")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("query", nargs="*", help="a description of the coin")
    parser.add_argument("--base", default="Qwen/Qwen2.5-0.5B")
    parser.add_argument("--adapter", default=DEFAULT_ADAPTER)
    parser.add_argument("--data-dir", default=DATA_DIR)
    parser.add_argument("--eval", help="pairs file to score, for example pairs/eval.jsonl")
    parser.add_argument("--limit", type=int, default=0, help="score a random sample of N rows")
    parser.add_argument("--seed", type=int, default=0)
    parser.add_argument("--k", type=int, default=5, help="names to return per query")
    parser.add_argument("--cap-gb", type=float, default=3.0, help="MLX memory limit")
    args = parser.parse_args(argv)

    mx.set_memory_limit(int(args.cap_gb * 2**30))
    names = list(answers(load_coins(args.data_dir)).values())
    asker = Asker(args.base, args.adapter, names)

    if args.eval:
        evaluate(asker, args.eval, args.limit, args.seed, args.k)
        return
    query = " ".join(args.query)
    if not query:
        parser.error("give a description, or use --eval")
    for rank, (name, p) in enumerate(asker.ask(query), 1):
        print(f"{rank:>2}. p={p:.3f}  {name}")


if __name__ == "__main__":
    main()
