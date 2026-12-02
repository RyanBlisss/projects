"""Lexical retrieval over the whole catalog, with English and Slovak terms matched.

Each coin is indexed as one BM25 document: name, categories, description and the
info fields. Before a query is scored:
  - diacritics are stripped on both sides, so "kôň" and "kon" are one word;
  - number words become digits (fifty, 50);
  - English and Slovak words are mapped both ways (TERMS and DICTIONARY), because the
    names are Slovak and the descriptions English;
  - a number followed by a unit ("2 cent", "10 eur", "quarter") becomes one denomination
    token, so "2 cent" no longer matches a 1 cent coin as well as a 2 cent one;
  - a word the catalog never uses is replaced by catalog words one or two edits away
    (betoven, beethoven).

    from retrieve import Retriever
    r = Retriever(coins)
    r.search("silver in the middle but gold on the outside", 20)
"""

import heapq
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
    # A common misspelling of finnish. It also matches "proof finish" descriptions, a smaller cost.
    "finish": ["fínsko", "finsko", "suomi", "finland"],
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

# English and Slovak words for the same thing. Written from the 700 most frequent description
# words and the 400 most frequent name words of the catalog, not from any eval query.
# Each line is one concept: English words | Slovak words. Lookup goes both ways, by stem.
DICTIONARY = """
horse | kon zriebä
lion | lev
eagle | orol
bird | vtak
owl | sova
bee | vcela
wolf | vlk
bear | medved
deer stag | jelen
elk | los
dog | pes
cat | macka
fish | ryba
hare rabbit | zajac kralik
butterfly | motyl
crocodile | krokodil
llama | lama
snake | had
dragon | drak
griffin | grif
swan | labut
dove | holubica
crow | vrana
mouflon | muflon
ibex | kozorozec
bull | byk
animal | zviera
ship boat | lod clun
sail sails sailing | plachetnica plachta
train locomotive | vlak lokomotiva
car | auto
airplane aircraft plane | lietadlo
bridge | most
tower | veza
castle | hrad
chateau | zamok
palace | palac
church | kostol
cathedral | katedrala dom
temple | chram
town hall | radnica
gate | brana
house | dom
building | budova
column | stlp
statue sculpture | socha
map | mapa
globe | globus
flag | vlajka
crown | koruna
cross | kriz
star stars | hviezda hviezdy
sun | slnko
moon | mesiac
tree | strom
flower | kvet
leaf leaves | list
oak | dub
harp | harfa
guitar | gitara
book | kniha
piano | klavir
microphone | mikrofon
sword | mec
shield | stit
key keys | kluc
heart | srdce
hand | ruka
face | tvar
head | hlava
portrait | portret
king | kral
queen | kralovna
pope | papez
prince | princ
princess | princezna
knight | rytier
rider horseman | jazdec
soldier | vojak
woman women | zena zeny
man men | muz muzi
child children | dieta deti
saint | svaty
mountain | hora
lake | jazero
river | rieka
sea | more
island | ostrov
forest | les
water | voda
wedding marriage | svadba sobas
anniversary | vyrocie
years | rokov
year | rok
birth | narodenie
death | umrtie
war | vojna
peace | mier
independence | nezavislost
constitution | ustava
unification | zjednotenie
union | unia
presidency | predsednictvo
parliament | parlament
football | futbal
basketball | basketbal
olympic olympics | olympijske olympiada
games | hry
jump | skok
music | hudba
anthem | hymna
university | univerzita
police | policia
firefighters | hasici
nature | priroda
climate | klima
research | vyskum
earth | zem
planet | planeta
zone | pasmo zona
world | svet
day | den
freedom liberty | sloboda
journey road way | cesta
life | zivot
battle | bitka
garden | zahrada
cave | jaskyna
throne | tron
care | starostlivost
protection | ochrana
set | sada subor
coin | minca
coins | mince
silver | striebro strieborna
gold | zlato zlata
colored colour coloured color | farebna
damaged | poskodena
card | karta
christmas | vianoce vianocna
new year | novorocna
european | europsky europskej
"""

# A number followed by one of these words is a denomination.
UNITS = {
    "euro": "eur", "eur": "eur", "eura": "eur", "eurá": "eur", "eurо": "eur",
    "cent": "cent", "centov": "cent", "centy": "cent", "centa": "cent", "centu": "cent",
    "cents": "cent", "c": "cent", "ct": "cent",
    "dollar": "usd", "dollars": "usd", "dolar": "usd", "dolarov": "usd", "dolare": "usd",
}
DENOMINATION = re.compile(r"(\d+(?:[.,]\d+)?|1/4)\s*(€|[a-z]+)")
STEM_SUFFIXES = ("ami", "ach", "ych", "ymi", "eho", "emu", "ich", "ing", "ies", "es", "ed",
                 "ou", "om", "ov", "ej", "ho", "mu", "ia", "ie", "iu",
                 "a", "e", "i", "o", "u", "y", "s")
FEATURES = frozenset({"denomination", "fuzzy", "dictionary", "country", "idfcap"})  # "stop" is optional: no measured gain


def fold(text):
    """Lowercase and remove diacritics."""
    decomposed = unicodedata.normalize("NFKD", text.lower())
    return "".join(ch for ch in decomposed if not unicodedata.combining(ch))


def tokens(text):
    return re.findall(r"[a-z0-9]+", fold(text))


def stem(token):
    """Strip one common Slovak or English ending, so the dictionary finds inflected words
    (vlkom, vlka -> vlk). Digits and short words stay as they are."""
    if len(token) < 4 or not token.isalpha():
        return token
    for suffix in STEM_SUFFIXES:
        if token.endswith(suffix) and len(token) - len(suffix) >= 3:
            return token[: -len(suffix)]
    return token


def denominations(text):
    """Denomination tokens, such as d2cent or d10eur, for each number-and-unit pair in text."""
    folded = fold(text).replace("€", " eur ")
    out = []
    for number, unit in DENOMINATION.findall(folded):
        if unit in UNITS:
            out.append(f"d{number.replace(',', '.').replace('/', '_')}{UNITS[unit]}")
    if re.search(r"\bquarters?\b", folded) and not re.search(r"\bquarter\s+euro", folded):
        out.append("d25cent")
    if re.search(r"\b(1/4|quarter)\s*euro", folded):
        out.append("d1_4eur")
    return [t.replace(".50", ".5").replace(".0", "") for t in out]


# Slovak diminutive endings, after stem() and folding: domcek, mostik, hradok, lodick(a).
DIMINUTIVES = ("ick", "ock", "cek", "cok", "ik", "ok", "ek")


def translate(dictionary, word):
    """English words for a Slovak word, by its stem. A diminutive that is not in the dictionary
    falls back to its base word: domcekom -> dom, mostik -> most, vtacik -> vtac -> vtak."""
    if not dictionary:
        return set()
    base = stem(word)
    if base in dictionary:
        return set(dictionary[base])
    for suffix in DIMINUTIVES:
        if base.endswith(suffix) and len(base) - len(suffix) >= 2:
            root = base[: -len(suffix)]
            for candidate in (root, root[:-1] + "k" if root.endswith("c") else None, stem(root)):
                if candidate and candidate in dictionary:
                    return set(dictionary[candidate])
    return set()


def dictionary_map():
    """Slovak stem -> the English words for it. Only Slovak query words are translated: the
    descriptions are English and hold every fact, so English words already match them."""
    out = {}
    for line in DICTIONARY.strip().splitlines():
        english, slovak = line.split("|")
        for word in tokens(slovak):
            out.setdefault(stem(word), set()).update(tokens(english))
    return out


def english_country(coin):
    """The English country name the description pairs with the Slovak one, if it does."""
    country = (coin.get("info") or {}).get("country")
    if not country:
        return None
    found = re.search(r"from (?:the )?([A-Z][A-Za-z ]+?), " + re.escape(country), coin.get("description") or "")
    return found.group(1) if found and found.group(1) != country else None


def country_map(coins):
    """Slovak country stem -> the catalog's words for that country, Slovak and English.

    Slovak country adjectives share the country's stem: fínska, fínsky and Fínsko all stem
    to finsk. So a query that says "fínska minca" matches the coins named Fínsko, and the
    English name lets it match the descriptions too. Built from the catalog's country field.
    """
    english = {}
    for coin in coins:
        country = (coin.get("info") or {}).get("country")
        words = tokens(country or "")
        if len(words) != 1:
            continue
        name = english_country(coin)
        counts = english.setdefault(words[0], {})
        if name:
            counts[name] = counts.get(name, 0) + 1
    out = {}
    for country, counts in english.items():
        words = [country]
        if counts:
            words += tokens(max(counts, key=counts.get))
        out.setdefault(stem(country), set()).update(words)
    return out


def damerau(a, b, limit):
    """Edit distance with transpositions, or limit + 1 once it is clearly above limit."""
    if abs(len(a) - len(b)) > limit:
        return limit + 1
    prev2, prev = None, list(range(len(b) + 1))
    for i in range(1, len(a) + 1):
        cur = [i] + [0] * len(b)
        for j in range(1, len(b) + 1):
            cost = a[i - 1] != b[j - 1]
            cur[j] = min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
            if i > 1 and j > 1 and a[i - 1] == b[j - 2] and a[i - 2] == b[j - 1]:
                cur[j] = min(cur[j], prev2[j - 2] + 1)
        if min(cur) > limit:
            return limit + 1
        prev2, prev = prev, cur
    return prev[-1]


def deletes(word, depth):
    out, frontier = set(), {word}
    for _ in range(depth):
        frontier = {w[:i] + w[i + 1:] for w in frontier for i in range(len(w))}
        out |= frontier
    return out


class Speller:
    """Maps a word the catalog never uses to the catalog words at most one edit away, or two
    for words of seven letters or more. Looks candidates up by deleted letters, like SymSpell."""

    def __init__(self, vocabulary):
        self.vocabulary = set(vocabulary)
        self.index = {}
        for word in self.vocabulary:
            if len(word) < 4 or not word.isalpha():
                continue
            for variant in deletes(word, self.limit(word)) | {word}:
                self.index.setdefault(variant, set()).add(word)

    @staticmethod
    def limit(word):
        return 2 if len(word) >= 7 else 1

    def correct(self, word):
        if word in self.vocabulary or len(word) < 4 or not word.isalpha():
            return []
        # An inflected form of a catalog word is not a typo: rysom is rys, vlkom is vlk. Without
        # this, rysom was "corrected" to rynom, one edit away, and the lynx coin was lost.
        base = stem(word)
        if base != word and len(base) >= 3 and base in self.vocabulary:
            return [base]
        limit = self.limit(word)
        found = set()
        for variant in deletes(word, limit) | {word}:
            found |= self.index.get(variant, set())
        scored = sorted((damerau(word, w, limit), w) for w in found)
        scored = [(d, w) for d, w in scored if d <= limit]
        if not scored:
            return []
        best = scored[0][0]
        return [w for d, w in scored if d == best]


SPELL_WEIGHT = 0.5  # a spelling guess counts half as much as a typed word; the typed word is kept

# Slovak prepositions and conjunctions, dropped from queries. Coin names use them ("sada so
# značkou", "karta so známkou"), so they are rare in this index and pulled such names up for any
# Slovak query that said "so sovou" or "s koňom". English ones need no list: the English
# descriptions use them everywhere, so their IDF is already near zero.
SLOVAK_STOP = frozenset({"a", "aj", "alebo", "s", "so", "z", "zo", "v", "vo", "na", "do", "od", "pre",
                         "pri", "po", "k", "ku", "o", "za", "je", "sa", "ktora", "ktory", "ktore"})

# Words that describe nearly every coin. They still cap a Slovak word's IDF, but they are never
# added to a query. "minca" and "mince" share the stem minc, so without this a query saying
# "minca" (one coin) also searched for "coins", which every set description repeats.
GENERIC = frozenset({"coin", "coins"})

DICTIONARY_WEIGHT = 0.5  # a translation counts half as much as a word the user typed, without idfcap


def expand(query, features=FEATURES, speller=None, dictionary=None, countries=None):
    """The query tokens, with number words turned into digits and English terms added.

    With the newer features, the tokens also carry denominations, spelling corrections
    and dictionary translations. Returns plain tokens; weighted_expand gives each one
    its weight.
    """
    return [token for token, _ in weighted_expand(query, features, speller, dictionary, countries)]


def weighted_expand(query, features=FEATURES, speller=None, dictionary=None, countries=None):
    """(token, weight) pairs. Typed words and country words weigh 1, translations less."""
    out = []
    words = [(word, 1.0) for word in tokens(query)]
    if speller is not None and "fuzzy" in features:
        # The typed word always stays. A spelling guess is added next to it, at SPELL_WEIGHT, so a
        # wrong guess cannot erase a correct word that the catalog just spells differently. The
        # stem of an inflected word (rysom -> rys) is not a guess and keeps full weight.
        fixed = []
        for word, _ in words:
            fixed.append((word, 1.0))
            for fix in speller.correct(word):
                fixed.append((fix, 1.0 if fix == stem(word) else SPELL_WEIGHT))
        words = fixed
    if "stop" in features:
        words = [(w, f) for w, f in words if w not in SLOVAK_STOP]
    for token, factor in words:
        out.append((token, factor))
        if token in NUMBER_WORDS:
            out.append((NUMBER_WORDS[token], factor))
        for alt in TERMS.get(token, []):
            out += [(t, factor) for t in tokens(alt)]
        if dictionary is not None and "dictionary" in features:
            # With idfcap the Slovak word is capped to its translation's IDF, so the two carry the
            # same information and the translation needs no discount.
            weight = 1.0 if "idfcap" in features else DICTIONARY_WEIGHT
            for alt in sorted(translate(dictionary, token)):
                if alt != token and alt not in GENERIC:
                    out.append((alt, weight * factor))
        if countries is not None and "country" in features:
            for alt in sorted(countries.get(stem(token), ())):
                if alt != token:
                    out.append((alt, factor))
    if "denomination" in features:
        out += [(t, 1.0) for t in denominations(query)]
    return out


def coin_tokens(coin, features=FEATURES):
    info = coin.get("info") or {}
    parts = [coin["name"]] * 3 + (coin.get("categories") or [])
    parts += [str(v) for v in info.values() if v not in (None, "")]
    parts.append(coin.get("description") or "")
    out = tokens(" ".join(parts))
    if "denomination" in features:
        out += denominations(f"{info.get('denomination') or ''} {coin['name']}")
    return out


class Retriever:
    def __init__(self, coins, features=FEATURES):
        self.coins = coins
        self.features = frozenset(features)
        docs = [coin_tokens(c, self.features) for c in coins]
        self.index = Bm25(docs)
        self.speller = Speller({t for d in docs for t in d}) if "fuzzy" in self.features else None
        self.dictionary = dictionary_map() if "dictionary" in self.features else None
        self.countries = country_map(coins) if "country" in self.features else None
        self.countries_slovak = {w for c in coins for w in tokens((c.get("info") or {}).get("country") or "")}

    def expand(self, query):
        return expand(query, self.features, self.speller, self.dictionary, self.countries)

    def gloss(self, query):
        """English words for the query: spelling fixes, dictionary translations of Slovak words,
        and English country names, including the one a misspelling like "finish" stands for.
        The encoder reads them after the query, because it matches the English descriptions far
        better than Slovak words. The Slovak forms that TERMS adds for BM25 are left out, since
        they only add noise for the encoder."""
        typed = tokens(query)
        words = typed
        if self.speller is not None:
            words = typed + [fix for word in typed for fix in self.speller.correct(word)]
        english_countries = set()
        if self.countries is not None:
            english_countries = {w for alts in self.countries.values() for w in alts} - set(self.countries_slovak)
        out = [w for w in words if w not in typed]
        for word in words:
            out += sorted(translate(self.dictionary, word) - GENERIC)
            alts = set(TERMS.get(word, ())) | set((self.countries or {}).get(stem(word), ()))
            out += sorted(alts & english_countries)
        seen = set(typed)
        return " ".join(w for w in out if not (w in seen or seen.add(w)))

    def idf_caps(self, query):
        """Typed Slovak word -> the highest IDF among its English words or its country's words.

        Slovak coin words are rare in this index because only some names use them, while the
        English descriptions use the English word everywhere: minca has IDF 5.6 and coin 0.1.
        Uncapped, "minca s koňom" ranks coins named "minca" above every coin showing a horse.
        """
        caps = {}
        if "idfcap" not in self.features:
            return caps
        for word in tokens(query):
            alts = translate(self.dictionary, word) | set((self.countries or {}).get(stem(word), ()))
            alts.discard(word)
            if not alts:
                continue
            # A word that only means "coin" weighs like the rarest-weighted of those words, which
            # is next to nothing. Otherwise the most informative translation sets the cap.
            if alts <= GENERIC:
                caps[word] = min(self.index.idf.get(alt, 0.0) for alt in alts)
            else:
                caps[word] = max(self.index.idf.get(alt, 0.0) for alt in alts - GENERIC)
        return caps

    def generic(self, word):
        """True for a Slovak word whose only translations say "coin", such as minca or mince."""
        alts = translate(self.dictionary, word)
        return bool(alts) and alts <= GENERIC

    def encoder_text(self, query):
        """The query for the sentence encoder: the typed words without the ones that only mean
        "coin", then the English gloss. The encoder otherwise matches the literal word minca in
        names such as "Novoročná minca", or mincí in every set name."""
        kept = [w for w in query.split() if not self.generic(fold(w).strip(".,!?"))]
        return " ".join(kept + [self.gloss(query)]).strip()

    def scores(self, query):
        """BM25 score of every coin. A query token adds its weight times its usual BM25 part."""
        out = [0.0] * len(self.coins)
        caps = self.idf_caps(query)
        for token, weight in weighted_expand(query, self.features, self.speller, self.dictionary, self.countries):
            idf = self.index.idf.get(token, 0.0)
            if token in caps:
                idf = min(idf, caps[token])
            idf *= weight
            for i, part in self.index.postings.get(token, ()):
                out[i] += idf * part
        return out

    def search(self, query, n):
        """Coins ranked by BM25 on the expanded query, as (coin, score) pairs."""
        scores = self.scores(query)
        ranked = heapq.nlargest(n, range(len(self.coins)), key=scores.__getitem__)
        return [(self.coins[i], scores[i]) for i in ranked if scores[i] > 0]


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
    print("tokens:", " ".join(retriever.expand(" ".join(args.query))))
    for rank, (coin, score) in enumerate(retriever.search(" ".join(args.query), args.n), 1):
        print(f"{rank:>2}. score={score:6.2f}  {coin['product_id']:>6}  {coin['name']}")


if __name__ == "__main__":
    main()
