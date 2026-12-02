"""Search the coin catalog with Kev, a decision model.

Kev cannot read the whole catalog. The 4,843 coin cards hold about 666,000
tokens, and Kev's context window is 152,000 tokens. The search narrows the
catalog in three steps.

1. BM25 keeps the top --pool coins for the query.
2. Kev picks the best coin from small batches. Each batch is one choice
   question. Its options are the coins in the batch and "none". The top half of
   each batch moves on, and a batch where "none" wins drops out.
3. When the survivors fit in one batch, Kev makes the final choice.

The server limits how many tokens one question may hold. llama-server allows
512 by default, which fits about three coins per question. Start it with a
larger limit to fit more coins per question:

    llama-server -hf ggml-org/Kev-4B-GGUF --port 8080 -b 4096 -ub 4096

Then pass --batch-tokens 3500 to this script.
"""

import argparse
import glob
import json
import math
import os
import re
import sys
import urllib.error
import urllib.request
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
DATA_DIR = os.path.join(HERE, "..", "data")
DEFAULT_ENDPOINT = "http://localhost:8080/v1/systemone"

INSTRUCTIONS = (
    "The state is a description of the coin a buyer wants. Each option is one "
    "coin from the catalog, with its description. Pick the option that best "
    "matches the buyer's description. Pick none if no option matches it."
)
NONE_KEY = "none"
NONE_TEXT = "No option matches the description."
OPTION_TOKENS = 8  # the key, quotes, and separators around each option
TEMPLATE_TOKENS = 40  # the chat template and the question wrapper

TOKEN = re.compile(r"\w+")
STOPWORDS = {
    "a", "an", "and", "the", "of", "in", "on", "with", "for", "to", "is",
    "it", "its", "by", "as", "at", "or", "from", "that", "this", "are",
    "shows", "side", "one", "two",
}


def tokenize(text):
    return [t for t in TOKEN.findall(text.lower()) if t not in STOPWORDS]


def load_coins(data_dir):
    """One coin per product ID. The data files overlap, so the first copy wins."""
    seen, coins = set(), []
    for path in sorted(glob.glob(os.path.join(data_dir, "*.json"))):
        with open(path, encoding="utf-8") as f:
            for coin in json.load(f):
                if coin["product_id"] not in seen:
                    seen.add(coin["product_id"])
                    coins.append(coin)
    return coins


class Bm25:
    """BM25 over a list of token lists. k1 and b are the usual defaults."""

    def __init__(self, docs, k1=1.5, b=0.75):
        self.docs = docs
        self.k1 = k1
        self.b = b
        self.avgdl = sum(len(d) for d in docs) / max(len(docs), 1)
        self.tf = [Counter(d) for d in docs]
        df = Counter()
        for d in docs:
            df.update(set(d))
        n = len(docs)
        self.idf = {t: math.log(1 + (n - c + 0.5) / (c + 0.5)) for t, c in df.items()}
        # Postings: for each term, the documents that hold it with their term-frequency part
        # precomputed, so a query only touches documents that share one of its terms.
        self.postings = {}
        for i, tf in enumerate(self.tf):
            norm = self.k1 * (1 - self.b + self.b * len(docs[i]) / self.avgdl)
            for t, f in tf.items():
                self.postings.setdefault(t, []).append((i, f * (self.k1 + 1) / (f + norm)))

    def scores(self, query_tokens):
        out = [0.0] * len(self.docs)
        for t in query_tokens:
            idf = self.idf.get(t, 0.0)
            for i, part in self.postings.get(t, ()):
                out[i] += idf * part
        return out


def coin_text(coin):
    parts = [coin.get("name") or "", " ".join(coin.get("categories") or [])]
    parts.append(coin.get("description") or "")
    return " ".join(parts)


def bm25_search(coins, query, top_n):
    index = Bm25([tokenize(coin_text(c)) for c in coins])
    scores = index.scores(tokenize(query))
    ranked = sorted(range(len(coins)), key=lambda i: scores[i], reverse=True)
    return [(coins[i], scores[i]) for i in ranked[:top_n] if scores[i] > 0]


def card(coin):
    """The text Kev reads for one coin."""
    return f"{coin['name']}. {coin.get('description') or ''}"


def post(url, body):
    req = urllib.request.Request(
        url,
        data=json.dumps(body).encode("utf-8"),
        headers={"Content-Type": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=300) as resp:
        return json.load(resp)


class Tokens:
    """Counts tokens with the server's own tokenizer. Caches each text."""

    def __init__(self, base_url):
        self.url = base_url + "/tokenize"
        self.cache = {}

    def count(self, text):
        if text not in self.cache:
            self.cache[text] = len(post(self.url, {"content": text})["tokens"])
        return self.cache[text]


def card_budget(query, batch_tokens, tokens):
    """Tokens left for coin cards once the query and instructions take their share."""
    fixed = (
        tokens.count(query)
        + tokens.count(INSTRUCTIONS)
        + tokens.count(NONE_TEXT)
        + TEMPLATE_TOKENS
    )
    return batch_tokens - fixed


def pack(coins, budget, tokens):
    """Split coins, in order, into batches whose cards fit the budget."""
    batches, current, used = [], [], 0
    for coin in coins:
        n = tokens.count(card(coin)) + OPTION_TOKENS
        if n > budget:
            sys.exit(f"Coin {coin['product_id']} alone needs {n} tokens, "
                     f"more than the {budget} left per question. Raise --batch-tokens.")
        if current and used + n > budget:
            batches.append(current)
            current, used = [], 0
        current.append(coin)
        used += n
    if current:
        batches.append(current)
    return batches


def decide(endpoint, query, batch):
    """Ask Kev to pick one coin from the batch, or none.

    Returns Kev's probability for each option, keyed by product ID. The key
    None stands for "none".
    """
    criteria = {str(c["product_id"]): card(c) for c in batch}
    criteria[NONE_KEY] = NONE_TEXT
    body = {
        "state": query,
        "questions": {
            "pick": {"instructions": INSTRUCTIONS, "type": "choice", "criteria": criteria}
        },
    }
    answer = post(endpoint, body)["answers"]["pick"]
    return {
        None if key == NONE_KEY else int(key): p
        for key, p in answer["probabilities"].items()
    }


def narrow(endpoint, query, pool, budget, tokens):
    """Run Kev rounds until the survivors fit in one question. Returns them."""
    round_no = 0
    while pool:
        batches = pack(pool, budget, tokens)
        if len(batches) == 1:
            return pool
        round_no += 1
        survivors, dropped = [], 0
        for batch in batches:
            probs = decide(endpoint, query, batch)
            ranked = sorted(batch, key=lambda c: probs.get(c["product_id"], 0.0), reverse=True)
            if probs.get(None, 0.0) >= probs.get(ranked[0]["product_id"], 0.0):
                dropped += len(batch)
                continue
            survivors.extend(ranked[: max(1, len(batch) // 2)])
        print(f"Round {round_no}: {len(pool)} coins in {len(batches)} questions, "
              f"{len(survivors)} kept, {dropped} dropped as no match.")
        if len(survivors) >= len(pool):
            sys.exit("The batch budget is too small to shrink the pool. Raise --batch-tokens.")
        pool = survivors
    return []


def print_coin(rank, coin, score=None, label="bm25"):
    tag = f" ({label} {score:.2f})" if score is not None else ""
    print(f"{rank:>3}. [{coin['product_id']}] {coin['name']}{tag}")
    print(f"     {coin['url']}")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("query", nargs="+", help="a description of the coin, in any words")
    parser.add_argument("--data-dir", default=DATA_DIR)
    parser.add_argument("--pool", type=int, default=100,
                        help="BM25 candidates that enter the Kev rounds (default 100)")
    parser.add_argument("--batch-tokens", type=int, default=512,
                        help="token limit of one Kev question, as the server allows "
                             "(default 512)")
    parser.add_argument("--endpoint", default=DEFAULT_ENDPOINT,
                        help="llama-server /v1/systemone URL; empty string prints BM25 only")
    args = parser.parse_args(argv)

    query = " ".join(args.query)

    coins = load_coins(args.data_dir)
    if not coins:
        sys.exit(f"No coins found in {os.path.abspath(args.data_dir)}")
    print(f"Searching {len(coins)} coins for: {query!r}\n")

    hits = bm25_search(coins, query, args.pool)
    if not hits:
        print("Decision: no coin matches. BM25 found no candidate.")
        return

    if not args.endpoint:
        print("BM25 ranking (no model):")
        for rank, (coin, score) in enumerate(hits, 1):
            print_coin(rank, coin, score)
        return

    tokens = Tokens(args.endpoint.split("/v1/")[0])
    budget = card_budget(query, args.batch_tokens, tokens)
    print(f"Stage 1: BM25 keeps {len(hits)} coins. "
          f"Stage 2: Kev sees about {budget} tokens of coins per question.\n")

    try:
        survivors = narrow(args.endpoint, query, [c for c, _ in hits], budget, tokens)
        if not survivors:
            print("Decision: no coin matches.")
            return
        probs = decide(args.endpoint, query, survivors)
    except urllib.error.HTTPError as err:
        sys.exit(f"Kev rejected the request: {err.read().decode('utf-8', 'replace')[:300]}")
    except OSError as err:
        sys.exit(f"Could not reach {args.endpoint}: {err}\n"
                 "Start llama-server or run with --endpoint ''.")

    ranked = sorted(survivors, key=lambda c: probs.get(c["product_id"], 0.0), reverse=True)
    none_p = probs.get(None, 0.0)
    if none_p >= probs.get(ranked[0]["product_id"], 0.0):
        print(f"Decision: no coin matches (Kev's p for none is {none_p:.2f}).")
        return
    print("Decision: Kev's pick first, then the other finalists in order.")
    for rank, coin in enumerate(ranked[:3], 1):
        print_coin(rank, coin, probs.get(coin["product_id"], 0.0), label="kev p")


if __name__ == "__main__":
    main()
