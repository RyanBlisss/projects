"""Embed the query and every coin card as vectors, and rank by cosine similarity.

A sentence encoder reads a text once and returns one vector for it. Every coin card is
encoded once, into an index, so a query costs one encoder pass and one dot product per coin.
The index covers the whole catalog, so it serves as a reranker over the pool and as a
search over every coin.

    python embed.py build                              # the default model and card
    python embed.py build --model intfloat/multilingual-e5-small --card facts
    python embed.py build --card name_desc_sk --device mps  # Slovak descriptions, for the experimental mode
    python embed.py search "silver coin with a horse"  # top 5 from the index
"""

import argparse
import os
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from make_pairs import load_coins  # noqa: E402

DATA_DIR = os.path.join(HERE, "..", "data")
INDEX_DIR = os.path.expanduser("~/.cache/euromince-search/embed")
DEFAULT_MODEL = "intfloat/multilingual-e5-base"

# The e5 family was trained with these prefixes, and its scores get worse without them.
PREFIXES = {"e5": ("query: ", "passage: ")}


def prefixes(model):
    for key, pair in PREFIXES.items():
        if key in model.lower():
            return pair
    return "", ""


class Embedder:
    """A sentence encoder on the CPU, so it never shares the GPU with an MLX job."""

    def __init__(self, model=DEFAULT_MODEL, device="cpu"):
        from sentence_transformers import SentenceTransformer

        self.model = SentenceTransformer(model, device=device)
        self.query_prefix, self.passage_prefix = prefixes(model)

    def encode(self, texts, query, batch=32, progress=False):
        """Unit vectors, one row per text. query picks the query prefix or the passage prefix."""
        prefix = self.query_prefix if query else self.passage_prefix
        vectors = self.model.encode(
            [prefix + text for text in texts],
            batch_size=batch,
            normalize_embeddings=True,
            show_progress_bar=progress,
        )
        return np.asarray(vectors, dtype=np.float32)


def index_path(model, card):
    return os.path.join(INDEX_DIR, f"{model.replace('/', '--')}-{card}.npz")


class Index:
    """Unit vectors for every coin, keyed by product ID. Dot products of unit vectors are cosines."""

    def __init__(self, model, card):
        self.path = index_path(model, card)
        if not os.path.exists(self.path):
            raise FileNotFoundError(
                f"no embedding index at {self.path}; build it with: "
                f"python embed.py build --model {model} --card {card}"
            )
        data = np.load(self.path)
        self.pids = data["pids"]
        self.vectors = data["vectors"]
        self.row = {int(pid): i for i, pid in enumerate(self.pids)}

    def scores(self, query_vector, pids):
        """Cosine similarity of the query with each coin, in the order of pids."""
        rows = [self.row[pid] for pid in pids]
        return self.vectors[rows] @ query_vector

    def top(self, query_vector, n):
        """The n coins most similar to the query across the whole catalog, best first."""
        sims = self.vectors @ query_vector
        order = np.argsort(-sims)[:n]
        return [int(self.pids[i]) for i in order]


def build(coins, card, model, batch=32, device="cpu"):
    from rerank import CARDS

    embedder = Embedder(model, device)
    started = time.time()
    texts = [CARDS[card](coin) for coin in coins]
    vectors = embedder.encode(texts, query=False, batch=batch, progress=True)
    os.makedirs(INDEX_DIR, exist_ok=True)
    path = index_path(model, card)
    np.savez(path, pids=np.array([c["product_id"] for c in coins], dtype=np.int64), vectors=vectors)
    print(f"{len(coins)} cards, {vectors.shape[1]} dimensions, {time.time() - started:.0f}s -> {path}", flush=True)
    return path


def search(coins, card, model, queries, n=5):
    embedder = Embedder(model)
    index = Index(model, card)
    by_pid = {c["product_id"]: c for c in coins}
    for query in queries:
        vector = embedder.encode([query], query=True)[0]
        print(repr(query))
        for pid in index.top(vector, n):
            print(f"  {by_pid[pid]['name'][:90]}")


def main(argv=None):
    from rerank import CARDS  # the card names are the choices, so the flags cannot drift from the builders

    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--data-dir", default=DATA_DIR)
    commands = parser.add_subparsers(dest="command", required=True)
    b = commands.add_parser("build", help="embed every coin card and save the index")
    b.add_argument("--model", default=DEFAULT_MODEL)
    b.add_argument("--card", default="name_desc", choices=sorted(CARDS))
    b.add_argument("--batch", type=int, default=32)
    b.add_argument("--device", default="cpu", help="cpu, or mps for the Apple GPU (about 8 minutes for the catalog)")
    s = commands.add_parser("search", help="print the top 5 coins for each query, from a built index")
    s.add_argument("queries", nargs="+")
    s.add_argument("--model", default=DEFAULT_MODEL)
    s.add_argument("--card", default="name_desc", choices=sorted(CARDS))
    args = parser.parse_args(argv)

    coins = load_coins(args.data_dir)
    if args.command == "build":
        build(coins, args.card, args.model, args.batch, args.device)
    else:
        search(coins, args.card, args.model, args.queries)


if __name__ == "__main__":
    main()
