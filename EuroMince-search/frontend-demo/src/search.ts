export type Coin = {
  id: number;
  name: string;
  url: string;
  description: string;
  // Experimental mode only: the reranker's probability for this coin among the candidates.
  score?: number;
};

export type Doc = { coin: Coin; name: string[]; body: string[] };

// Lowercase, strip diacritics (Slovak č, ľ, ô and so on), split into ASCII words.
export function tokenize(text: string): string[] {
  return (
    text
      .normalize("NFD")
      .replace(/[̀-ͯ]/g, "")
      .toLowerCase()
      .match(/[a-z0-9]+/g) ?? []
  );
}

export function buildIndex(coins: Coin[]): Doc[] {
  return coins.map((coin) => ({
    coin,
    name: tokenize(coin.name),
    body: tokenize(coin.description),
  }));
}

// A query word matches an indexed word exactly, or as the start of one, so a half-typed word still hits.
function matches(word: string, term: string): boolean {
  return term === word || (word.length >= 3 && term.startsWith(word));
}

// Each query word adds a weight: rarer words count more, and a name match counts three times a description match.
// The score is scaled by the share of query words the coin matches.
export function search(docs: Doc[], query: string, limit = 10): { coin: Coin; score: number }[] {
  const words = [...new Set(tokenize(query))];
  if (words.length === 0) return [];

  const weights = words.map((word) => {
    let hits = 0;
    for (const doc of docs) {
      if (doc.name.some((t) => matches(word, t)) || doc.body.some((t) => matches(word, t))) hits++;
    }
    return Math.log(1 + docs.length / (1 + hits));
  });

  const scored: { coin: Coin; score: number }[] = [];
  for (const doc of docs) {
    let score = 0;
    let matched = 0;
    words.forEach((word, i) => {
      const inName = doc.name.some((t) => matches(word, t));
      if (inName || doc.body.some((t) => matches(word, t))) {
        matched++;
        score += weights[i] * (inName ? 3 : 1);
      }
    });
    if (matched > 0) scored.push({ coin: doc.coin, score: score * (matched / words.length) });
  }

  return scored.sort((a, b) => b.score - a.score).slice(0, limit);
}
