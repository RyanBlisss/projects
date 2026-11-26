import { useDeferredValue, useEffect, useMemo, useState } from "react";
import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { Search } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Separator } from "@/components/ui/separator";
import { buildIndex, search, type Coin } from "@/search";

const SITE = "https://www.euromince.sk";
const PREVIEW_CHARS = 200;
// AI requests wait until typing pauses, so one pause sends one request instead of one per keystroke.
const AI_DEBOUNCE_MS = 350;

type Mode = "keyword" | "rerank";

// "AI" is the reranked list: the model's 20 picks and the keyword's 20 picks, ordered in one pass.
const MODES: { value: Mode; label: string }[] = [
  { value: "rerank", label: "AI" },
  { value: "keyword", label: "Keyword" },
];

const RESULT_LIMIT = 5;

async function loadCoins(): Promise<Coin[]> {
  const response = await fetch("/coins.json");
  if (!response.ok) throw new Error(`coins.json returned HTTP ${response.status}`);
  return response.json();
}

async function searchAi(
  query: string,
  mode: Exclude<Mode, "keyword">,
  signal: AbortSignal,
): Promise<Coin[]> {
  const response = await fetch(`/api/search?q=${encodeURIComponent(query)}&mode=${mode}`, {
    signal,
  });
  if (!response.ok) throw new Error(`search returned HTTP ${response.status}`);
  const body: { results: Coin[] } = await response.json();
  return body.results;
}

function preview(text: string) {
  return text.length > PREVIEW_CHARS ? `${text.slice(0, PREVIEW_CHARS)}…` : text;
}

export function App() {
  const [query, setQuery] = useState("");
  const [mode, setMode] = useState<Mode>("rerank");
  // The list stays responsive while typing: React renders the old results until the search catches up.
  const deferredQuery = useDeferredValue(query);
  const trimmed = deferredQuery.trim();
  const hasQuery = trimmed.length > 0;

  const [settled, setSettled] = useState("");
  useEffect(() => {
    const timer = setTimeout(() => setSettled(query.trim()), AI_DEBOUNCE_MS);
    return () => clearTimeout(timer);
  }, [query]);

  const catalog = useQuery({
    queryKey: ["coins"],
    queryFn: loadCoins,
    staleTime: Infinity,
    enabled: mode === "keyword",
  });
  const index = useMemo(() => (catalog.data ? buildIndex(catalog.data) : null), [catalog.data]);
  const keywordRows = useMemo(
    () => (index && hasQuery ? search(index, trimmed, RESULT_LIMIT).map((r) => r.coin) : []),
    [index, hasQuery, trimmed],
  );

  // Changing the key aborts the previous request through the signal.
  const ai = useQuery({
    queryKey: ["search", mode, settled],
    queryFn: ({ signal }) => searchAi(settled, mode as Exclude<Mode, "keyword">, signal),
    enabled: mode !== "keyword" && settled.length > 0,
    placeholderData: keepPreviousData,
    retry: false,
  });

  const rows = mode === "keyword" ? keywordRows : hasQuery ? (ai.data ?? []) : [];
  const aiMode = mode !== "keyword";
  const searching = aiMode && hasQuery && ai.isFetching && !ai.data;
  const noMatch =
    hasQuery && !ai.isError && rows.length === 0 && (aiMode ? ai.isSuccess : index !== null);

  return (
    <div className="min-h-svh bg-background text-foreground">
      <main className="mx-auto w-full max-w-2xl px-4 py-16">
        <header className="flex items-baseline justify-between gap-4">
          <h1 className="text-sm font-medium tracking-tight">EuroMince search</h1>
          <a
            href={SITE}
            target="_blank"
            rel="noopener noreferrer"
            className="text-sm text-muted-foreground transition-colors hover:text-foreground"
          >
            euromince.sk ↗
          </a>
        </header>

        <div className="mt-10">
          <div className="relative">
            <Search
              aria-hidden="true"
              className="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
            />
            <Input
              type="search"
              autoFocus
              placeholder="Describe a coin, for example 2 euro Malta 2014"
              aria-label="Describe a coin"
              value={query}
              onChange={(event) => setQuery(event.target.value)}
              className="h-10 rounded-lg pr-4 pl-10 text-base shadow-none md:text-base"
            />
          </div>

          <div role="group" aria-label="Search mode" className="mt-3 flex gap-1">
            {MODES.map((option) => (
              <Button
                key={option.value}
                type="button"
                size="sm"
                variant={mode === option.value ? "secondary" : "ghost"}
                aria-pressed={mode === option.value}
                onClick={() => setMode(option.value)}
                className="text-muted-foreground aria-pressed:text-foreground"
              >
                {option.label}
              </Button>
            ))}
          </div>
        </div>

        <div className="mt-6 space-y-3 text-sm">
          {mode === "keyword" && catalog.isPending && (
            <p className="text-muted-foreground">Loading the catalog…</p>
          )}
          {mode === "keyword" && catalog.isError && (
            <p className="text-destructive">Could not load the catalog: {catalog.error.message}</p>
          )}
          {aiMode && ai.isError && (
            <div className="space-y-2">
              <p className="text-destructive">The AI server did not answer ({ai.error.message}).</p>
              <p className="text-muted-foreground">Start it from the search-demo folder:</p>
              <code className="block rounded-md bg-muted px-3 py-2 font-mono text-xs">
                python serve_search.py
              </code>
            </div>
          )}
          {searching && <p className="text-muted-foreground">Searching…</p>}
          {noMatch && <p className="text-muted-foreground">No coin matches.</p>}
        </div>

        {rows.length > 0 && (
          <ol className="mt-6">
            {rows.map((coin, i) => (
              <li key={coin.id}>
                {i > 0 && <Separator />}
                <a
                  href={coin.url}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="group block py-4"
                >
                  <span className="block text-sm font-medium group-hover:underline">
                    {coin.name} <span className="text-muted-foreground">↗</span>
                  </span>
                  <span className="mt-1 block text-sm leading-relaxed text-muted-foreground">
                    {preview(coin.description)}
                  </span>
                </a>
              </li>
            ))}
          </ol>
        )}
      </main>
    </div>
  );
}
