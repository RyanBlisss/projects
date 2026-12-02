"""Fine-tune the coin-naming model with MLX.

Same training pairs, prompt, answer-only loss and LoRA configuration
as the original train_model.py.

Includes timestamped progress logging to identify slow or stalled stages.
"""

import argparse
import itertools
import json
import math
import os
import random
import signal
import sys
import time

import mlx.core as mx
import mlx.nn as nn
import mlx.optimizers as optim
from mlx.utils import tree_flatten, tree_unflatten
from mlx_lm import load
from mlx_lm.tuner.trainer import grad_checkpoint
from mlx_lm.tuner.utils import linear_to_lora_layers

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from make_pairs import encode, read_rows  # noqa: E402


DEFAULT_ADAPTER = os.path.expanduser("~/.cache/euromince-search/mlx-adapter")

# Total step count for a run with no end (--epochs 0). The learning rate decays over this horizon,
# so after warmup it stays at its peak for any run that is stopped in practice.
OPEN_ENDED = 10**9

LORA_KEYS = [
    "self_attn.q_proj",
    "self_attn.k_proj",
    "self_attn.v_proj",
    "self_attn.o_proj",
    "mlp.gate_proj",
    "mlp.up_proj",
    "mlp.down_proj",
]


# ---------------------------------------------------------------------
# Logging
# ---------------------------------------------------------------------

SCRIPT_STARTED = time.time()


def log(message):
    # Clear the live progress line first, so the message starts on a fresh line.
    if sys.stderr.isatty():
        sys.stderr.write("\r\033[K")
    elapsed = time.time() - SCRIPT_STARTED
    print(f"[{elapsed:9.2f}s] {message}", flush=True)


def fmt_duration(seconds):
    minutes, seconds = divmod(int(seconds), 60)
    hours, minutes = divmod(minutes, 60)
    return f"{hours}h{minutes:02d}m" if hours else f"{minutes}m{seconds:02d}s"


def show_progress(epoch, epochs, step, total, loss, rate, peak):
    """Redraw one status line in place. Does nothing when stderr is not a terminal."""
    if not sys.stderr.isatty():
        return
    if total >= OPEN_ENDED:
        where = f"step {step} epoch {epoch}"
        tail = f"loss {loss:.3f} {rate:.2f}s/step peak {peak / 2**30:.2f} GB"
    else:
        width = 30
        filled = width * step // total
        bar = "#" * filled + "-" * (width - filled)
        where = f"[{bar}] {step}/{total} epoch {epoch}/{epochs}"
        tail = (
            f"loss {loss:.3f} {rate:.2f}s/step ETA {fmt_duration(rate * (total - step))} "
            f"peak {peak / 2**30:.2f} GB"
        )
    sys.stderr.write(f"\r{where} {tail}\033[K")
    sys.stderr.flush()


# ---------------------------------------------------------------------
# Batching
# ---------------------------------------------------------------------


def batches(examples, batch_size, pad_id, rng, longest_first):
    """Batch examples of similar length."""

    order = list(range(len(examples)))
    rng.shuffle(order)
    order.sort(key=lambda i: len(examples[i][0]))

    groups = [
        order[start : start + batch_size] for start in range(0, len(order), batch_size)
    ]

    rng.shuffle(groups)

    if longest_first:
        biggest = max(
            range(len(groups)),
            key=lambda g: len(groups[g]) * max(len(examples[i][0]) for i in groups[g]),
        )
        groups.insert(0, groups.pop(biggest))

    for group in groups:
        chunk = [examples[i] for i in group]
        width = max(len(ids) for ids, _ in chunk)

        inputs = []
        positions = []
        targets = []

        for row, (ids, labels) in enumerate(chunk):
            inputs.append(ids + [pad_id] * (width - len(ids)))

            # Position t predicts token t + 1.
            # Only calculate loss on answer tokens.
            for t in range(len(labels) - 1):
                if labels[t + 1] != -100:
                    positions.append(row * width + t)
                    targets.append(labels[t + 1])

        yield (
            mx.array(inputs),
            mx.array(positions),
            mx.array(targets),
        )


# ---------------------------------------------------------------------
# Loss
# ---------------------------------------------------------------------


def answer_logits(model, inputs, positions):
    """Logits at the given flat positions only, so the LM head skips the prompt."""

    hidden = model.model(inputs)

    batch, width, size = hidden.shape

    picked = hidden.reshape(batch * width, size)[positions]

    if model.args.tie_word_embeddings:
        return model.model.embed_tokens.as_linear(picked)
    return model.lm_head(picked)


def loss_fn(model, inputs, positions, targets):
    """Cross-entropy over answer tokens only."""

    return nn.losses.cross_entropy(
        answer_logits(model, inputs, positions).astype(mx.float32),
        targets,
        reduction="mean",
    )


# ---------------------------------------------------------------------
# Adapter saving
# ---------------------------------------------------------------------


def save_adapter(model, out, lora_layers, lora_config):
    """Save adapter in mlx_lm-compatible format."""

    log(f"Saving adapter to {out}")

    os.makedirs(out, exist_ok=True)

    mx.save_safetensors(
        os.path.join(out, "adapters.safetensors"),
        dict(tree_flatten(model.trainable_parameters())),
    )

    with open(os.path.join(out, "adapter_config.json"), "w") as f:
        json.dump(
            {
                "fine_tune_type": "lora",
                "num_layers": lora_layers,
                "lora_parameters": lora_config,
            },
            f,
            indent=2,
        )

    log("Adapter saved successfully")


# ---------------------------------------------------------------------
# Main
# ---------------------------------------------------------------------


def validation_scores(model, tok, examples, batch_size):
    """Score held-out rows without gradients. Returns (loss per answer token, exact share).

    A row is exact when the top token matches the gold token at every answer position.
    Greedy decoding then produces the gold name, so the exact share is top-1 without
    running the search. Rows are sorted by length to keep the padding small.
    """
    order = sorted(range(len(examples)), key=lambda i: len(examples[i][0]))
    loss_sum, tokens, exact = 0.0, 0, 0
    for start in range(0, len(order), batch_size):
        chunk = [examples[i] for i in order[start : start + batch_size]]
        width = max(len(ids) for ids, _ in chunk)
        inputs = mx.array([ids + [tok.pad_token_id] * (width - len(ids)) for ids, _ in chunk])

        positions, targets, owner = [], [], []
        for row, (ids, labels) in enumerate(chunk):
            for t in range(len(labels) - 1):
                if labels[t + 1] != -100:
                    positions.append(row * width + t)
                    targets.append(labels[t + 1])
                    owner.append(row)

        logits = answer_logits(model, inputs, mx.array(positions)).astype(mx.float32)
        target_arr = mx.array(targets)
        loss_sum += nn.losses.cross_entropy(logits, target_arr, reduction="sum").item()
        tokens += len(targets)

        hits = (mx.argmax(logits, axis=-1) == target_arr).tolist()
        row_exact = [True] * len(chunk)
        for row, hit in zip(owner, hits):
            row_exact[row] = row_exact[row] and hit
        exact += sum(row_exact)
    return loss_sum / tokens, exact / len(examples)


def check_checkpoint(model, tok, val_examples, args, lora_config, step, best):
    """Score the held-out rows and save the adapter if it beats the best so far.

    Best means the higher exact share. The lower loss breaks ties.
    `best` is (exact share, -loss, step) or None. Returns the new best.
    """
    loss, exact = validation_scores(model, tok, val_examples, args.batch_size)
    current = (exact, -loss, step)
    summary = f"Held-out at step {step}: exact {exact:.3f}, loss {loss:.4f}"
    if best is None or current[:2] > best[:2]:
        save_adapter(model, args.out, args.lora_layers, lora_config)
        log(f"{summary}, new best, saved to {args.out}")
        return current
    log(f"{summary}, best is step {best[2]} (exact {best[0]:.3f})")
    return best


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])

    parser.add_argument(
        "--base",
        default="Qwen/Qwen2.5-0.5B",
    )

    parser.add_argument(
        "--train",
        default=os.path.join(HERE, "pairs", "train.jsonl"),
    )

    parser.add_argument(
        "--out",
        default=DEFAULT_ADAPTER,
    )

    parser.add_argument(
        "--epochs",
        type=int,
        default=2,
    )

    parser.add_argument(
        "--batch-size",
        type=int,
        default=8,
    )

    parser.add_argument(
        "--lr",
        type=float,
        default=3e-4,
    )

    parser.add_argument(
        "--rank",
        type=int,
        default=32,
    )

    parser.add_argument(
        "--lora-layers",
        type=int,
        default=12,
    )

    parser.add_argument(
        "--dtype",
        choices=["float16", "bfloat16", "float32"],
        default="float16",
    )

    parser.add_argument(
        "--cap-gb",
        type=float,
        default=4.7,
    )

    parser.add_argument(
        "--log-every",
        type=int,
        default=20,
    )

    parser.add_argument(
        "--limit",
        type=int,
        default=0,
    )

    parser.add_argument(
        "--max-steps",
        type=int,
        default=0,
    )

    parser.add_argument(
        "--val",
        default=os.path.join(HERE, "pairs", "eval.jsonl"),
        help="held-out sentences of the trained coins, scored during training. Pass '' to skip.",
    )

    parser.add_argument(
        "--val-limit",
        type=int,
        default=1000,
        help="score a random sample of this many held-out rows (0 for all)",
    )

    parser.add_argument(
        "--eval-every",
        type=int,
        default=250,
        help="score the held-out rows every N steps and keep the best adapter",
    )

    parser.add_argument(
        "--seed",
        type=int,
        default=0,
    )

    parser.add_argument(
        "--gpu-share",
        type=float,
        default=0.6,
        help="share of wall time the GPU may train; the rest it sleeps so the Mac stays responsive",
    )

    parser.add_argument(
        "--checkpoint-every",
        type=int,
        default=500,
        help="every N steps, write a resumable checkpoint and keep an adapter snapshot",
    )

    parser.add_argument(
        "--resume",
        action="store_true",
        help="continue from the checkpoint in --out/checkpoint",
    )

    args = parser.parse_args(argv)

    log("=" * 65)
    log("EUROMINCE MLX TRAINING")
    log("=" * 65)

    log(f"Base model: {args.base}")
    log(f"Dataset: {args.train}")
    log(f"Epochs: {args.epochs}")
    log(f"Batch size: {args.batch_size}")
    log(f"LoRA rank: {args.rank}")
    log(f"LoRA layers: {args.lora_layers}")
    log(f"Data type: {args.dtype}")
    log(f"Memory cap: {args.cap_gb:.2f} GB")
    log(f"Output: {args.out}")

    # -------------------------------------------------------------
    # Memory configuration
    # -------------------------------------------------------------

    cap = int(args.cap_gb * 2**30)

    log("Configuring MLX memory limits")

    mx.set_memory_limit(cap)
    mx.set_cache_limit(min(cap // 4, 512 * 2**20))

    rng = random.Random(args.seed)
    mx.random.seed(args.seed)

    log("Memory configuration complete")

    # -------------------------------------------------------------
    # Model loading
    # -------------------------------------------------------------

    log(f"Loading model: {args.base}")
    stage_started = time.time()

    model, wrapper = load(args.base)

    log(f"Model loaded in {time.time() - stage_started:.2f}s")

    tok = wrapper._tokenizer

    # -------------------------------------------------------------
    # Model dtype
    # -------------------------------------------------------------

    log(f"Converting model to {args.dtype}")
    stage_started = time.time()

    model.set_dtype(getattr(mx, args.dtype))

    log(f"Dtype conversion completed in {time.time() - stage_started:.2f}s")

    # -------------------------------------------------------------
    # Freeze base model
    # -------------------------------------------------------------

    log("Freezing base model")
    stage_started = time.time()

    model.freeze()

    log(f"Base model frozen in {time.time() - stage_started:.2f}s")

    # -------------------------------------------------------------
    # LoRA configuration
    # -------------------------------------------------------------

    lora_config = {
        "rank": args.rank,
        "scale": 2.0,
        "dropout": 0.0,
        "keys": LORA_KEYS,
    }

    log(f"Injecting LoRA into top {args.lora_layers} layers")
    stage_started = time.time()

    linear_to_lora_layers(
        model,
        args.lora_layers,
        lora_config,
    )

    log(f"LoRA injection completed in {time.time() - stage_started:.2f}s")

    # Recompute each layer's activations during the backward pass instead of storing them,
    # so training stays under the memory cap.
    grad_checkpoint(model.layers[0])
    model.train()

    trainable = sum(v.size for _, v in tree_flatten(model.trainable_parameters()))

    log(f"Trainable parameters: {trainable:,}")
    log("Model initialization complete")

    # -------------------------------------------------------------
    # Dataset loading
    # -------------------------------------------------------------

    log(f"Reading dataset: {args.train}")
    stage_started = time.time()

    rows = read_rows(args.train)

    log(f"Read {len(rows)} rows in {time.time() - stage_started:.2f}s")

    if args.limit:
        rows = rows[: args.limit]
        log(f"Dataset limited to {len(rows)} rows")

    # Every coin trains. The held-out rows hold back other sentences of the same coins,
    # so the check asks whether the model names a trained coin from wording it has not seen.
    val_rows = []
    if args.val:
        val_rows = read_rows(args.val)
        # eval_search.py scores 200 rows of this file, so checkpoint selection must not use them.
        scored = {(r["product_id"], r["query"]) for r in random.Random(0).sample(val_rows, 200)}
        val_rows = [r for r in val_rows if (r["product_id"], r["query"]) not in scored]
        if args.val_limit and len(val_rows) > args.val_limit:
            val_rows = random.Random(args.seed).sample(val_rows, args.val_limit)
        trained = {row["product_id"] for row in rows}
        covered = sum(row["product_id"] in trained for row in val_rows)
        log(f"Held-out rows: {len(val_rows)} from {args.val}, {covered} of them for coins in training")

    # -------------------------------------------------------------
    # Tokenization
    # -------------------------------------------------------------

    log("Encoding training examples")
    stage_started = time.time()

    examples, skipped = encode(tok, rows)
    val_examples, _ = encode(tok, val_rows) if val_rows else ([], 0)

    log(f"Encoding completed in {time.time() - stage_started:.2f}s")

    log(f"Training examples: {len(examples)} (skipped {skipped} too long)")

    if not examples:
        raise RuntimeError("No training examples available. Check the dataset.")

    # -------------------------------------------------------------
    # Optimizer
    # -------------------------------------------------------------

    steps_per_epoch = math.ceil(len(examples) / args.batch_size)

    total = steps_per_epoch * args.epochs if args.epochs else OPEN_ENDED

    if args.max_steps:
        total = min(total, args.max_steps)

    warmup = max(
        1,
        min(100, total // 10),
    )

    log(f"Steps per epoch: {steps_per_epoch}")
    log(f"Total planned steps: {total}")
    log(f"Warmup steps: {warmup}")

    log("Initializing learning-rate schedule")

    schedule = optim.join_schedules(
        [
            optim.linear_schedule(
                args.lr / warmup,
                args.lr,
                warmup,
            ),
            optim.linear_schedule(
                args.lr,
                0.0,
                max(1, total - warmup),
            ),
        ],
        [warmup],
    )

    optimizer = optim.AdamW(learning_rate=schedule)

    log("Initializing gradient function")

    loss_and_grad = nn.value_and_grad(
        model,
        loss_fn,
    )

    log("Training initialization complete")

    # -------------------------------------------------------------
    # Training
    # -------------------------------------------------------------

    step = 0
    best = None  # (exact share, -loss, step) of the best checkpoint so far
    checkpoint_dir = os.path.join(args.out, "checkpoint")
    if args.resume and os.path.exists(os.path.join(checkpoint_dir, "state.json")):
        with open(os.path.join(checkpoint_dir, "state.json")) as f:
            state = json.load(f)
        model.load_weights(os.path.join(checkpoint_dir, "adapters.safetensors"), strict=False)
        optimizer.init(model.trainable_parameters())
        optimizer.state = tree_unflatten(
            list(mx.load(os.path.join(checkpoint_dir, "optimizer.safetensors")).items())
        )
        step = state["step"]
        best = tuple(state["best"]) if state["best"] else None
        log(f"Resumed after step {step}, best so far {best}")
    first_step = step

    def save_checkpoint():
        """Resumable state, overwritten each time, plus an adapter snapshot that is kept."""
        os.makedirs(checkpoint_dir, exist_ok=True)
        mx.save_safetensors(
            os.path.join(checkpoint_dir, "adapters.safetensors"),
            dict(tree_flatten(model.trainable_parameters())),
        )
        mx.save_safetensors(
            os.path.join(checkpoint_dir, "optimizer.safetensors"),
            dict(tree_flatten(optimizer.state)),
        )
        with open(os.path.join(checkpoint_dir, "state.json"), "w") as f:
            json.dump({"step": step, "best": list(best) if best else None, "total": total}, f)
        save_adapter(
            model, os.path.join(args.out, "snapshots", f"step-{step:07d}"), args.lora_layers, lora_config
        )

    running = 0.0
    window = 0
    stop_requested = []

    def request_stop(signum, frame):
        # The first Ctrl+C finishes the current step and saves. A second one exits at once.
        if stop_requested:
            raise KeyboardInterrupt
        stop_requested.append(signum)
        log("Stop requested. Saving after the current step (press Ctrl+C again to quit now).")

    signal.signal(signal.SIGINT, request_stop)
    signal.signal(signal.SIGTERM, request_stop)

    log("=" * 65)
    log("STARTING TRAINING")
    log("=" * 65)

    started = time.time()
    epochs_to_run = itertools.count() if args.epochs == 0 else range(args.epochs)
    for epoch in epochs_to_run:
        if step >= total or stop_requested:
            break
        if (epoch + 1) * steps_per_epoch <= step:
            continue  # trained before the checkpoint, so skip the whole epoch
        skip = step - epoch * steps_per_epoch  # batches of this epoch already trained
        label = f"{epoch + 1}" if args.epochs == 0 else f"{epoch + 1}/{args.epochs}"
        log(f"Starting epoch {label}")

        epoch_started = time.time()

        # Each epoch has its own shuffle, seeded by the epoch number, so a resumed run
        # sees the same batches in the same order.
        epoch_batches = batches(
            examples,
            args.batch_size,
            tok.pad_token_id,
            random.Random(args.seed * 1000003 + epoch),
            longest_first=(epoch == 0),
        )

        for index, (inputs, positions, targets) in enumerate(epoch_batches):
            if index < skip:
                continue

            if step == first_step:
                log(
                    f"First batch shapes: "
                    f"inputs={inputs.shape}, "
                    f"positions={positions.shape}, "
                    f"targets={targets.shape}"
                )

                log("Starting first forward/backward pass")

            batch_started = time.time()

            loss, grads = loss_and_grad(
                model,
                inputs,
                positions,
                targets,
            )

            if step == first_step:
                log(
                    "First forward/backward pass completed in "
                    f"{time.time() - batch_started:.2f}s"
                )

            optimizer.update(model, grads)

            mx.eval(
                model.trainable_parameters(),
                optimizer.state,
                loss,
            )

            step += 1

            running += loss.item()
            window += 1

            if args.gpu_share < 1:
                busy = time.time() - batch_started
                time.sleep(busy * (1 - args.gpu_share) / args.gpu_share)

            peak = mx.get_peak_memory()

            if peak > cap:
                log(
                    f"STOPPED: GPU memory peak "
                    f"{peak / 2**30:.2f} GB exceeds "
                    f"the {args.cap_gb:.2f} GB cap"
                )

                sys.exit(2)

            rate = (time.time() - started) / (step - first_step)

            show_progress(epoch + 1, args.epochs, step, total, running / window, rate, peak)

            if step % args.log_every == 0 or step == first_step + 1:
                open_ended = total >= OPEN_ENDED
                where = f"Step {step}" if open_ended else f"Step {step}/{total}"
                eta = "open-ended" if open_ended else f"ETA {fmt_duration(rate * (total - step))}"
                log(
                    f"Epoch {label} | "
                    f"{where} | "
                    f"Loss {running / window:.4f} | "
                    f"{rate:.2f}s/step | "
                    f"{eta} | "
                    f"Peak GPU {peak / 2**30:.2f} GB"
                )

                running = 0.0
                window = 0

            if val_examples and step % args.eval_every == 0 and step < total:
                best = check_checkpoint(model, tok, val_examples, args, lora_config, step, best)

            if step % args.checkpoint_every == 0:
                save_checkpoint()

            if step >= total or stop_requested:
                break

        log(f"Epoch {label} completed in {time.time() - epoch_started:.2f}s")

    # -------------------------------------------------------------
    # Save adapter
    # -------------------------------------------------------------

    log("=" * 65)
    log("TRAINING STOPPED EARLY" if stop_requested else "TRAINING COMPLETED")
    log("=" * 65)

    if val_examples:
        best = check_checkpoint(model, tok, val_examples, args, lora_config, step, best)
        save_checkpoint()
        save_adapter(model, f"{args.out}-last", args.lora_layers, lora_config)
        log(f"Best checkpoint: step {best[2]}, in {args.out}. Final weights: {args.out}-last")
    else:
        save_checkpoint()
        save_adapter(model, args.out, args.lora_layers, lora_config)

    log(f"Finished {step} steps in {time.time() - started:.2f}s")


if __name__ == "__main__":
    main()
