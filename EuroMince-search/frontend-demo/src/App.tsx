import {
  Fragment,
  useDeferredValue,
  useEffect,
  useMemo,
  useRef,
  useState,
  type CSSProperties,
  type ReactNode,
} from "react";
import { flushSync } from "react-dom";
import { useQuery } from "@tanstack/react-query";
import {
  ArrowUpRight,
  Clock,
  CornerDownLeft,
  FlaskConical,
  Moon,
  Search,
  Sparkles,
  Sun,
  Type,
  X,
} from "lucide-react";
import { buildIndex, search, tokenize, type Coin } from "@/search";

const SITE = "https://www.euromince.sk";
// AI requests wait until typing pauses. The server answers the first stage (BM25) in a few
// milliseconds and drops a superseded query after its current model step, so the pause is short.
const AI_DEBOUNCE_MS = 150;

type Mode = "keyword" | "rerank" | "experimental";

// "AI" is the server's rerank mode: BM25 (plus the generator, if the server runs it) fills a pool
// that the embedding model orders. "Experimental" is the next pipeline under test: embedding and
// BM25 pick 10 coins, and the generator reorders them, showing its probability on each row.
const MODES: { value: Mode; label: string; icon: typeof Sparkles }[] = [
  { value: "rerank", label: "AI", icon: Sparkles },
  { value: "keyword", label: "Keyword", icon: Type },
  { value: "experimental", label: "Experimental", icon: FlaskConical },
];

const EXAMPLES = ["2 euro Malta 2014", "zlatá minca", "Slovensko 2009", "pamätná minca"];

const RECENT_KEY = "euromince-recent";
const RECENT_LIMIT = 4;

function readRecent(): string[] {
  try {
    const parsed: unknown = JSON.parse(localStorage.getItem(RECENT_KEY) ?? "[]");
    return Array.isArray(parsed)
      ? parsed.filter((q) => typeof q === "string").slice(0, RECENT_LIMIT)
      : [];
  } catch {
    return [];
  }
}

function writeRecent(list: string[]) {
  try {
    localStorage.setItem(RECENT_KEY, JSON.stringify(list));
  } catch {
    // Private windows and blocked storage throw; recent searches are only a convenience.
  }
}

// Marks the start of each word in `text` that a query word matches, the same way the keyword
// search does: diacritics ignored, a query word of 3+ letters also matches as a prefix.
// Each original character is normalized on its own so the marked span maps back to the
// original text even when NFD turns one letter (č) into two code points.
function highlight(text: string, query: string): ReactNode {
  const words = tokenize(query);
  if (words.length === 0) return text;
  const parts = text.split(/(\s+|[^\p{L}\p{N}]+)/u);
  return parts.map((part, i) => {
    const plain = tokenize(part)[0];
    if (!plain) return <Fragment key={i}>{part}</Fragment>;
    let best = 0;
    for (const w of words) {
      if (plain === w) best = Math.max(best, w.length);
      else if (w.length >= 3 && plain.startsWith(w)) best = Math.max(best, w.length);
    }
    if (best === 0) return <Fragment key={i}>{part}</Fragment>;
    let seen = 0;
    let cut = 0;
    for (const ch of part) {
      if (seen >= best) break;
      seen += tokenize(ch).join("").length;
      cut += ch.length;
    }
    return (
      <Fragment key={i}>
        <mark className="rounded-sm bg-transparent text-sky-600 dark:text-sky-400">
          {part.slice(0, cut)}
        </mark>
        {part.slice(cut)}
      </Fragment>
    );
  });
}

const RESULT_LIMIT = 5;

// Depth offsets (px) of the stacked magnifier copies, front first. 3px deep in all.
const GLYPH_LAYERS = [1.5, 1, 0.5, 0, -0.5, -1, -1.5];

// ⌘ on Apple platforms, Ctrl elsewhere; the shortcut handler accepts both.
const IS_APPLE = /mac|iphone|ipad/i.test(
  (navigator as Navigator & { userAgentData?: { platform: string } }).userAgentData?.platform ??
    navigator.platform,
);
const SHORTCUT_LABEL = IS_APPLE ? "⌘K" : "Ctrl K";

async function loadCoins(): Promise<Coin[]> {
  const response = await fetch("/coins.json");
  if (!response.ok) throw new Error(`coins.json returned HTTP ${response.status}`);
  return response.json();
}

// AI mode streams keyword, ai, final; Experimental streams keyword, candidates, final.
type Stage = "keyword" | "ai" | "candidates" | "final";

// How many of the three streamed stages are done, for the progress bar.
const STAGE_STEP: Record<Stage, number> = { keyword: 1, ai: 2, candidates: 2, final: 3 };

// Under the progress bar: what the list on screen is, and what the server is doing next.
const STAGE_STATUS: Record<Exclude<Stage, "final">, string> = {
  keyword: "Keyword matches. Asking the model…",
  ai: "Model picks. Reranking…",
  candidates: "Top 10 candidates. Reranking…",
};

// Reads the server's stream: one JSON line per stage, each a better list than the one before.
async function streamAi(
  query: string,
  mode: Exclude<Mode, "keyword">,
  signal: AbortSignal,
  onStage: (stage: Stage, results: Coin[]) => void,
): Promise<void> {
  const response = await fetch(`/api/search?q=${encodeURIComponent(query)}&mode=${mode}&stream=1`, {
    signal,
  });
  if (!response.ok || !response.body) throw new Error(`search returned HTTP ${response.status}`);
  const reader = response.body.pipeThrough(new TextDecoderStream()).getReader();
  let buffered = "";
  for (;;) {
    const { value, done } = await reader.read();
    if (done) break;
    buffered += value;
    let newline;
    while ((newline = buffered.indexOf("\n")) >= 0) {
      const line = buffered.slice(0, newline);
      buffered = buffered.slice(newline + 1);
      if (!line) continue;
      const event: {
        stage: Stage | "error";
        results?: Coin[];
        error?: string;
      } = JSON.parse(line);
      if (event.stage === "error") throw new Error(event.error);
      onStage(event.stage, event.results ?? []);
    }
  }
}

type AiState = {
  query: string;
  rows: Coin[];
  stage: Stage | null;
  done: boolean;
  error: string | null;
};

const EMPTY_AI: AiState = {
  query: "",
  rows: [],
  stage: null,
  done: true,
  error: null,
};

// Runs a state update inside a view transition, so result rows glide to their new places when
// a later stage reorders them. flushSync makes React commit the DOM inside the callback, which
// is when the browser takes the "after" snapshot. Without support it is a plain update.
function withViewTransition(update: () => void) {
  if (!document.startViewTransition || matchMedia("(prefers-reduced-motion: reduce)").matches) {
    update();
    return;
  }
  document.startViewTransition(() => flushSync(update));
}

// Streams AI results for the settled query. A new query aborts the old request; the old rows
// stay on screen until the new query's first stage arrives.
function useAiSearch(query: string, mode: Mode): AiState {
  const [state, setState] = useState<AiState>(EMPTY_AI);
  useEffect(() => {
    if (mode === "keyword" || query.length === 0) {
      setState(EMPTY_AI);
      return;
    }
    const controller = new AbortController();
    setState((prev) => ({ ...prev, query, done: false, error: null }));
    streamAi(query, mode, controller.signal, (stage, rows) => {
      const next = { query, rows, stage, done: stage === "final", error: null };
      // Only a refinement of the same query animates; a new query swaps the list at once.
      if (stage === "keyword") setState(next);
      else withViewTransition(() => setState(next));
    })
      .then(() => setState((prev) => ({ ...prev, done: true })))
      .catch((error: unknown) => {
        if (controller.signal.aborted) return;
        const message = error instanceof Error ? error.message : String(error);
        setState((prev) => ({ ...prev, done: true, error: message }));
      });
    return () => controller.abort();
  }, [query, mode]);
  return state;
}

// Tells whether the description is longer than its two-line clamp. The clamp itself is CSS
// (.coin-desc in index.css); this only decides whether the toggle is needed. It measures while
// collapsed and keeps the last answer while expanded, when nothing overflows.
function useOverflows(expanded: boolean) {
  const ref = useRef<HTMLParagraphElement>(null);
  const [overflows, setOverflows] = useState(false);
  useEffect(() => {
    const el = ref.current;
    if (!el || expanded) return;
    const measure = () => setOverflows(el.scrollHeight > el.clientHeight + 1);
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(el);
    return () => observer.disconnect();
  }, [expanded]);
  return { ref, overflows };
}

// 0.62 -> "62%", and anything under half a percent -> "<1%", so a near-zero never reads as 0.
function formatScore(score: number): string {
  return score < 0.005 ? "<1%" : `${Math.round(score * 100)}%`;
}

// One result: photo, name linking to the shop, and the description cut to two lines.
// The toggle only appears when the text is longer than two lines.
function CoinRow({
  coin,
  query,
  active,
  onHover,
  onOpen,
}: {
  coin: Coin;
  query: string;
  active: boolean;
  onHover: () => void;
  onOpen: () => void;
}) {
  const [expanded, setExpanded] = useState(false);
  const { ref: descRef, overflows } = useOverflows(expanded);

  const descriptionId = `coin-${coin.id}-description`;
  return (
    <div
      onMouseMove={onHover}
      data-active={active || undefined}
      // A unique name per coin lets a view transition track each row when the list reorders.
      style={{ viewTransitionName: `coin-${coin.id}` }}
      className="coin-row group relative flex items-center gap-3 rounded-lg px-2.5 py-2 data-active:bg-muted/70"
    >
      <img
        src={`/images/${coin.id}-1.jpg`}
        alt=""
        width={44}
        height={44}
        loading="lazy"
        decoding="async"
        className="size-11 shrink-0 rounded-md bg-muted object-contain ring-1 ring-border/60"
      />
      <div className="min-w-0 flex-1">
        <a
          href={coin.url}
          target="_blank"
          rel="noopener noreferrer"
          onClick={onOpen}
          className="text-sm font-medium tracking-tight text-balance after:absolute after:inset-0 after:rounded-lg focus-visible:outline-none"
        >
          {highlight(coin.name, query)}
        </a>
        <p
          ref={descRef}
          id={descriptionId}
          data-clamped={overflows || undefined}
          data-expanded={expanded || undefined}
          className="coin-desc mt-0.5 text-[0.8125rem] leading-relaxed text-pretty text-muted-foreground"
        >
          {coin.description}
        </p>
        {overflows && (
          <button
            type="button"
            aria-expanded={expanded}
            aria-controls={descriptionId}
            onClick={() => setExpanded((open) => !open)}
            className="relative z-10 mt-0.5 cursor-pointer text-[0.8125rem] font-medium text-foreground/80 hover:text-foreground"
          >
            {expanded ? "Show less" : "Show more"}
          </button>
        )}
      </div>
      {coin.score !== undefined && (
        // Experimental mode: the reranker's probability for this coin among the 10 candidates.
        <span
          title="Reranker probability among the 10 candidates"
          className="shrink-0 text-xs text-muted-foreground tabular-nums"
        >
          {formatScore(coin.score)}
        </span>
      )}
      <ArrowUpRight
        aria-hidden="true"
        className="size-4 shrink-0 text-muted-foreground opacity-0 transition-opacity group-data-active:opacity-100"
      />
    </div>
  );
}

type Scheme = "light" | "dark";
const SCHEME_KEY = "color-scheme";
const systemQuery = matchMedia("(prefers-color-scheme: dark)");

function readStoredScheme(): Scheme | null {
  try {
    const value = localStorage.getItem(SCHEME_KEY);
    return value === "light" || value === "dark" ? value : null;
  } catch {
    return null;
  }
}

// Two-state theme button. With nothing stored the page follows the system. Pressing it picks
// the opposite of what is on screen: if that differs from the system it is stored, and if it
// matches the system the stored value is removed, so the page follows the system again.
function ThemeToggle() {
  const [stored, setStored] = useState<Scheme | null>(readStoredScheme);
  const [system, setSystem] = useState<Scheme>(systemQuery.matches ? "dark" : "light");

  useEffect(() => {
    const onSystem = () => setSystem(systemQuery.matches ? "dark" : "light");
    // Another tab changed the override.
    const onStorage = (event: StorageEvent) => {
      if (event.key === SCHEME_KEY || event.key === null) setStored(readStoredScheme());
    };
    systemQuery.addEventListener("change", onSystem);
    window.addEventListener("storage", onStorage);
    return () => {
      systemQuery.removeEventListener("change", onSystem);
      window.removeEventListener("storage", onStorage);
    };
  }, []);

  // CSS reads this <meta> (see :root in index.css), so the whole page follows it.
  useEffect(() => {
    document
      .querySelector('meta[name="color-scheme"]')
      ?.setAttribute("content", stored ?? "light dark");
  }, [stored]);

  const shown = stored ?? system;
  const target: Scheme = shown === "dark" ? "light" : "dark";
  const toggle = () => {
    const next = target === system ? null : target;
    try {
      if (next) localStorage.setItem(SCHEME_KEY, next);
      else localStorage.removeItem(SCHEME_KEY);
    } catch {
      // Storage blocked: the theme still changes for this visit.
    }
    setStored(next);
  };

  const Icon = shown === "dark" ? Sun : Moon;
  return (
    <button
      type="button"
      onClick={toggle}
      aria-label={`Switch to ${target} theme`}
      title={`Switch to ${target} theme`}
      className="grid size-7 cursor-pointer place-items-center rounded-md text-muted-foreground transition-colors hover:bg-raised hover:text-foreground"
    >
      <Icon aria-hidden="true" className="size-4" />
    </button>
  );
}

function Kbd({ children }: { children: ReactNode }) {
  return (
    <kbd className="inline-flex h-5 min-w-5 items-center justify-center rounded border border-border/60 bg-raised px-1 font-sans text-[0.6875rem] text-muted-foreground">
      {children}
    </kbd>
  );
}

function SectionLabel({ children, count }: { children: ReactNode; count?: number }) {
  return (
    <div className="flex items-center gap-1.5 px-2.5 pb-1 text-xs text-muted-foreground">
      {children}
      {count !== undefined && <span className="font-medium text-foreground">{count}</span>}
    </div>
  );
}

function Chip({
  children,
  onClick,
  onRemove,
}: {
  children: ReactNode;
  onClick: () => void;
  onRemove?: () => void;
}) {
  return (
    <span className="inline-flex items-center rounded-full border border-border/60 bg-raised text-[0.8125rem] shadow-xs transition-colors hover:bg-raised-hover">
      <button
        type="button"
        onClick={onClick}
        className={`cursor-pointer py-1 pl-3 ${onRemove ? "pr-1.5" : "pr-3"}`}
      >
        {children}
      </button>
      {onRemove && (
        <button
          type="button"
          aria-label="Remove"
          onClick={onRemove}
          className="mr-1.5 cursor-pointer rounded-full p-0.5 text-muted-foreground hover:bg-muted hover:text-foreground"
        >
          <X className="size-3.5" />
        </button>
      )}
    </span>
  );
}

export function App() {
  const [query, setQuery] = useState("");
  const [mode, setMode] = useState<Mode>("rerank");
  const [active, setActive] = useState(0);
  const [recent, setRecent] = useState<string[]>(readRecent);
  const inputRef = useRef<HTMLInputElement>(null);
  const cardRef = useRef<HTMLDivElement>(null);
  // The card shows only the input row until the user clicks it or presses ⌘K.
  const [open, setOpen] = useState(false);
  // True while the magnifier turns into the caret; only when opening on an empty field,
  // because with text the real caret sits at the end of the text, not where the icon was.
  const [intro, setIntro] = useState(false);
  // The list stays responsive while typing: React renders the old results until the search catches up.
  const deferredQuery = useDeferredValue(query);
  const trimmed = deferredQuery.trim();
  const hasQuery = trimmed.length > 0;

  const [settled, setSettled] = useState("");
  useEffect(() => {
    const timer = setTimeout(() => setSettled(query.trim()), AI_DEBOUNCE_MS);
    return () => clearTimeout(timer);
  }, [query]);

  // ⌘K, Ctrl+K and "/" focus the search field from anywhere on the page.
  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      const typing =
        event.target instanceof HTMLInputElement || event.target instanceof HTMLTextAreaElement;
      if (
        (event.key === "k" && (event.metaKey || event.ctrlKey)) ||
        (event.key === "/" && !typing)
      ) {
        event.preventDefault();
        inputRef.current?.focus();
        inputRef.current?.select();
      }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, []);

  // A press anywhere outside the card folds it back to the input row. The query is kept,
  // so focusing the field again brings the same results back.
  useEffect(() => {
    if (!open) return;
    const onDown = (event: PointerEvent) => {
      if (cardRef.current && !cardRef.current.contains(event.target as Node)) setOpen(false);
    };
    document.addEventListener("pointerdown", onDown);
    return () => document.removeEventListener("pointerdown", onDown);
  }, [open]);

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

  const ai = useAiSearch(settled, mode);

  const aiMode = mode !== "keyword";
  const rows = !aiMode ? keywordRows : hasQuery ? ai.rows : [];
  const searching = aiMode && hasQuery && ai.stage === null && !ai.done;
  const refining = aiMode && hasQuery && ai.stage !== null && !ai.done;
  const noMatch =
    hasQuery &&
    !ai.error &&
    rows.length === 0 &&
    (aiMode ? ai.done && ai.stage !== null : index !== null);
  // Highlight against the query the rows were found for, so marks don't jump ahead of the list.
  const markQuery = aiMode ? ai.query : trimmed;

  const rowIds = rows.map((coin) => coin.id).join(",");
  useEffect(() => setActive(0), [rowIds]);

  const remember = (q: string) => {
    const value = q.trim();
    if (!value) return;
    setRecent((prev) => {
      const next = [value, ...prev.filter((item) => item !== value)].slice(0, RECENT_LIMIT);
      writeRecent(next);
      return next;
    });
  };
  const forget = (q: string) =>
    setRecent((prev) => {
      const next = prev.filter((item) => item !== q);
      writeRecent(next);
      return next;
    });
  const runQuery = (q: string) => {
    setQuery(q);
    inputRef.current?.focus();
  };

  const onInputKey = (event: React.KeyboardEvent<HTMLInputElement>) => {
    if (event.key === "Escape") {
      event.preventDefault();
      // First Esc clears the text, the next one folds the card and leaves the field.
      if (query) setQuery("");
      else {
        setOpen(false);
        inputRef.current?.blur();
      }
    } else if (event.key === "ArrowDown" && rows.length > 0) {
      event.preventDefault();
      setActive((i) => (i + 1) % rows.length);
    } else if (event.key === "ArrowUp" && rows.length > 0) {
      event.preventDefault();
      setActive((i) => (i - 1 + rows.length) % rows.length);
    } else if (event.key === "Enter" && rows[active]) {
      event.preventDefault();
      remember(query);
      window.open(rows[active].url, "_blank", "noopener,noreferrer");
    }
  };

  const status = searching
    ? "Searching…"
    : refining && ai.stage && ai.stage !== "final"
      ? STAGE_STATUS[ai.stage]
      : null;

  return (
    <div className="min-h-svh bg-muted/50 text-foreground dark:bg-background">
      <main className="mx-auto w-full max-w-xl px-4 py-10 sm:py-16">
        <header className="mb-4 flex items-center justify-between gap-4 px-1">
          <h1 className="text-sm font-medium tracking-tight">EuroMince search</h1>
          <div className="flex items-center gap-3">
            <ThemeToggle />
            <a
              href={SITE}
              target="_blank"
              rel="noopener noreferrer"
              className="text-sm text-muted-foreground transition-colors hover:text-foreground"
            >
              euromince.sk ↗
            </a>
          </div>
        </header>

        <div
          ref={cardRef}
          data-open={open || undefined}
          data-intro={intro || undefined}
          className="search-card overflow-hidden rounded-xl bg-card shadow-[0_1px_2px_rgb(0_0_0/0.04),0_4px_16px_-8px_rgb(0_0_0/0.10)] transition-[box-shadow] duration-300 data-open:shadow-[0_1px_2px_rgb(0_0_0/0.04),0_24px_60px_-16px_rgb(0_0_0/0.18)]"
        >
          <div
            className="relative flex cursor-text items-center px-4 py-2"
            onClick={() => inputRef.current?.focus()}
          >
            {/* A 3D magnifier: stacked copies of the icon give it depth, and a side face fills
                its edge. It turns 90 degrees until only that edge shows as a line, slides left to
                where the text starts, and hands over to the real caret. */}
            <span aria-hidden="true" className="search-glyph">
              <span className="search-glyph-3d">
                {GLYPH_LAYERS.map((z) => (
                  <Search
                    key={z}
                    className="search-glyph-layer size-4"
                    style={{ "--z": z } as CSSProperties}
                    data-front={z === GLYPH_LAYERS[0] || undefined}
                  />
                ))}
                <span className="search-glyph-side" />
              </span>
              <span className="search-glyph-caret" onAnimationEnd={() => setIntro(false)} />
            </span>
            <input
              ref={inputRef}
              type="search"
              enterKeyHint="search"
              autoComplete="off"
              spellCheck={false}
              placeholder="Describe a coin, for example 2 euro Malta 2014"
              aria-label="Describe a coin"
              value={query}
              onChange={(event) => setQuery(event.target.value)}
              onKeyDown={onInputKey}
              onFocus={() => {
                if (!open && !query) setIntro(true);
                setOpen(true);
              }}
              className="h-8 min-w-0 flex-1 bg-transparent text-[0.9375rem] outline-none placeholder:text-muted-foreground/70"
            />
            {query && (
              <button
                type="button"
                aria-label="Clear search"
                onClick={(event) => {
                  event.stopPropagation();
                  runQuery("");
                }}
                className="ml-2 shrink-0 cursor-pointer rounded-md p-1 text-muted-foreground transition-colors hover:text-foreground"
              >
                <X className="size-4" />
              </button>
            )}
            {!open && (
              <span className="ml-2.5 hidden sm:inline-flex">
                <Kbd>{SHORTCUT_LABEL}</Kbd>
              </span>
            )}
          </div>

          {/* Always in the DOM so screen readers hear changes; a live region added later is silent. */}
          <p role="status" className="sr-only">
            {!hasQuery
              ? ""
              : noMatch
                ? "No coin matches."
                : rows.length > 0
                  ? `${rows.length} coins. ${status ?? ""}`
                  : (status ?? "")}
          </p>

          {/* Folding body: CSS animates its block-size from 0 to auto (.search-body in index.css). */}
          <div inert={!open} className="search-body">
            <div className="search-body-inner">
              <div className="relative flex items-center justify-between pt-0.5 pr-4 pb-2 pl-3">
                {(searching || refining) && (
                  // Native <progress>: the three AI stages give a real value; before the
                  // first one arrives it has no value, which renders as indeterminate.
                  <progress
                    className="search-progress"
                    aria-label="Search progress"
                    max={3}
                    value={ai.stage === null ? undefined : STAGE_STEP[ai.stage]}
                  />
                )}
                <div
                  role="group"
                  aria-label="Search mode"
                  className="flex gap-0.5 rounded-lg bg-sunken p-0.5"
                >
                  {MODES.map((option) => {
                    const Icon = option.icon;
                    const on = mode === option.value;
                    return (
                      <button
                        key={option.value}
                        type="button"
                        aria-pressed={on}
                        title={`${option.label} search`}
                        onClick={() => setMode(option.value)}
                        className="flex h-6 cursor-pointer items-center gap-1 rounded-md px-2 text-xs text-muted-foreground transition-colors hover:text-foreground aria-pressed:bg-raised aria-pressed:text-foreground aria-pressed:shadow-xs"
                      >
                        <Icon aria-hidden="true" className="size-3" />
                        <span className="max-sm:sr-only">{option.label}</span>
                      </button>
                    );
                  })}
                </div>
                <span className="hidden sm:inline-flex">
                  <Kbd>esc</Kbd>
                </span>
              </div>

              <div className="border-t border-border/70 px-1.5 py-2">
                {!hasQuery && (
                  <div className="space-y-3 py-0.5">
                    {recent.length > 0 && (
                      <section>
                        <SectionLabel count={recent.length}>Recent</SectionLabel>
                        <ul>
                          {recent.map((q) => (
                            <li
                              key={q}
                              className="group flex items-center rounded-xl hover:bg-muted/70"
                            >
                              <button
                                type="button"
                                onClick={() => runQuery(q)}
                                className="flex flex-1 cursor-pointer items-center gap-2.5 px-2.5 py-1.5 text-left text-sm"
                              >
                                <Clock
                                  aria-hidden="true"
                                  className="size-3.5 text-muted-foreground"
                                />
                                {q}
                              </button>
                              <button
                                type="button"
                                aria-label={`Remove ${q} from recent searches`}
                                onClick={() => forget(q)}
                                className="mr-2 cursor-pointer rounded-md p-1 text-muted-foreground opacity-0 transition-opacity group-hover:opacity-100 hover:text-foreground focus-visible:opacity-100"
                              >
                                <X className="size-4" />
                              </button>
                            </li>
                          ))}
                        </ul>
                      </section>
                    )}
                    <section>
                      <SectionLabel>Try searching for</SectionLabel>
                      <div className="flex flex-wrap gap-2 px-2.5 pt-1">
                        {EXAMPLES.map((q) => (
                          <Chip key={q} onClick={() => runQuery(q)}>
                            {q}
                          </Chip>
                        ))}
                      </div>
                    </section>
                  </div>
                )}

                {hasQuery && (
                  <div className="space-y-3 px-3 text-sm empty:hidden">
                    {mode === "keyword" && catalog.isPending && (
                      <p className="text-muted-foreground">Loading the catalog…</p>
                    )}
                    {mode === "keyword" && catalog.isError && (
                      <p className="text-destructive">
                        Could not load the catalog: {catalog.error.message}
                      </p>
                    )}
                    {aiMode && ai.error && (
                      <div className="space-y-2 py-1">
                        <p className="text-destructive">
                          The AI server did not answer ({ai.error}).
                        </p>
                        <p className="text-muted-foreground">
                          Start it from the search-demo folder:
                        </p>
                        <code className="block rounded-md bg-muted px-3 py-2 font-mono text-xs">
                          python serve_search.py
                        </code>
                      </div>
                    )}
                    {noMatch && (
                      <p className="py-6 text-center text-muted-foreground">No coin matches.</p>
                    )}
                    {searching && rows.length === 0 && (
                      <p className="py-6 text-center text-muted-foreground">Searching…</p>
                    )}
                  </div>
                )}

                {hasQuery && rows.length > 0 && (
                  <section>
                    <div className="flex items-center justify-between pr-3">
                      <SectionLabel count={rows.length}>Coins</SectionLabel>
                      {status && (
                        <span className="pb-1 text-xs text-muted-foreground">{status}</span>
                      )}
                    </div>
                    <ol>
                      {rows.map((coin, i) => (
                        <li key={coin.id}>
                          <CoinRow
                            coin={coin}
                            query={markQuery}
                            active={i === active}
                            onHover={() => setActive(i)}
                            onOpen={() => remember(query)}
                          />
                        </li>
                      ))}
                    </ol>
                  </section>
                )}
              </div>

              {hasQuery && rows.length > 0 && (
                <footer className="hidden items-center gap-3 border-t border-border/70 bg-muted/30 px-4 py-2 text-[0.6875rem] text-muted-foreground sm:flex">
                  <span className="flex items-center gap-1.5">
                    <Kbd>↑</Kbd>
                    <Kbd>↓</Kbd>
                    to move
                  </span>
                  <span className="flex items-center gap-1.5">
                    <Kbd>
                      <CornerDownLeft className="size-3" />
                    </Kbd>
                    to open
                  </span>
                  <span className="flex items-center gap-1.5">
                    <Kbd>esc</Kbd>
                    to clear
                  </span>
                </footer>
              )}
            </div>
          </div>
        </div>
      </main>
    </div>
  );
}
