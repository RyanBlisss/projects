"""Rerankers for the experimental search: each reads the query and the candidate coins and gives
every candidate a score. The higher the score, the better the coin matches. They only score the
coins they are given, so a reranker can reorder the list but never add or drop a coin.

Every reranker has score(query, english, pids, is_cancelled) and returns one float per pid, in
order. `query` is what the user typed, `english` its translation (the same text for an English
query). A new reranker, Kev for example, is one more class with that method and one more entry in
make_reranker().

    from rerankers import make_reranker
    reranker = make_reranker("ce:BAAI/bge-reranker-v2-m3", coins, card="sk")
    reranker.score("španielska minca s číslom 200", "Spanish coin with the number 200", pids)
"""

import json
import math
import os

HERE = os.path.dirname(os.path.abspath(__file__))
SK_CATALOG = os.path.join(HERE, "..", "coins-sk.json")


def load_slovak(path=SK_CATALOG):
    """product_id -> Slovak description, from coins-sk.json. Empty if the file is missing."""
    if not os.path.exists(path):
        return {}
    with open(path, encoding="utf-8") as f:
        return {c["product_id"]: c.get("description") or "" for c in json.load(f)}


class Cards:
    """The text a reranker reads for one coin: the name, then a description.

    kind "en" uses the English description, "sk" the Slovak one (from coins-sk.json, English when
    a coin has none), "both" the Slovak one and then the English one.
    """

    def __init__(self, coins, kind="en"):
        if kind not in ("en", "sk", "both"):
            raise ValueError(f"card must be en, sk or both, not {kind!r}")
        self.kind = kind
        self.by_pid = {c["product_id"]: c for c in coins}
        self.slovak = load_slovak() if kind != "en" else {}

    def __call__(self, pid):
        coin = self.by_pid[pid]
        english = coin.get("description") or ""
        slovak = self.slovak.get(pid) or english
        body = {"en": english, "sk": slovak, "both": f"{slovak} {english}"}[self.kind]
        return f"{coin['name']}. {body}"


def softmax(values):
    if not values:
        return []
    top = max(values)
    weights = [math.exp(v - top) for v in values]
    total = sum(weights)
    return [w / total for w in weights]


class GeneratorReranker:
    """The fine-tuned name generator (ask_mlx.py) as a reranker: the log probability of the model
    writing each candidate's catalog name after the query, turned into probabilities over the
    candidates. It reads the English translation, since it was trained on English, and only the
    names, never the descriptions."""

    name = "generator"

    def __init__(self, asker, names):
        self.asker = asker
        self.names = names  # product ID -> the name the generator was trained to write

    def score(self, query, english, pids, is_cancelled=lambda: False):
        return softmax(self.asker.score(english, [self.names[pid] for pid in pids], is_cancelled=is_cancelled))


class CrossEncoderReranker:
    """A cross-encoder (sentence-transformers CrossEncoder): one pass of the model reads the query
    and one coin card together and returns a relevance score. All candidates go in one batch.

    Multilingual models read the query as typed, so `english` is only used when use_english is set.
    """

    def __init__(self, model, cards, device=None, max_length=512, use_english=False):
        import torch
        from sentence_transformers import CrossEncoder

        device = device or ("mps" if torch.backends.mps.is_available() else "cpu")
        self.model = CrossEncoder(model, device=device, max_length=max_length,
                                  model_kwargs={"torch_dtype": torch.float16} if device != "cpu" else {})
        self.name = f"ce:{model}"
        self.cards = cards
        self.use_english = use_english

    def score(self, query, english, pids, is_cancelled=lambda: False):
        if not pids:
            return []
        text = english if self.use_english else query
        scores = self.model.predict([(text, self.cards(pid)) for pid in pids], batch_size=len(pids),
                                    show_progress_bar=False)
        return [float(s) for s in scores]


def make_reranker(spec, coins, card="en", asker=None, names=None, **kwargs):
    """spec "generator" or "ce:<Hugging Face model id>"."""
    if spec == "generator":
        return GeneratorReranker(asker, names)
    if spec.startswith("ce:"):
        return CrossEncoderReranker(spec[3:], Cards(coins, card), **kwargs)
    raise ValueError(f"unknown reranker {spec!r}")
