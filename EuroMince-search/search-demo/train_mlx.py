"""Fine-tune the coin-naming model with MLX, Apple's array framework for its own chips.

This trains the same LoRA adapter as train_model.py: same pairs, same prompt, and
the loss on the answer tokens only. MLX runs on the Mac's GPU without the extra
layers PyTorch puts between the model and Metal.

MLX's own memory limit is a guideline, not a hard cap, so this script enforces
the cap itself. The longest batch runs first, so the biggest step is the first
one, and every step checks the peak memory. A step over the cap stops the run.
"""

import argparse
import json
import math
import os
import random
import sys
import time

import mlx.core as mx
import mlx.nn as nn
import mlx.optimizers as optim
from mlx.utils import tree_flatten
from mlx_lm import load
from mlx_lm.tuner.utils import linear_to_lora_layers

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from make_pairs import encode, read_rows  # noqa: E402

# Weights stay outside the repository, so they are never committed.
DEFAULT_ADAPTER = os.path.expanduser("~/.cache/euromince-search/mlx-adapter")
LORA_KEYS = [
    "self_attn.q_proj", "self_attn.k_proj", "self_attn.v_proj", "self_attn.o_proj",
    "mlp.gate_proj", "mlp.up_proj", "mlp.down_proj",
]


def batches(examples, batch_size, pad_id, rng, longest_first):
    """Batches of similar length in random order. Optionally the longest batch goes first."""
    order = list(range(len(examples)))
    rng.shuffle(order)
    order.sort(key=lambda i: len(examples[i][0]))
    groups = [order[start:start + batch_size] for start in range(0, len(order), batch_size)]
    rng.shuffle(groups)
    if longest_first:
        biggest = max(range(len(groups)),
                      key=lambda g: len(groups[g]) * max(len(examples[i][0]) for i in groups[g]))
        groups.insert(0, groups.pop(biggest))
    for group in groups:
        chunk = [examples[i] for i in group]
        width = max(len(ids) for ids, _ in chunk)
        inputs, positions, targets = [], [], []
        for row, (ids, labels) in enumerate(chunk):
            inputs.append(ids + [pad_id] * (width - len(ids)))
            # Position t predicts token t + 1. Keep the positions whose next token is an answer token.
            for t in range(len(labels) - 1):
                if labels[t + 1] != -100:
                    positions.append(row * width + t)
                    targets.append(labels[t + 1])
        yield mx.array(inputs), mx.array(positions), mx.array(targets)


def loss_fn(model, inputs, positions, targets):
    """Cross-entropy over the answer tokens only.

    Right padding needs no attention mask: the causal mask already stops real
    tokens from seeing the padding after them.
    """
    hidden = model.model(inputs)
    batch, width, size = hidden.shape
    picked = hidden.reshape(batch * width, size)[positions]
    if model.args.tie_word_embeddings:
        logits = model.model.embed_tokens.as_linear(picked)
    else:
        logits = model.lm_head(picked)
    return nn.losses.cross_entropy(logits.astype(mx.float32), targets, reduction="mean")


def save_adapter(model, out, lora_layers, lora_config):
    """Write the adapter in the layout mlx_lm.load(..., adapter_path=out) reads."""
    os.makedirs(out, exist_ok=True)
    mx.save_safetensors(os.path.join(out, "adapters.safetensors"),
                        dict(tree_flatten(model.trainable_parameters())))
    with open(os.path.join(out, "adapter_config.json"), "w") as f:
        json.dump({"fine_tune_type": "lora", "num_layers": lora_layers,
                   "lora_parameters": lora_config}, f, indent=2)


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--base", default="Qwen/Qwen2.5-0.5B")
    parser.add_argument("--train", default=os.path.join(HERE, "pairs", "train.jsonl"))
    parser.add_argument("--out", default=DEFAULT_ADAPTER)
    parser.add_argument("--epochs", type=int, default=2)
    parser.add_argument("--batch-size", type=int, default=8,
                        help="16 peaks at 4.8 GB on the longest batch, over the default cap")
    parser.add_argument("--lr", type=float, default=3e-4)
    parser.add_argument("--rank", type=int, default=32)
    parser.add_argument("--lora-layers", type=int, default=12,
                        help="put adapters only in the top N layers")
    parser.add_argument("--dtype", choices=["float16", "bfloat16", "float32"], default="float16",
                        help="weight type; the M2 GPU runs float16 natively")
    parser.add_argument("--cap-gb", type=float, default=4.7,
                        help="stop the run if a step's peak GPU memory goes above this")
    parser.add_argument("--log-every", type=int, default=50)
    parser.add_argument("--limit", type=int, default=0,
                        help="use only the first N training rows, for a timing run")
    parser.add_argument("--max-steps", type=int, default=0,
                        help="stop after N steps, for a timing run")
    parser.add_argument("--seed", type=int, default=0)
    args = parser.parse_args(argv)

    cap = int(args.cap_gb * 2**30)
    mx.set_memory_limit(cap)
    mx.set_cache_limit(cap // 4)
    rng = random.Random(args.seed)
    mx.random.seed(args.seed)

    model, wrapper = load(args.base)
    tok = wrapper._tokenizer
    model.set_dtype(getattr(mx, args.dtype))
    model.freeze()
    lora_config = {"rank": args.rank, "scale": 2.0, "dropout": 0.0, "keys": LORA_KEYS}
    linear_to_lora_layers(model, args.lora_layers, lora_config)
    model.train()
    trainable = sum(v.size for _, v in tree_flatten(model.trainable_parameters()))
    print(f"GPU memory cap: {args.cap_gb:.2f} GB, adapters in the top {args.lora_layers} layers, "
          f"{trainable:,} trainable parameters, {args.dtype}")

    rows = read_rows(args.train)
    if args.limit:
        rows = rows[:args.limit]
    examples, skipped = encode(tok, rows)
    print(f"training examples: {len(examples)} (skipped {skipped} too long)")

    total = math.ceil(len(examples) / args.batch_size) * args.epochs
    if args.max_steps:
        total = min(total, args.max_steps)
    warmup = max(1, min(100, total // 10))
    schedule = optim.join_schedules(
        [optim.linear_schedule(args.lr / warmup, args.lr, warmup),
         optim.linear_schedule(args.lr, 0.0, max(1, total - warmup))],
        [warmup],
    )
    optimizer = optim.AdamW(learning_rate=schedule)
    loss_and_grad = nn.value_and_grad(model, loss_fn)

    step, started, running = 0, time.time(), 0.0
    for epoch in range(args.epochs):
        for inputs, positions, targets in batches(examples, args.batch_size, tok.pad_token_id,
                                                  rng, longest_first=(epoch == 0)):
            loss, grads = loss_and_grad(model, inputs, positions, targets)
            optimizer.update(model, grads)
            mx.eval(model.trainable_parameters(), optimizer.state, loss)
            step += 1
            running += loss.item()
            peak = mx.get_peak_memory()
            if peak > cap:
                print(f"stopped at step {step}: peak GPU memory {peak / 2**30:.2f} GB is over the "
                      f"{args.cap_gb:.2f} GB cap. Lower --batch-size or raise --cap-gb.")
                sys.exit(2)
            if step % args.log_every == 0:
                elapsed = time.time() - started
                print(f"epoch {epoch + 1} step {step}/{total} loss {running / args.log_every:.4f} "
                      f"{elapsed / step:.2f}s per step, peak GPU {peak / 2**30:.2f} GB")
                running = 0.0
            if step >= total:
                break
        if step >= total:
            break

    save_adapter(model, args.out, args.lora_layers, lora_config)
    print(f"saved adapter to {args.out} after {step} steps in {time.time() - started:.0f}s")


if __name__ == "__main__":
    main()
