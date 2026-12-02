"""Build short typed training queries from catalog facts, for the reranker.

pairs/train.jsonl holds sentences copied from each coin's description, which is not how
people search. This script writes queries like "2 eur nemecko 2008 hamburg kostol" or
"silver coin statue of roland", built from a coin's name, country, denomination, year and
the things its description says the design shows. Some lose their diacritics, some get a
typo, some use Slovak words.

Every design that appears in eval_queries.txt is left out, so the realistic eval measures
queries for designs the reranker never trained on.

    python make_realistic.py                # writes pairs/realistic-train.jsonl
"""

import argparse
import json
import os
import random
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from eval_search import design_key, load_sets  # noqa: E402
from make_pairs import load_coins, sentences_without_name  # noqa: E402
from rerank import VISUAL, english_country  # noqa: E402
from retrieve import DICTIONARY, fold, tokens  # noqa: E402

DATA_DIR = os.path.join(HERE, "..", "data")
OUT = os.path.join(HERE, "pairs", "realistic-train.jsonl")

SHOWS = re.compile(r"\b(?:shows?|showing|depicts?|features?)\s+(?:an?|the|two|three)?\s*([^,.;]+)", re.IGNORECASE)
STOP = {"a", "an", "the", "of", "in", "on", "at", "and", "with", "its", "his", "her", "their", "is", "are", "to"}
FILLER = re.compile(r"\b(at the (?:upper|lower|left|right|top|bottom|center|centre)[a-z ]*|in the (?:center|centre|middle|field)|"
                    r"along the (?:rim|top|bottom|edge)|around the rim)\b", re.IGNORECASE)


def english_to_slovak():
    """English word -> a Slovak word for it, from retrieve.DICTIONARY."""
    out = {}
    for line in DICTIONARY.strip().splitlines():
        english, slovak = line.split("|")
        sk = tokens(slovak)
        for word in tokens(english):
            out.setdefault(word, sk[0])
    return out


def design_words(coin):
    """The Slovak design part of the name: no denomination, country, year, mint mark or quality."""
    name = re.sub(r"\s*\([^()]*\)\s*$", "", coin["name"])
    name = re.sub(r'"[^"]*"', " ", name)
    info = coin.get("info") or {}
    for part in (info.get("denomination"), info.get("country"), str(info.get("year") or "")):
        if part:
            name = name.replace(part, " ")
    name = re.sub(r"^\s*\d+(?:,\d+)?\s*(Euro|cent|dollar|dolár)\b", " ", name, flags=re.IGNORECASE)
    return [w for w in re.findall(r"[^\W\d_]+|\d+", name) if len(w) > 2 or w.isdigit()]


def visual_phrases(coin):
    """Short noun phrases for what the design shows, such as "statue of roland"."""
    out = []
    for sentence in sentences_without_name(coin):
        if not VISUAL.search(sentence):
            continue
        for found in SHOWS.finditer(sentence):
            phrase = FILLER.sub(" ", found.group(1))
            words = [w for w in re.findall(r"[A-Za-z]+", phrase)][:6]
            while words and words[-1].lower() in STOP:
                words.pop()
            if 1 <= len(words) and not all(w.lower() in STOP for w in words):
                out.append(" ".join(w.lower() for w in words[:5]))
    return out


def denomination_forms(coin, rng):
    denom = ((coin.get("info") or {}).get("denomination") or "").lower()
    found = re.match(r"([\d,/]+)\s*(euro|cent|dollar|dolár)", denom)
    if not found:
        return []
    number, unit = found.groups()
    if unit == "euro":
        return [f"{number} euro", f"{number} eur", f"{number}€", f"{number} eurá" if number in ("2", "3", "4") else f"{number} eur"]
    if unit == "cent":
        if "usa" in coin["name"].lower() and number == "25":
            return ["quarter", "25 cent"]
        return [f"{number} cent", f"{number} centov", f"{number} centy" if number in ("2", "3", "4") else f"{number} cent"]
    return ["dollar", "1 dollar", "dolar"]


def typo(word, rng):
    if len(word) < 5 or not word.isalpha():
        return word
    i = rng.randrange(1, len(word) - 1)
    kind = rng.choice(("drop", "swap", "double"))
    if kind == "drop":
        return word[:i] + word[i + 1:]
    if kind == "swap":
        return word[:i] + word[i + 1] + word[i] + word[i + 2:]
    return word[:i] + word[i] + word[i:]


def make_query(coin, rng, to_slovak):
    info = coin.get("info") or {}
    country_en = english_country(coin) or info.get("country") or ""
    country_sk = info.get("country") or ""
    year = str(info.get("year") or "")
    denoms = denomination_forms(coin, rng)
    design = design_words(coin)
    visual = visual_phrases(coin)
    kind = rng.choices(("name", "visual", "mixed", "slovak"), weights=(30, 35, 20, 15))[0]
    if kind == "visual" and not visual or kind == "slovak" and not visual:
        kind = "name"
    if kind == "name" and not design and visual:
        kind = "visual"
    parts = []
    if kind == "name":
        if design:
            k = min(len(design), rng.randint(1, 3))
            start = rng.randrange(0, len(design) - k + 1)
            parts.append(" ".join(design[start:start + k]))
        parts.append(rng.choice((country_sk, country_en, country_sk)))
        if denoms and rng.random() < 0.8:
            parts.append(rng.choice(denoms))
        if year and rng.random() < 0.6:
            parts.append(year)
    elif kind == "visual":
        parts.append(rng.choice(visual))
        if rng.random() < 0.5:
            parts.append(rng.choice(("coin", "silver coin", "gold coin", "coin with")) if rng.random() < 0.5 else "coin")
        if rng.random() < 0.6:
            parts.append(country_en)
        if denoms and rng.random() < 0.5:
            parts.append(rng.choice(denoms))
        if year and rng.random() < 0.3:
            parts.append(year)
    elif kind == "mixed":
        if design:
            parts.append(" ".join(design[: rng.randint(1, min(2, len(design)))]))
        parts.append(rng.choice(visual) if visual else "")
        parts.append(rng.choice((country_sk, country_en)))
        if denoms and rng.random() < 0.6:
            parts.append(rng.choice(denoms))
    else:
        phrase = " ".join(to_slovak.get(w, w) for w in rng.choice(visual).split() if w not in STOP)
        parts += [phrase, rng.choice(("minca", "minca s", "")), country_sk]
        if denoms and rng.random() < 0.5:
            parts.append(rng.choice(denoms))
    parts = [p for p in parts if p]
    if len(parts) > 1 and rng.random() < 0.3:
        rng.shuffle(parts)
    query = " ".join(parts).lower()
    if rng.random() < 0.5:
        query = fold(query)
    if rng.random() < 0.15:
        words = query.split()
        i = rng.randrange(len(words))
        words[i] = typo(words[i], rng)
        query = " ".join(words)
    return " ".join(query.split())


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--data-dir", default=DATA_DIR)
    parser.add_argument("--out", default=OUT)
    parser.add_argument("--per-coin", type=int, default=2)
    parser.add_argument("--seed", type=int, default=0)
    args = parser.parse_args(argv)

    rng = random.Random(args.seed)
    coins = load_coins(args.data_dir)
    realistic = load_sets(coins, ["realistic"])["realistic"]
    by_pid = {c["product_id"]: c for c in coins}
    held_out = {design_key(by_pid[pid]["name"]) for row in realistic for pid in row["accept"]}
    by_key = {}
    for coin in coins:
        by_key.setdefault(design_key(coin["name"]), []).append(coin["product_id"])
    to_slovak = english_to_slovak()

    rows, skipped = [], 0
    for coin in coins:
        key = design_key(coin["name"])
        if key in held_out:
            skipped += 1
            continue
        seen = set()
        for _ in range(args.per_coin):
            query = make_query(coin, rng, to_slovak)
            if len(query.split()) < 2 or query in seen:
                continue
            seen.add(query)
            # Same-design coins (other mint marks, other packaging) answer the query just as well,
            # so they must not be used as wrong answers.
            rows.append({"product_id": coin["product_id"], "query": query, "siblings": by_key[key]})
    os.makedirs(os.path.dirname(args.out), exist_ok=True)
    with open(args.out, "w", encoding="utf-8") as f:
        for row in rows:
            f.write(json.dumps(row, ensure_ascii=False) + "\n")
    print(f"{len(rows)} queries for {len(coins) - skipped} coins; {skipped} coins left out for the eval")
    for row in rng.sample(rows, 25):
        print(f"  {row['query']!r:<60} {by_pid[row['product_id']]['name'][:60]}")


if __name__ == "__main__":
    main()
