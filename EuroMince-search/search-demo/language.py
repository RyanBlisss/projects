"""Tell a Slovak query from an English one, with word counts from the catalog. No model.

The Slovak counts come from the shop's own Slovak text (raw/text, description_on_page),
the coin names and the categories. The English counts come from the English descriptions,
with the Slovak names, categories and country names taken out. A query is scored by naive
Bayes over its words, and Slovak-only letters (č, š, ž, ä, ô, ...) add strong evidence.
A query with no evidence either way, such as "2 euro malta 2012", gets the default.

    python language.py --build             # write lang_counts.json from the catalog
    python language.py "strieborna minca"  # sk
"""

import argparse
import collections
import glob
import json
import math
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from retrieve import fold, tokens  # noqa: E402

COUNTS = os.path.join(HERE, "lang_counts.json")
DATA_DIR = os.path.join(HERE, "..", "data")
RAW_TEXT = os.path.join(HERE, "..", "raw", "text")
VOCAB = 20000  # most frequent words kept per language
SLOVAK_LETTERS = set("äčďĺľňôŕšťýž")  # letters English and the other catalog languages rarely use
SHARED_ACCENTS = set("áéíóú")
MARGIN = 1.0  # log-odds a query needs to count as one language rather than neutral


def corpora(data_dir=DATA_DIR, raw_text=RAW_TEXT):
    from make_pairs import load_coins

    slovak, english = collections.Counter(), collections.Counter()
    for path in glob.glob(os.path.join(raw_text, "*.txt")):
        with open(path, encoding="utf-8") as f:
            for line in f:
                if line.startswith("description_on_page:") and not line.strip().endswith(": none"):
                    slovak.update(w for w in tokens(line.split(":", 1)[1]) if w.isalpha())
                elif line.startswith("- ") and ":" in line:  # Slovak facts, such as "- Krajina: Belgicko"
                    slovak.update(w for w in tokens(line) if w.isalpha())
    for coin in load_coins(data_dir):
        text = coin.get("description") or ""
        info = coin.get("info") or {}
        # The descriptions quote the Slovak name, category and metal, and pair the country names
        # as "Germany, Nemecko". Those Slovak parts are cut so they do not count as English.
        for slovak_part in [coin["name"], info.get("metal") or ""] + (coin.get("categories") or []):
            if slovak_part:
                text = text.replace(slovak_part, " ")
        if info.get("country"):
            text = text.replace(", " + info["country"], " ")
        described = set(tokens(text))
        english.update(w for w in tokens(text) if w.isalpha())
        # A name word the English description also uses is a proper noun (Schmidt, Malta),
        # which says nothing about the language.
        name_words = tokens(coin["name"] + " " + " ".join(coin.get("categories") or []))
        slovak.update(w for w in name_words if w.isalpha() and w not in described)
    return slovak, english


def build(path=COUNTS):
    slovak, english = corpora()
    out = {"sk": dict(slovak.most_common(VOCAB)), "en": dict(english.most_common(VOCAB))}
    with open(path, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False)
    print(f"wrote {path}: {len(out['sk'])} Slovak and {len(out['en'])} English words")


class Detector:
    def __init__(self, path=COUNTS):
        if not os.path.exists(path):
            build(path)
        with open(path, encoding="utf-8") as f:
            counts = json.load(f)
        self.logp = {}
        for lang, words in counts.items():
            total = sum(words.values()) + len(words)
            self.logp[lang] = ({w: math.log((c + 1) / total) for w, c in words.items()}, math.log(1 / total))

    def score(self, query):
        """Log-odds that the query is Slovak rather than English."""
        sk, sk_unseen = self.logp["sk"]
        en, en_unseen = self.logp["en"]
        score = 0.0
        for word in tokens(query):
            if not word.isalpha() or len(word) < 2 or (word not in sk and word not in en):
                continue  # numbers and unknown words say nothing about the language
            score += sk.get(word, sk_unseen) - en.get(word, en_unseen)
        lower = query.lower()
        score += 4.0 * len(SLOVAK_LETTERS & set(lower)) + 1.0 * len(SHARED_ACCENTS & set(lower))
        return score

    def detect(self, query, default="en"):
        """sk or en. Queries with no clear evidence get the default."""
        score = self.score(query)
        if score > MARGIN:
            return "sk"
        if score < -MARGIN:
            return "en"
        return default


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("query", nargs="*")
    parser.add_argument("--build", action="store_true", help="rebuild lang_counts.json from the catalog")
    args = parser.parse_args(argv)
    if args.build:
        build()
    if args.query:
        detector = Detector()
        query = " ".join(args.query)
        print(detector.detect(query), f"{detector.score(query):+.2f}")


if __name__ == "__main__":
    main()
