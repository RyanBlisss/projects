"""Facts a query states and facts a coin has, and how many of them agree or conflict.

A query often names a fact that decides between near twins: the denomination (2 Euro, not
25 Euro), the year, the quality (BU, not Proof), the mint mark, a set instead of one coin, a card,
a coloured coin. Embeddings and rerankers see these as small differences between two very
similar texts. Here they are exact: each fact the query states is compared with the coin's catalog
fields, and counts as a match, a conflict, or unknown when the coin does not say.

    from facts import query_facts, CoinFacts
    wanted = query_facts("nemecká dvojka z roku 2014, značka F, UNC")
    coin_facts = CoinFacts(coins)
    matches, conflicts = coin_facts.compare(wanted, product_id)

Only facts the query states take part, so a query without a year never penalizes any year.
"""

import re

from retrieve import TERMS, country_map, denominations, fold, stem, tokens

# Slovak and English words that name a denomination without a number and unit side by side.
WORD_DENOMINATIONS = [
    (r"\bdvoj(?:ka|ku|ky|kou|eurovk\w*|eurov\w*)\b", "d2eur"),
    (r"\bjednoeurov\w*\b", "d1eur"),
    (r"\bpateurov\w*\b", "d5eur"),
    (r"\bdesateurov\w*\b", "d10eur"),
    (r"\bjednocent\w*\b", "d1cent"),
    (r"\bdvojcent\w*\b", "d2cent"),
    (r"\bpatcent\w*\b", "d5cent"),
    (r"\bdesatcent\w*\b", "d10cent"),
    (r"\bdvadsatcent\w*\b", "d20cent"),
    (r"\bpatdesiatcent\w*\b", "d50cent"),
    (r"\bnickels?\b", "d5cent"),
    (r"\bdimes?\b", "d10cent"),
]
# Number words before a unit: "dva eura", "dvadsat eur", "two euro", "twenty cents".
NUMBER_WORDS = {
    "jeden": "1", "jedno": "1", "jedna": "1", "one": "1",
    "dva": "2", "dve": "2", "two": "2",
    "tri": "3", "three": "3",
    "pat": "5", "five": "5",
    "desat": "10", "ten": "10",
    "dvadsat": "20", "twenty": "20",
    "dvadsatpat": "25", "twenty-five": "25",
    "patdesiat": "50", "fifty": "50",
}
NUMBER_UNIT = re.compile(r"\b(" + "|".join(map(re.escape, NUMBER_WORDS)) + r")\s+(eur\w*|cent\w*)\b")

QUALITY = [("proof", r"\bproof\b|\bzrkadlov\w*"),
           ("bu", r"\bbu\b|\bbrilliant uncirculated\b"),
           ("unc", r"\bunc\b|\buncirculated\b|\bobehov\w*")]
SET = re.compile(r"\bsad[auyeo]\w*\b|\bsets?\b|\b\d+\s*(?:minci|mince|coins)\b|\bkompletn\w*")
CARD = re.compile(r"\bkart(?:a|e|u|ou|icke|icka|icku|ach)?\b|\bcoin ?cards?\b|\bcards?\b")
COLOURED = re.compile(r"\bfarebn\w*|\bcolou?r(?:ed|ful)?\b|\bpainted\b|\bmalovan\w*")
# A mint letter after a word that announces it, or a lone capital letter in quotes.
MINT_AFTER = re.compile(r"(?:znack\w*|pismen\w*|mincov\w*|mint ?mark|mark|mint|letter)\s+(?:mincovne\s+)?[\"'„“]?([a-z])\b")
MINT_QUOTED = re.compile(r"[\"'„“]([ADFGJPS])[\"'“”]")
# Named marks (Luxembourg's bridge and lion, the Finnish/Dutch raven and so on) after the word for mark.
NAMED_MARKS = {"most": "most", "mostom": "most", "mosta": "most", "bridge": "most",
               "lev": "lev", "leva": "lev", "levom": "lev", "lion": "lev",
               "havran": "havran", "havranom": "havran", "havrana": "havran", "raven": "havran"}
YEAR = re.compile(r"(?<!\d)(19[5-9]\d|20[0-3]\d)(?!\d)")


class Countries:
    """Finds the countries a text names, as the catalog's own country keys.

    Built from retrieve.country_map: each catalog country (Rakúsko) with its Slovak stem and the
    English name the descriptions pair with it (Austria). A query word matches by its stem, so
    rakúska, rakúsky and austria all find Rakúsko. English adjectives go through retrieve.TERMS
    first (austrian -> rakusko).
    """

    def __init__(self, coins):
        # The catalog spells some countries two ways (Čína and China). Keys that share a word stem
        # are one country, named by the first key seen.
        self.of_stem = {}
        for key, words in country_map(coins).items():
            stems = {stem(word) for word in words}
            canonical = next((self.of_stem[s] for s in stems if s in self.of_stem), key)
            for s in stems:
                self.of_stem.setdefault(s, canonical)

    def find(self, text):
        found = set()
        for word in tokens(text):
            for candidate in [word] + [fold(t) for t in TERMS.get(word, [])]:
                key = self.of_stem.get(stem(candidate))
                if key:
                    found.add(key)
        return found


def query_facts(query, countries=None):
    """The facts a query states: denominations, years, quality, mint, countries (when a Countries
    is given), and set, card, coloured flags."""
    text = fold(query)
    denoms = set(denominations(query))
    for pattern, token in WORD_DENOMINATIONS:
        if re.search(pattern, text):
            denoms.add(token)
    for number, unit in NUMBER_UNIT.findall(text):
        denoms.add(f"d{NUMBER_WORDS[number]}{'cent' if unit.startswith('cent') else 'eur'}")
    quality = next((name for name, pattern in QUALITY if re.search(pattern, text)), None)
    mint = None
    found = MINT_QUOTED.search(query) or MINT_AFTER.search(text)
    if found:
        mint = found.group(1).upper()
    after = re.findall(r"(?:znack\w*|mark|with)\s+[\"'„“]?(\w+)", text)
    before = re.findall(r"(\w+)\s+(?:mark|znack\w*)\b", text)
    for word in after + before:
        if word in NAMED_MARKS:
            mint = NAMED_MARKS[word]
    return {
        "countries": countries.find(query) if countries else set(),
        "denoms": denoms,
        "years": set(YEAR.findall(text)),
        "quality": quality,
        "mint": mint,
        "set": bool(SET.search(text)),
        "card": bool(CARD.search(text)),
        "coloured": bool(COLOURED.search(text)),
    }


def coin_quality(name, info_quality):
    tail = re.search(r"\(([^()]*)\)\s*$", name)
    text = fold(tail.group(1)) if tail else ""
    for word in ("proof", "bu", "unc"):
        if re.search(rf"\b{word}\b|x{word}\b", text):
            return word
    return fold(info_quality or "") or None


class CoinFacts:
    """The facts of every coin in the catalog, computed once."""

    def __init__(self, coins):
        self.countries = Countries(coins)
        self.facts = {c["product_id"]: self.of(c) for c in coins}
        for coin in coins:
            self.facts[coin["product_id"]]["country"] = next(
                iter(self.countries.find((coin.get("info") or {}).get("country") or "")), None)

    def query(self, query):
        """query_facts with this catalog's countries."""
        return query_facts(query, self.countries)

    @staticmethod
    def of(coin):
        name, info = coin["name"], coin.get("info") or {}
        folded = fold(name)
        marks = {m.upper() if len(m) == 1 else fold(m) for m in re.findall(r'"([^"]*)"', name)}
        letters = {ch for m in marks if m.isupper() and len(m) <= 5 for ch in m}
        named = {NAMED_MARKS[w] for w in re.findall(r"\w+", folded) if w in NAMED_MARKS and "znack" in folded}
        named |= {NAMED_MARKS.get(fold(m), "") for m in marks}
        is_set = bool(re.search(r"\bsad[auy]\b|\b\d+\s*(?:minci|mince)\b", folded))
        return {
            "denoms": set(denominations(f"{info.get('denomination') or ''} {name}")),
            "year": str(info["year"]) if info.get("year") else None,
            # Every 4-digit year the coin mentions anywhere, so a date on the coin is not a conflict.
            "years": set(YEAR.findall(f"{name} {coin.get('description') or ''}")),
            "quality": coin_quality(name, info.get("quality")),
            "mints": letters | (named - {""}),
            "set": is_set,
            # Many coins sold in a card say so only in their category ("2 Euro BU karty") or description.
            "card": bool(re.search(r"\bkart[ay]\b|\bcard\b", folded)
                         or any("kart" in fold(c) for c in coin.get("categories") or [])
                         or re.search(r"\b(?:in|inside|into) (?:a|the) (?:coin ?)?card\b", coin.get("description") or "", re.I)),
            "coloured": "farebn" in folded,
            # A special edition of a design: a named mark ("francúzska značka", so značkou "most")
            # or a gilded coin. The plain coin is the default when the query names none of them.
            "special": bool(re.search(r"\bznack|\bpozlat", folded)) or bool(named - {""}),
        }

    def extras(self, wanted, pid):
        """How many special features the coin has that the query did not ask for: colour, and a
        named mark or gilding. Used only to order coins the conflicts leave tied."""
        coin = self.facts[pid]
        return int(coin["coloured"] and not wanted["coloured"]) + int(coin["special"] and not wanted["mint"])

    def compare(self, wanted, pid):
        """(matches, conflicts) between the query's facts and the coin's."""
        coin = self.facts[pid]
        matches = conflicts = 0
        if wanted.get("countries") and coin["country"]:
            if coin["country"] in wanted["countries"]:
                matches += 1
            else:
                conflicts += 1
        if wanted["denoms"] and coin["denoms"] and not coin["set"]:
            if wanted["denoms"] & coin["denoms"]:
                matches += 1
            else:
                conflicts += 1
        for year in wanted["years"]:
            if year == coin["year"]:
                matches += 1
            elif year not in coin["years"]:
                conflicts += 1
        if wanted["quality"] and coin["quality"]:
            if wanted["quality"] == coin["quality"]:
                matches += 1
            else:
                conflicts += 1
        if wanted["mint"]:
            if wanted["mint"] in coin["mints"]:
                matches += 1
            elif coin["mints"]:
                conflicts += 1
        # A set, a card and a coloured coin are each a different product from the plain coin.
        # The query asking for one and the coin not being one is a conflict. The other way round
        # counts only for sets, and only when the query names a denomination, since "card" and
        # "coloured" are often left out of a query.
        if wanted["set"]:
            if coin["set"]:
                matches += 1
            else:
                conflicts += 1
        elif coin["set"] and wanted["denoms"]:
            conflicts += 1  # "2 euro ..." asks for one coin, not a set
        for flag in ("card", "coloured"):
            if wanted[flag]:
                if coin[flag]:
                    matches += 1
                else:
                    conflicts += 1
        return matches, conflicts
