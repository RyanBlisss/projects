# Search demo

A small script that searches the coins in `data/*.json`. It has two stages.

1. BM25 ranks all coins by their name, categories, and description. It needs no model and no packages beyond the standard library.
2. Kev, a decision model, reads the top candidates and keeps the ones that match the query.

## Run BM25 only

```sh
python3 search-demo/search_demo.py horse stars --endpoint ''
```

## Run with Kev

Start a local server for Kev with llama.cpp:

```sh
llama-server -hf ggml-org/Kev-4B-GGUF --port 8080
```

Kev has no text generation. The `/v1/chat/completions` route returns HTTP 501, so the script calls `/v1/systemone` instead. For each BM25 candidate, the script asks Kev whether the coin matches the query, and Kev returns a probability for "yes".

Then search:

```sh
python3 search-demo/search_demo.py "horse stars" --show-scores
```

Options:

- `--endpoint` sets the `/v1/systemone` URL. Pass an empty string to skip Kev.
- `--threshold` sets the minimum "yes" probability to keep a coin. The default is 0.5.
- `--top` sets how many BM25 candidates Kev scores. The default is 20.
- `--show-scores` prints Kev's "yes" probability for every candidate.
- `--data-dir` reads coins from another folder.

One query takes about 20 seconds, one Kev call per candidate.

## Limits

- The script reads the data files as they are. The catalog is partial: 102 data files and 4,843 coins so far.
- BM25 matches exact words only. "Stars" does not match "star". Kev handles those cases in stage 2.
- The Kev prompt is a first draft. It has not been tuned on the coin descriptions or checked against a labeled set of queries.
