"""Reorder the generator's candidates with a prompted yes/no reranker.

The generator names up to k catalog coins for a description. The reranker is an
instruct model with no adapter. It reads the description next to one candidate
at a time and answers Yes or No. The probability of Yes orders the candidates.

    python rerank.py --eval pairs/eval.jsonl --limit 300 --k 20
"""

import argparse
import json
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

from ask_mlx import Asker  # noqa: E402
from make_pairs import answers, load_coins  # noqa: E402
from search_demo import card  # noqa: E402
from train_mlx import DEFAULT_ADAPTER  # noqa: E402

DATA_DIR = os.path.join(HERE, "..", "data")
DEFAULT_RERANK_BASE = "Qwen/Qwen2.5-0.5B-Instruct"

SYSTEM = (
    "You match descriptions of coins to catalog entries. "
    "A description may paraphrase a few facts about the coin, and it may leave out "
    "most of them. Answer Yes only when the catalog entry is consistent with every "
    "fact in the description. Answer No when the entry contradicts a fact, or when "
    "the description names something the entry does not have."
)
QUESTION = (
    "Description of the coin:\n{query}\n\n"
    "Catalog entry:\n{candidate}\n\n"
    "Is this the coin the description refers to? Answer Yes or No."
)
QUERY_TOKENS = 192
CANDIDATE_TOKENS = 160


def clip(tok, text, limit):
    """Keep the first `limit` tokens of text."""
    ids = tok(text, add_special_tokens=False).input_ids
    return tok.decode(ids[:limit]) if len(ids) > limit else text


SLOT = "⁣CANDIDATE⁣"


def split_prompt(tok, query):
    """Token IDs before the candidate, and the text that follows it."""
    messages = [
        {"role": "system", "content": SYSTEM},
        {"role": "user", "content": QUESTION.format(query=clip(tok, query, QUERY_TOKENS), candidate=SLOT)},
    ]
    text = tok.apply_chat_template(messages, tokenize=False, add_generation_prompt=True)
    head, suffix = text.split(SLOT)
    return tok(head, add_special_tokens=False).input_ids, suffix


def single_token(tok, text):
    ids = tok(text, add_special_tokens=False).input_ids
    if len(ids) != 1:
        raise ValueError(f"{text!r} is {len(ids)} tokens, expected 1")
    return ids[0]


class Reranker:
    def __init__(self, base, dtype="float16"):
        self.model, wrapper = load(base)
        self.model.set_dtype(getattr(mx, dtype))
        self.model.eval()
        self.tok = wrapper._tokenizer
        self.choices = mx.array([single_token(self.tok, "No"), single_token(self.tok, "Yes")])

    def score(self, query, candidates, batch=20):
        """Probability of Yes for each candidate, in the same order.

        The system message and the query are processed once. Each candidate then
        runs only its own text, on a copy of the cached prefix.
        """
        head_ids, suffix = split_prompt(self.tok, query)
        prefix = make_prompt_cache(self.model)
        self.model.model(mx.array([head_ids]), cache=prefix)
        probs = []
        for start in range(0, len(candidates), batch):
            tails = [
                self.tok(clip(self.tok, c, CANDIDATE_TOKENS) + suffix, add_special_tokens=False).input_ids
                for c in candidates[start : start + batch]
            ]
            rows = len(tails)
            width = max(len(ids) for ids in tails)
            inputs = mx.array([ids + [self.tok.pad_token_id] * (width - len(ids)) for ids in tails])
            last = mx.array([len(ids) - 1 for ids in tails])
            cache = make_prompt_cache(self.model)
            for fork, old in zip(cache, prefix):
                fork.keys = mx.broadcast_to(old.keys, (rows,) + old.keys.shape[1:])
                fork.values = mx.broadcast_to(old.values, (rows,) + old.values.shape[1:])
                fork.offset = old.offset
            hidden = self.model.model(inputs, cache=cache)
            size = hidden.shape[-1]
            picked = hidden.reshape(rows * width, size)[mx.arange(rows) * width + last]
            logits = self.model.lm_head(picked) if not self.model.args.tie_word_embeddings \
                else self.model.model.embed_tokens.as_linear(picked)
            two = mx.take(logits, self.choices, axis=1).astype(mx.float32)
            probs += np.array(mx.softmax(two, axis=-1)[:, 1]).tolist()
        return probs


def run_eval(args):
    mx.set_memory_limit(int(args.cap_gb * 2**30))
    coins = load_coins(args.data_dir)
    by_pid = {c["product_id"]: c for c in coins}
    answer = answers(coins)
    pid_of = {name: pid for pid, name in answer.items()}

    asker = Asker(args.base, args.generator_adapter, list(answer.values()))
    reranker = Reranker(args.rerank_base)

    with open(args.eval, encoding="utf-8") as f:
        rows = [json.loads(line) for line in f]
    if args.limit:
        rows = random.Random(args.seed).sample(rows, min(args.limit, len(rows)))

    gen_top1 = gen_recall = rr_top1 = rr_top5 = 0
    started = time.time()
    for row in rows:
        names = [name for name, _ in asker.ask(row["query"], k=args.k)]
        cards = [card(by_pid[pid_of[name]]) for name in names]
        probs = reranker.score(row["query"], cards)
        ordered = [names[i] for i in sorted(range(len(names)), key=lambda i: -probs[i])]
        gen_top1 += names[:1] == [row["answer"]]
        gen_recall += row["answer"] in names
        rr_top1 += ordered[:1] == [row["answer"]]
        rr_top5 += row["answer"] in ordered[:5]

    n = len(rows)
    print(f"queries: {n}  {(time.time() - started) / n:.2f}s per query")
    print(f"generator, top-1: {gen_top1 / n:.3f}  recall@{args.k}: {gen_recall / n:.3f}")
    print(f"reranked,  top-1: {rr_top1 / n:.3f}  top-5: {rr_top5 / n:.3f}")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--eval", required=True, help="pairs file to score, for example pairs/eval.jsonl")
    parser.add_argument("--limit", type=int, default=0, help="score a random sample of N rows")
    parser.add_argument("--seed", type=int, default=0)
    parser.add_argument("--k", type=int, default=20, help="candidates the generator returns")
    parser.add_argument("--base", default="Qwen/Qwen2.5-0.5B")
    parser.add_argument("--generator-adapter", default=DEFAULT_ADAPTER)
    parser.add_argument("--rerank-base", default=DEFAULT_RERANK_BASE)
    parser.add_argument("--data-dir", default=DATA_DIR)
    parser.add_argument("--cap-gb", type=float, default=4.7)
    run_eval(parser.parse_args(argv))


if __name__ == "__main__":
    main()
