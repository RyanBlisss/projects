"""Translate between Slovak and English with the Helsinki-NLP opus-mt models.

These are small MarianMT models trained only on Slovak-English sentence pairs from OPUS,
the Open Parallel Corpus. They run on the CPU with torch, so they never share the GPU with
an MLX job. The Qwen translator in translate.py stays available with --translator qwen.

    python translate_opus.py "strieborná minca s koňom" "fínska minca s domčekom"
"""

import argparse
import time

SK_EN = "Helsinki-NLP/opus-mt-sk-en"
EN_SK = "Helsinki-NLP/opus-mt-en-sk"


class OpusTranslator:
    def __init__(self, sk_en=SK_EN, en_sk=EN_SK):
        self.names = {"en": sk_en, "sk": en_sk}
        self.models = {}  # loaded on first use, so a server that never translates to Slovak skips it

    def _model(self, target):
        if target not in self.models:
            from transformers import MarianMTModel, MarianTokenizer

            name = self.names[target]
            tok = MarianTokenizer.from_pretrained(name)
            model = MarianMTModel.from_pretrained(name).eval()
            model.generation_config.max_length = None  # max_new_tokens sets the limit; this silences a warning
            self.models[target] = (tok, model)
        return self.models[target]

    def _run(self, target, text, max_new_tokens):
        import torch

        tok, model = self._model(target)
        inputs = tok([text], return_tensors="pt", truncation=True, max_length=512)
        with torch.inference_mode():
            out = model.generate(**inputs, num_beams=4, max_new_tokens=max_new_tokens)
        return " ".join(tok.decode(out[0], skip_special_tokens=True).split())

    def to_english(self, query):
        return self._run("en", query, max_new_tokens=64)

    def to_slovak(self, text):
        return self._run("sk", text, max_new_tokens=512)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("queries", nargs="+", help="Slovak queries to translate into English")
    args = parser.parse_args(argv)
    translator = OpusTranslator()
    translator.to_english("minca")  # load the model, so the timings below are per query
    for query in args.queries:
        started = time.perf_counter()
        english = translator.to_english(query)
        print(f"{query!r} -> {english!r}  {(time.perf_counter() - started) * 1000:.0f} ms")


if __name__ == "__main__":
    main()
