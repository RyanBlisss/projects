"""Lexical retrieval over the whole catalog, with English and Slovak terms matched.

Each coin is indexed as one BM25 document: name, categories, description and the
info fields. Before a query is scored, its English words are expanded into the
Slovak words the catalog uses (Spain, Španielsko), number words become digits
(fifty, 50), and diacritics are stripped on both sides.

    from retrieve import Retriever
    r = Retriever(coins)
    r.search("silver in the middle but gold on the outside", 20)
"""

import re
import unicodedata

from search_demo import Bm25

NUMBER_WORDS = {
    "one": "1", "two": "2", "three": "3", "four": "4", "five": "5", "six": "6",
    "seven": "7", "eight": "8", "nine": "9", "ten": "10", "twenty": "20",
    "fifty": "50", "hundred": "100", "quarter": "25",
}

# English words that appear in queries, mapped to catalog terms. Hand-written.
TERMS = {
    "spain": ["spanielsko", "espana"], "spanish": ["spanielsko", "espana"],
    "greece": ["grecko"], "greek": ["grecko"],
    "finland": ["fínsko", "finsko", "suomi"], "finnish": ["fínsko", "finsko", "suomi"],
    "slovenia": ["slovinsko", "slovenija"], "slovenian": ["slovinsko", "slovenija"],
    "austria": ["rakusko", "osterreich"], "austrian": ["rakusko", "osterreich"],
    "estonia": ["estonsko", "eesti"], "estonian": ["estonsko", "eesti"],
    "lithuania": ["litva", "lietuva"], "lithuanian": ["litva", "lietuva"],
    "latvia": ["lotyssko"], "latvian": ["lotyssko"],
    "portugal": ["portugalsko"], "portuguese": ["portugalsko"],
    "belgium": ["belgicko"], "belgian": ["belgicko"],
    "germany": ["nemecko"], "german": ["nemecko"],
    "netherlands": ["holandsko"], "dutch": ["holandsko"],
    "france": ["francuzsko"], "french": ["francuzsko"],
    "italy": ["taliansko"], "italian": ["taliansko"],
    "slovakia": ["slovensko"], "slovak": ["slovensko"],
    "vatican": ["vatikan"], "uruguay": ["uruguaj"], "uruguayan": ["uruguaj"],
    "usa": ["usa"], "american": ["usa"], "united": ["usa"], "states": ["usa"],
    "silver": ["striebor", "strieborny", "strieborna", "silver", "silvery"],
    "gold": ["zlat", "zlaty", "zlata", "gold", "golden", "goldcoloured", "gold-toned"],
    "bimetallic": ["bimetal", "bimetallic"], "two-tone": ["bimetal"],
    "lion": ["lev", "lion"], "bird": ["vtak", "bird"], "horse": ["kon", "horses", "horse"],
    "ship": ["lod", "sailing", "ship"], "tanker": ["tanker"],
    "cross": ["kriz", "cross"], "church": ["kostol", "church"],
    "palace": ["zamok", "palac", "palace"],
    "proof": ["proof"], "uncirculated": ["unc"], "brilliant": ["bu"],
}


def fold(text):
    """Lowercase and remove diacritics."""
    decomposed = unicodedata.normalize("NFKD", text.lower())
    return "".join(ch for ch in decomposed if not unicodedata.combining(ch))


def tokens(text):
    return re.findall(r"[a-z0-9]+", fold(text))


def expand(query):
    """The query tokens, with number words turned into digits and English terms added."""
    out = []
    for token in tokens(query):
        out.append(token)
        if token in NUMBER_WORDS:
            out.append(NUMBER_WORDS[token])
        for alt in TERMS.get(token, []):
            out += tokens(alt)
    return out


def coin_tokens(coin):
    info = coin.get("info") or {}
    parts = [coin["name"]] * 3 + (coin.get("categories") or [])
    parts += [str(v) for v in info.values() if v not in (None, "")]
    parts.append(coin.get("description") or "")
    return tokens(" ".join(parts))


class Retriever:
    def __init__(self, coins):
        self.coins = coins
        self.index = Bm25([coin_tokens(c) for c in coins])

    def search(self, query, n):
        """Coins ranked by BM25 on the expanded query, as (coin, score) pairs."""
        scores = self.index.scores(expand(query))
        ranked = sorted(range(len(self.coins)), key=lambda i: scores[i], reverse=True)
        return [(self.coins[i], scores[i]) for i in ranked[:n] if scores[i] > 0]


def main(argv=None):
    import argparse
    import os

    from make_pairs import load_coins

    parser = argparse.ArgumentParser(description="Search the catalog with BM25 and term expansion.")
    parser.add_argument("query", nargs="+", help="a description of the coin")
    parser.add_argument("-n", type=int, default=10, help="how many coins to show")
    parser.add_argument("--data-dir", default=os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "data"))
    args = parser.parse_args(argv)

    retriever = Retriever(load_coins(args.data_dir))
    for rank, (coin, score) in enumerate(retriever.search(" ".join(args.query), args.n), 1):
        print(f"{rank:>2}. score={score:6.2f}  {coin['product_id']:>6}  {coin['name']}")


if __name__ == "__main__":
    main()
