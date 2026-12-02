"""The rerank search pipeline, shared by serve_search.py and eval_search.py.

Stages for one query:
  keyword    BM25 over the catalog (retrieve.py). CPU only, safe to call from any thread.
  translate  a Slovak query is translated into English (translate.py). The generator and the
             reranker were trained on English, and the descriptions are English. BM25 for the
             pool then runs on the original and the translation together.
  generator  the fine-tuned name generator (ask_mlx.py), k names. Skipped when generator_k is 0.
  ai         the generator's names fused with BM25 by reciprocal rank fusion, for the page to show.
  dense      optional. The dense_n coins nearest the query in the whole-catalog index (embed.py)
             join the pool. Skipped when dense_n is 0.
  reranker   scores the pool: the top pool_gen generated coins, the top pool_bm25 keyword coins and
             the dense coins. rerank "yesno" asks the LLM (rerank.py) for the probability of Yes.
             rerank "embed" takes the cosine between the query and each coin's vector (embed.py).
             The final order is by that score.

Searcher.experimental() is a second order of stages, the one the page calls Experimental:
  keyword     BM25, as above.
  candidates  the nearest coins by embedding (the whole catalog) fused with BM25 by reciprocal
              rank fusion, cut to `candidates` coins (10). Nothing is generated here, so a coin
              can only be missing if neither list ranks it high.
  final       a reranker (rerankers.py) scores exactly those coins, and coins that contradict a
              fact the query states (facts.py) move below the rest. The page shows the top 5.

All MLX work must run on the thread that built the Searcher.
"""

import argparse
import dataclasses
import itertools
import os
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from make_pairs import answers  # noqa: E402
from retrieve import Retriever  # noqa: E402

RRF_K = 60
TOP = 5


def fuse(lists, k=RRF_K):
    """Reciprocal rank fusion. Each list adds 1 / (k + rank) to every coin it contains."""
    score = {}
    for ranked in lists:
        for rank, pid in enumerate(ranked, 1):
            score[pid] = score.get(pid, 0) + 1 / (k + rank)
    return [pid for pid, _ in sorted(score.items(), key=lambda item: -item[1])]


def interleave(generated, keyword, n_generated, n_keyword):
    """AI 1, keyword 1, AI 2, keyword 2, ... without repeats, up to n from each source."""
    return list(dict.fromkeys(
        pid
        for pair in itertools.zip_longest(generated[:n_generated], keyword[:n_keyword])
        for pid in pair
        if pid is not None
    ))


@dataclasses.dataclass
class Config:
    bm25_n: int = 50
    bm25_features: str = "denomination,fuzzy,dictionary,country,idfcap"  # see retrieve.FEATURES; "" for plain BM25
    generator_k: int = 20
    pool_gen: int = 10
    pool_bm25: int = 10
    card: str = "name_desc"
    # 1 translates Slovak queries to English. BM25 reads both. On the realistic set it raised top-5
    # from 0.895 to 0.916, and from 0.345 to 0.586 on the visual queries the dictionary has no words for.
    translate: int = 1
    translator: str = "opus"  # opus: Helsinki-NLP opus-mt on the CPU (translate_opus.py). qwen: Qwen 0.5B on MLX (translate.py)
    rerank_query: str = "original"  # what the reranker reads for a Slovak query: english, original or both
    gen_base: str = "Qwen/Qwen2.5-0.5B"
    gen_adapter: str = os.path.expanduser("~/.cache/euromince-search/mlx-adapter")
    rerank_base: str = "Qwen/Qwen2.5-0.5B-Instruct"
    rerank_adapter: str = os.path.expanduser("~/.cache/euromince-search/rerank-adapter")
    rerank: str = "embed"  # embed: cosine between the query and each coin vector. yesno: the LLM reads each candidate
    embed_model: str = "intfloat/multilingual-e5-base"  # the sentence encoder behind embed.py's index
    dense_n: int = 0  # coins from a whole-catalog vector search that join the pool; 0 turns it off
    # embed only: the final order fuses ranks, weight / (RRF_K + BM25 rank) + 1 / (RRF_K + cosine rank).
    # The encoder confuses near twins (2 and 25 Euro, UNC and Proof) that BM25's exact tokens separate.
    # 0 orders by cosine alone. 1.0 was best on the realistic set; see the README numbers.
    embed_fusion: float = 1.0
    # embed only: the final list keeps a coin only if its cosine is within this much of the first
    # result's. It drops coins that match a common part of the query and nothing else. 0.04 lost no
    # right answer from the top 5 on either eval set. 0 shows every result.
    cutoff_cosine: float = 0.04
    embed_gloss: int = 1  # 1 gives the encoder retrieve.encoder_text: no words that only mean "coin", plus the English gloss
    # Experimental mode only. How many fused embedding + BM25 coins the reranker scores.
    candidates: int = 10
    # Experimental mode only. 0 orders by the reranker alone. Above 0 the final order fuses ranks,
    # 1 / (RRF_K + reranker rank) + weight / (RRF_K + candidate rank), so retrieval breaks close calls.
    exp_fusion: float = 0.0
    # Experimental mode only. A second index of the Slovak descriptions (embed.py build --card
    # name_desc_sk). Each coin's similarity is the higher of its two cosines, so a Slovak query can
    # match the Slovak text without a language switch. On the realistic set it put the right coin
    # in the 10 candidates for 0.917 of Slovak queries instead of 0.896, English unchanged.
    sk_index: int = 1
    # Experimental mode only. The reranker (rerankers.make_reranker): "generator", or
    # "ce:<model>" for a cross-encoder, with exp_card choosing the description it reads (en, sk, both).
    exp_reranker: str = "ce:BAAI/bge-reranker-v2-m3"
    exp_card: str = "sk"
    # Experimental mode only. 1 moves candidates that contradict a fact the query states
    # (denomination, year, quality, mint mark, set, card, colour; facts.py) below the ones that do not.
    exp_facts: int = 1

    @classmethod
    def from_args(cls, args):
        names = {f.name for f in dataclasses.fields(cls)}
        return cls(**{k: v for k, v in vars(args).items() if k in names and v is not None})


def add_config_args(parser):
    defaults = Config()
    for field in dataclasses.fields(Config):
        flag = "--" + field.name.replace("_", "-")
        default = getattr(defaults, field.name)
        parser.add_argument(flag, dest=field.name, type=type(default), default=None,
                            help=f"default {default}")


def final_order(candidates, scores, fusion=0.0, conflicts=None):
    """The experimental final order of the candidates (best first).

    By reranker score; with fusion > 0, by 1/(RRF_K + score rank) + fusion/(RRF_K + candidate rank).
    With conflicts (product ID -> a sort key such as (conflicts, extras) from facts.py), coins with
    a smaller key come first and the order above breaks ties.
    """
    order = sorted(candidates, key=lambda p: -scores[p])
    if fusion:
        rank = {p: r for r, p in enumerate(order, 1)}
        fused = {p: 1 / (RRF_K + rank[p]) + fusion / (RRF_K + r) for r, p in enumerate(candidates, 1)}
        order = sorted(candidates, key=lambda p: -fused[p])
    if conflicts:
        order = sorted(order, key=lambda p: conflicts[p])
    return order


def make_retriever(coins, config):
    return Retriever(coins, [f for f in config.bm25_features.split(",") if f])


class Searcher:
    def __init__(self, coins, config, retriever=None, load_generator=False):
        """retriever lets the caller share one BM25 index with other threads. load_generator
        loads the generator even when generator_k is 0, for the server's ai and hybrid modes."""
        self.config = config
        self.coins = coins
        self.names = answers(coins)
        self.by_pid = {c["product_id"]: c for c in coins}
        self.pid_of = {name: pid for pid, name in self.names.items()}
        self.retriever = retriever or make_retriever(coins, config)
        self.asker = None
        if config.generator_k or load_generator:
            from ask_mlx import Asker

            self.asker = Asker(config.gen_base, config.gen_adapter, list(self.names.values()))
        from rerank import CARDS

        self.card = CARDS[config.card]
        if config.rerank not in ("yesno", "embed"):
            raise ValueError(f"rerank must be yesno or embed, not {config.rerank!r}")
        self.reranker = self.embedder = self.index = None
        self.sk_index = None
        if config.rerank == "embed" or config.dense_n:
            from embed import Embedder, Index

            self.embedder = Embedder(config.embed_model)
            self.index = Index(config.embed_model, config.card)
            if config.sk_index:
                self.sk_index = Index(config.embed_model, "name_desc_sk")
                if not (self.sk_index.pids == self.index.pids).all():
                    raise ValueError("the Slovak index lists other coins than the main index; rebuild both")
        if config.rerank == "yesno":
            from rerank import Reranker

            adapter = config.rerank_adapter if config.rerank_adapter and os.path.isdir(config.rerank_adapter) else None
            if config.rerank_adapter and adapter is None:
                print(f"no reranker adapter at {config.rerank_adapter}; the reranker runs untrained", flush=True)
            self.reranker = Reranker(config.rerank_base, adapter)
        self.cards = {}
        self.translator = None
        if config.translate:
            if config.translator == "opus":
                from translate_opus import OpusTranslator

                self.translator = OpusTranslator()
            elif config.translator == "qwen":
                from translate import Translator

                self.translator = Translator()
            else:
                raise ValueError(f"translator must be opus or qwen, not {config.translator!r}")
        self.translations = {}  # query -> English, so a repeated query is translated once
        self.exp_reranker = None
        if config.exp_reranker != "generator" or self.asker is not None:
            from rerankers import make_reranker

            self.exp_reranker = make_reranker(config.exp_reranker, coins, card=config.exp_card,
                                              asker=self.asker, names=self.names)
        self.coin_facts = None
        if config.exp_facts:
            from facts import CoinFacts

            self.coin_facts = CoinFacts(coins)

    def warm_up(self):
        """Compile the GPU kernels with one throwaway query, so the first real search is not slow."""
        self.search("warm up")

    def keyword(self, query):
        return [c["product_id"] for c, _ in self.retriever.search(query, self.config.bm25_n)]

    def card_of(self, pid):
        text = self.cards.get(pid)
        if text is None:
            text = self.cards[pid] = self.card(self.by_pid[pid])
        return text

    def to_english(self, query):
        if query not in self.translations:
            self.translations[query] = self.translator.to_english(query)
        return self.translations[query]

    def search(self, query, keyword=None, lang="en", emit=lambda stage, pids: None,
               is_cancelled=lambda: False, detail=False):
        """Run every stage. emit(stage, pids) is called as each stage finishes.

        lang is "sk" or "en". Returns {"final", "pool", "timings"} and, with detail, the
        intermediate lists and scores.
        """
        cfg, timings = self.config, {}
        if keyword is None:
            started = time.perf_counter()
            keyword = self.keyword(query)
            timings["keyword"] = time.perf_counter() - started
        emit("keyword", keyword[:TOP])

        english, rerank_text = query, query
        if lang == "sk" and self.translator is not None:
            started = time.perf_counter()
            english = self.to_english(query)
            keyword = self.keyword(f"{query} {english}")
            timings["translate"] = time.perf_counter() - started
            rerank_text = {"english": english, "original": query, "both": f"{english} ({query})"}[cfg.rerank_query]

        generated = []
        if self.asker is not None and cfg.generator_k:
            started = time.perf_counter()
            names = [name for name, _ in self.asker.ask(english, k=cfg.generator_k, is_cancelled=is_cancelled)]
            generated = [self.pid_of[name] for name in names]
            timings["generator"] = time.perf_counter() - started
        emit("ai", fuse([generated, keyword])[:TOP] if generated else keyword[:TOP])

        dense, query_vector = [], None
        if self.index is not None:
            started = time.perf_counter()
            embed_text = rerank_text
            if cfg.embed_gloss:
                embed_text = self.retriever.encoder_text(rerank_text)
            query_vector = self.embedder.encode([embed_text], query=True)[0]
            if cfg.dense_n:
                dense = self.index.top(query_vector, cfg.dense_n)
            timings["embed"] = time.perf_counter() - started

        pool = list(dict.fromkeys(interleave(generated, keyword, cfg.pool_gen, cfg.pool_bm25) + dense))
        started = time.perf_counter()
        cosine = {}
        if cfg.rerank == "embed":
            scores = self.index.scores(query_vector, pool).tolist() if pool else []
            cosine = dict(zip(pool, scores))
            if cfg.embed_fusion and pool:
                cosine_rank = {pid: r for r, pid in enumerate(sorted(pool, key=dict(zip(pool, scores)).get, reverse=True), 1)}
                keyword_rank = {pid: r for r, pid in enumerate(keyword, 1)}
                scores = [1 / (RRF_K + cosine_rank[pid])
                          + (cfg.embed_fusion / (RRF_K + keyword_rank[pid]) if pid in keyword_rank else 0.0)
                          for pid in pool]
        else:
            scores = self.reranker.score(rerank_text, [self.card_of(pid) for pid in pool], batch=len(pool),
                                         is_cancelled=is_cancelled) if pool else []
        timings["reranker"] = time.perf_counter() - started
        final = [pid for _, pid in sorted(zip(scores, pool), key=lambda item: -item[0])]
        if cosine and cfg.cutoff_cosine and final:
            floor = cosine[final[0]] - cfg.cutoff_cosine
            final = [pid for pid in final if cosine[pid] >= floor]
        emit("final", final[:TOP])
        timings["total"] = sum(timings.values())

        out = {"final": final, "pool": pool, "timings": timings}
        if detail:
            out.update(keyword=keyword, generated=generated, dense=dense, scores=dict(zip(pool, scores)), cosine=cosine,
                       english=english)
        return out

    def candidates(self, query, keyword, lang, n, timings):
        """The experimental candidate stage: the nearest coins by embedding over the whole catalog,
        fused with BM25 by reciprocal rank fusion, first n. A Slovak query is translated, and BM25
        reads the original and the translation together. Fills timings; returns
        (candidates, english, dense, keyword)."""
        english = query
        if lang == "sk" and self.translator is not None:
            started = time.perf_counter()
            english = self.to_english(query)
            keyword = self.keyword(f"{query} {english}")
            timings["translate"] = time.perf_counter() - started
        started = time.perf_counter()
        embed_text = self.retriever.encoder_text(query) if self.config.embed_gloss else query
        vector = self.embedder.encode([embed_text], query=True)[0]
        sims = self.index.vectors @ vector
        if self.sk_index is not None:
            sims = np.maximum(sims, self.sk_index.vectors @ vector)
        dense = [int(self.index.pids[i]) for i in np.argsort(-sims)[: self.config.bm25_n]]
        candidates = fuse([dense, keyword])[:n]
        timings["embed"] = time.perf_counter() - started
        return candidates, english, dense, keyword

    def experimental(self, query, keyword=None, lang="en", emit=lambda stage, pids, scores=None: None,
                     is_cancelled=lambda: False, detail=False):
        """Embedding + BM25 pick `candidates` coins, then the reranker orders them.

        emit(stage, pids, scores) is called with stage "keyword", "candidates" and "final";
        scores maps product ID to the reranker's probability, on the final stage only.
        Returns {"final", "pool", "timings", "scores"} and, with detail, the lists behind them.
        """
        cfg, timings = self.config, {}
        if self.index is None or self.exp_reranker is None:
            raise RuntimeError("experimental search needs the embedding index and a reranker "
                               "(the generator reranker needs the generator loaded)")
        if keyword is None:
            started = time.perf_counter()
            keyword = self.keyword(query)
            timings["keyword"] = time.perf_counter() - started
        emit("keyword", keyword[:TOP])

        candidates, english, dense, keyword = self.candidates(query, keyword, lang, cfg.candidates, timings)
        emit("candidates", candidates[:TOP])

        if is_cancelled():
            from ask_mlx import Cancelled

            raise Cancelled("superseded")
        started = time.perf_counter()
        probs = self.exp_reranker.score(query, english, candidates, is_cancelled=is_cancelled)
        timings["reranker"] = time.perf_counter() - started
        scores = dict(zip(candidates, probs))
        conflicts = None
        if self.coin_facts is not None:
            wanted = self.coin_facts.query(query)
            conflicts = {pid: (self.coin_facts.compare(wanted, pid)[1], self.coin_facts.extras(wanted, pid))
                         for pid in candidates}
        final = final_order(candidates, scores, cfg.exp_fusion, conflicts)
        emit("final", final[:TOP], scores)
        timings["total"] = sum(timings.values())

        out = {"final": final, "pool": candidates, "timings": timings, "scores": scores}
        if detail:
            out.update(keyword=keyword, dense=dense, english=english)
        return out


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    add_config_args(parser)
    print(Config.from_args(parser.parse_args()))
