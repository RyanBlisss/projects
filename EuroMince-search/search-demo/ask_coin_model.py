"""Ask the fine-tuned model for a coin. It answers with the name of one catalog coin.

The decoder allows only the names in the catalog. It walks a trie of the
tokenized names, so the model cannot write a name that is not in the catalog.
Each answer comes with the probability of its name under the model.

    python3 ask_coin_model.py "a horse and stars on a coin"
    python3 ask_coin_model.py --eval pairs/eval.jsonl --limit 300
"""

import argparse
import json
import math
import os
import sys
import time

import torch
from peft import PeftModel
from transformers import AutoModelForCausalLM, AutoTokenizer

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from make_pairs import answers, load_coins  # noqa: E402
from train_model import DEFAULT_ADAPTER, PROMPT  # noqa: E402

DATA_DIR = os.path.join(HERE, "..", "data")


def build_trie(tok, names):
    """Nested dicts keyed by token ID. The EOS token ends each name."""
    root = {}
    for name in names:
        node = root
        for token in tok(" " + name, add_special_tokens=False).input_ids + [tok.eos_token_id]:
            node = node.setdefault(token, {})
    return root


class Asker:
    def __init__(self, base, adapter, names):
        self.device = torch.device("mps" if torch.backends.mps.is_available() else "cpu")
        self.tok = AutoTokenizer.from_pretrained(base)
        model = AutoModelForCausalLM.from_pretrained(base, dtype=torch.float32)
        self.model = PeftModel.from_pretrained(model, adapter).to(self.device).eval()
        self.trie = build_trie(self.tok, names)

    def ask(self, query, k=5):
        """Return up to k (name, probability) pairs, most likely first."""
        enc = self.tok(PROMPT.format(query=query), return_tensors="pt", add_special_tokens=False)
        enc = {key: value.to(self.device) for key, value in enc.items()}
        prompt_len = enc["input_ids"].shape[1]
        eos = self.tok.eos_token_id

        def allowed(batch_id, input_ids):
            node = self.trie
            for token in input_ids[prompt_len:].tolist():
                node = node.get(token)
                if node is None:
                    return [eos]
            return list(node.keys())

        with torch.no_grad():
            out = self.model.generate(
                **enc,
                max_new_tokens=48,
                num_beams=max(k, 5),
                num_return_sequences=k,
                do_sample=False,
                length_penalty=0.0,  # sequences_scores then holds the summed log probability
                prefix_allowed_tokens_fn=allowed,
                output_scores=True,
                return_dict_in_generate=True,
                pad_token_id=eos,
            )
        results = []
        for seq, score in zip(out.sequences, out.sequences_scores):
            text = self.tok.decode(seq[prompt_len:].tolist(), skip_special_tokens=True).strip()
            results.append((text, math.exp(float(score))))
        return results


def evaluate(asker, path, limit):
    with open(path, encoding="utf-8") as f:
        rows = [json.loads(line) for line in f]
    if limit:
        rows = rows[:limit]
    top1 = top5 = 0
    started = time.time()
    for row in rows:
        results = [name for name, _ in asker.ask(row["query"], k=5)]
        top1 += results[:1] == [row["answer"]]
        top5 += row["answer"] in results
    n = len(rows)
    print(f"queries: {n}  top-1: {top1 / n:.3f}  top-5: {top5 / n:.3f}  "
          f"{(time.time() - started) / n:.2f}s per query")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("query", nargs="*", help="a description of the coin")
    parser.add_argument("--base", default="Qwen/Qwen2.5-0.5B")
    parser.add_argument("--adapter", default=DEFAULT_ADAPTER)
    parser.add_argument("--data-dir", default=DATA_DIR)
    parser.add_argument("--eval", help="pairs file to score, for example pairs/eval.jsonl")
    parser.add_argument("--limit", type=int, default=0)
    args = parser.parse_args(argv)

    coins = load_coins(args.data_dir)
    names = list(answers(coins).values())
    asker = Asker(args.base, args.adapter, names)

    if args.eval:
        evaluate(asker, args.eval, args.limit)
        return
    query = " ".join(args.query)
    if not query:
        parser.error("give a description, or use --eval")
    for rank, (name, p) in enumerate(asker.ask(query), 1):
        print(f"{rank:>2}. p={p:.3f}  {name}")


if __name__ == "__main__":
    main()
