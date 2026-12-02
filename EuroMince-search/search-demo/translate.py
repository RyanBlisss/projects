"""Translate between Slovak and English with Qwen2.5-0.5B-Instruct.

The search translates Slovak queries into English, because the generator and the reranker
were trained on English text. The coin descriptions are translated into Slovak once, offline,
and the server looks them up when a query was Slovak.

    python translate.py "strieborná minca s koňom"            # one query, Slovak to English
    python translate.py --descriptions --limit 30              # sample Slovak descriptions
    python translate.py --descriptions                         # all of them, resumable

The model is quantized to 8 bits at load (about 0.5 GB), so it fits next to the
generator and the reranker under the server's memory cap.
"""

import argparse
import json
import os
import sys
import time

import mlx.core as mx
import mlx.nn as nn
from mlx_lm import load
from mlx_lm.generate import generate
from mlx_lm.sample_utils import make_sampler

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

DEFAULT_BASE = "Qwen/Qwen2.5-0.5B-Instruct"
DATA_DIR = os.path.join(HERE, "..", "data")
SK_DESCRIPTIONS = os.path.join(HERE, "translations", "descriptions-sk.jsonl")

QUERY_SYSTEM = "You translate Slovak search queries for a coin shop into English."
QUERY_PROMPT = (
    "Translate this coin search query from Slovak to English. Keep names, numbers and years "
    "as they are. Reply with the English query only.\n\n{text}"
)
DESCRIPTION_SYSTEM = "You translate coin descriptions from English into Slovak."
DESCRIPTION_PROMPT = (
    "Translate this coin description into Slovak. Keep names, numbers, years and inscriptions "
    "as they are. Reply with the Slovak text only.\n\n{text}"
)


class Translator:
    def __init__(self, base=DEFAULT_BASE, bits=8):
        self.model, self.tok = load(base)
        if bits:
            nn.quantize(self.model, group_size=64, bits=bits)
        self.model.eval()
        self.greedy = make_sampler(temp=0.0)

    def _run(self, system, prompt, text, max_tokens):
        messages = [{"role": "system", "content": system}, {"role": "user", "content": prompt.format(text=text)}]
        chat = self.tok.apply_chat_template(messages, tokenize=False, add_generation_prompt=True)
        out = generate(self.model, self.tok, prompt=chat, max_tokens=max_tokens, sampler=self.greedy)
        return " ".join(out.strip().strip('"').split())

    def to_english(self, query):
        """English version of a Slovak query. Short queries stay short."""
        n = len(self.tok.encode(query))
        return self._run(QUERY_SYSTEM, QUERY_PROMPT, query, max_tokens=2 * n + 8)

    def to_slovak(self, description):
        n = len(self.tok.encode(description))
        return self._run(DESCRIPTION_SYSTEM, DESCRIPTION_PROMPT, description, max_tokens=2 * n + 32)


def load_slovak_descriptions(path=SK_DESCRIPTIONS):
    """product_id -> Slovak description, from the offline translation file. Empty if missing."""
    out = {}
    if os.path.exists(path):
        with open(path, encoding="utf-8") as f:
            for line in f:
                row = json.loads(line)
                out[row["product_id"]] = row["description"]
    return out


def translate_descriptions(translator, args):
    from make_pairs import load_coins

    coins = load_coins(args.data_dir)
    done = load_slovak_descriptions(args.out)
    todo = [c for c in coins if c["product_id"] not in done and c.get("description")]
    if args.limit:
        todo = todo[: args.limit]
    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    print(f"{len(done)} done, {len(todo)} to translate", flush=True)
    started = time.time()
    with open(args.out, "a", encoding="utf-8") as out:
        for i, coin in enumerate(todo, 1):
            busy = time.perf_counter()
            text = translator.to_slovak(coin["description"])
            out.write(json.dumps({"product_id": coin["product_id"], "description": text}, ensure_ascii=False) + "\n")
            out.flush()
            if 0 < args.gpu_share < 1:
                time.sleep((time.perf_counter() - busy) * (1 - args.gpu_share) / args.gpu_share)
            if i % 25 == 0 or i == len(todo):
                rate = (time.time() - started) / i
                print(f"{i}/{len(todo)}  {rate:.1f}s each, about {rate * (len(todo) - i) / 3600:.1f} h left, "
                      f"peak {mx.get_peak_memory() / 2**30:.2f} GB", flush=True)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("query", nargs="*", help="a Slovak query to translate into English")
    parser.add_argument("--descriptions", action="store_true", help="translate the catalog descriptions into Slovak")
    parser.add_argument("--out", default=SK_DESCRIPTIONS)
    parser.add_argument("--limit", type=int, default=0)
    parser.add_argument("--base", default=DEFAULT_BASE)
    parser.add_argument("--bits", type=int, default=8, help="quantize to this many bits, 0 for float16")
    parser.add_argument("--data-dir", default=DATA_DIR)
    parser.add_argument("--cap-gb", type=float, default=3.0, help="MLX memory limit")
    parser.add_argument("--gpu-share", type=float, default=0.6)
    args = parser.parse_args(argv)

    cap = int(args.cap_gb * 2**30)
    mx.set_memory_limit(cap)
    mx.set_cache_limit(min(cap // 4, 512 * 2**20))
    translator = Translator(args.base, args.bits)
    if args.descriptions:
        return translate_descriptions(translator, args)
    query = " ".join(args.query)
    started = time.perf_counter()
    print(translator.to_english(query), f"({time.perf_counter() - started:.2f}s)")


if __name__ == "__main__":
    main()
