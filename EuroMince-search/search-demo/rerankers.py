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


COIN_INSTRUCTION = (
    "Given a search query that a coin collector typed in Slovak or English, judge whether the Document "
    "is the catalog entry of the coin they want: the same country, denomination and design, and the "
    "same year, quality, mint mark, set or card whenever the query states them."
)


class QwenYesNoReranker:
    """A Qwen3 reranker (Qwen/Qwen3-Reranker-0.6B and its larger siblings): a language model asked
    whether the document meets the query under an instruction, answering yes or no. The score is
    the probability of "yes" from the last token's logits, in the model's documented prompt format.
    The instruction says what counts as the same coin."""

    PREFIX = ("<|im_start|>system\nJudge whether the Document meets the requirements based on the Query and "
              "the Instruct provided. Note that the answer can only be \"yes\" or \"no\".<|im_end|>\n"
              "<|im_start|>user\n")
    SUFFIX = "<|im_end|>\n<|im_start|>assistant\n<think>\n\n</think>\n\n"

    def __init__(self, model, cards, instruction=COIN_INSTRUCTION, device=None, max_length=640):
        import torch
        from transformers import AutoModelForCausalLM, AutoTokenizer

        self.torch = torch
        self.device = device or ("mps" if torch.backends.mps.is_available() else "cpu")
        self.tok = AutoTokenizer.from_pretrained(model, padding_side="left")
        self.model = AutoModelForCausalLM.from_pretrained(
            model, dtype=torch.float16 if self.device != "cpu" else torch.float32).to(self.device).eval()
        self.yes = self.tok.convert_tokens_to_ids("yes")
        self.no = self.tok.convert_tokens_to_ids("no")
        self.prefix = self.tok.encode(self.PREFIX, add_special_tokens=False)
        self.suffix = self.tok.encode(self.SUFFIX, add_special_tokens=False)
        self.max_length = max_length
        self.name = f"qwen:{model}"
        self.cards = cards
        self.instruction = instruction

    def score(self, query, english, pids, is_cancelled=lambda: False):
        if not pids:
            return []
        texts = [f"<Instruct>: {self.instruction}\n<Query>: {query}\n<Document>: {self.cards(pid)}" for pid in pids]
        body = self.tok(texts, add_special_tokens=False, truncation=True,
                        max_length=self.max_length - len(self.prefix) - len(self.suffix))["input_ids"]
        batch = self.tok.pad({"input_ids": [self.prefix + ids + self.suffix for ids in body]},
                             padding=True, return_tensors="pt").to(self.device)
        with self.torch.no_grad():
            # The output layer runs on the last position only: over the whole sequence it would
            # be candidates x tokens x 152k vocabulary entries, about 2 GB for 10 candidates.
            hidden = self.model.model(**batch).last_hidden_state[:, -1, :]
            logits = self.model.lm_head(hidden).float()
        pair = self.torch.stack([logits[:, self.no], logits[:, self.yes]], dim=1)
        return self.torch.softmax(pair, dim=1)[:, 1].tolist()


def make_reranker(spec, coins, card="en", asker=None, names=None, **kwargs):
    """spec "generator", "ce:<Hugging Face model id>" or "qwen:<Qwen3 reranker id>"."""
    if spec == "generator":
        return GeneratorReranker(asker, names)
    if spec.startswith("ce:"):
        return CrossEncoderReranker(spec[3:], Cards(coins, card), **kwargs)
    if spec.startswith("qwen:"):
        return QwenYesNoReranker(spec[5:], Cards(coins, card), **kwargs)
    raise ValueError(f"unknown reranker {spec!r}")
