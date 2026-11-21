"""Build (query, answer) pairs for fine-tuning a model that names coins.

The answer is the coin's name. A name shared by two coins gets the product ID
in brackets, so every answer points to one coin.

The description copies the Slovak name into its text. Each query removes the
name, or the model could copy it from the query and learn nothing about the
coin.

Each coin's sentences are split into a training pool and a held-out pool. The
training queries use only the training pool. The eval queries use only the
held-out pool, so the eval measures facts the model did not see for that coin.
"""

import argparse
import collections
import glob
import json
import os
import random
import re

HERE = os.path.dirname(os.path.abspath(__file__))
DATA_DIR = os.path.join(HERE, "..", "data")
OUT_DIR = os.path.join(HERE, "pairs")

PROMPT = "Coin description: {query}\nCoin name:"
MAX_LEN = 320

SENTENCE_END = re.compile(r"(?<=[.!?])\s+(?=[A-ZÁČĎÉÍĹĽŇÓÔŔŠŤÚÝŽ\"„(])")
NAME_SENTENCE = re.compile(r"Slovak name|name is", re.IGNORECASE)


def norm(text):
    return " ".join(text.split())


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


def answers(coins):
    """The name, with the product ID added when another coin has the same name."""
    counts = collections.Counter(c["name"] for c in coins)
    return {
        c["product_id"]: f"{c['name']} [{c['product_id']}]" if counts[c["name"]] > 1 else c["name"]
        for c in coins
    }


def sentences_without_name(coin):
    """The description's sentences, with the coin's own name removed."""
    name = norm(coin["name"])
    text = norm(coin.get("description") or "").replace(name, "")
    kept = []
    for sentence in SENTENCE_END.split(text):
        sentence = sentence.strip()
        if len(sentence.split()) < 4 or NAME_SENTENCE.search(sentence):
            continue
        kept.append(sentence)
    return kept


def split_pools(sentences, rng):
    """Hold out about 30 percent of the sentences, at least one. Keep the order."""
    if len(sentences) < 2:
        return sentences, []
    n_held = max(1, round(len(sentences) * 0.3))
    held = set(rng.sample(range(len(sentences)), n_held))
    train = [s for i, s in enumerate(sentences) if i not in held]
    eval_ = [s for i, s in enumerate(sentences) if i in held]
    return train, eval_


def read_rows(path):
    with open(path, encoding="utf-8") as f:
        return [json.loads(line) for line in f]


def encode(tok, rows):
    """Token IDs for each row, with -100 labels on the prompt so the loss skips it.

    tok is a Hugging Face tokenizer. The trainers share this, so both see the same tokens.
    """
    examples, skipped = [], 0
    for row in rows:
        prompt_ids = tok(PROMPT.format(query=row["query"]), add_special_tokens=False).input_ids
        target_ids = tok(" " + row["answer"], add_special_tokens=False).input_ids + [tok.eos_token_id]
        ids = prompt_ids + target_ids
        if len(ids) > MAX_LEN:
            skipped += 1
            continue
        labels = [-100] * len(prompt_ids) + target_ids
        examples.append((ids, labels))
    return examples, skipped


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--data-dir", default=DATA_DIR)
    parser.add_argument("--out-dir", default=OUT_DIR)
    parser.add_argument("--subsets", type=int, default=3,
                        help="random partial descriptions per coin for training, besides the full one")
    parser.add_argument("--seed", type=int, default=0)
    args = parser.parse_args(argv)

    rng = random.Random(args.seed)
    coins = load_coins(args.data_dir)
    answer = answers(coins)
    os.makedirs(args.out_dir, exist_ok=True)

    train_rows, eval_rows = [], []
    leaks = 0
    no_training_text = 0
    for coin in coins:
        pid = coin["product_id"]
        sentences = sentences_without_name(coin)
        if not sentences:
            no_training_text += 1
            continue
        train_pool, eval_pool = split_pools(sentences, rng)
        if norm(coin["name"]) in " ".join(sentences):
            leaks += 1

        train_rows.append({"product_id": pid, "query": " ".join(train_pool), "answer": answer[pid]})
        for _ in range(args.subsets):
            size = rng.randint(1, len(train_pool))
            subset = rng.sample(train_pool, size)
            train_rows.append({"product_id": pid, "query": " ".join(subset), "answer": answer[pid]})

        if eval_pool:
            eval_rows.append({"product_id": pid, "query": " ".join(eval_pool), "answer": answer[pid]})

    for name, rows in (("train", train_rows), ("eval", eval_rows)):
        with open(os.path.join(args.out_dir, f"{name}.jsonl"), "w", encoding="utf-8") as f:
            for row in rows:
                f.write(json.dumps(row, ensure_ascii=False) + "\n")

    shared = sum(1 for v in answer.values() if " [" in v)
    print(f"coins: {len(coins)}")
    print(f"answers with a product ID because the name is shared: {shared}")
    print(f"training rows: {len(train_rows)}, eval rows: {len(eval_rows)}")
    print(f"coins with no usable text after removing the name: {no_training_text}")
    print(f"coins whose name still appears in the text: {leaks}")


if __name__ == "__main__":
    main()
