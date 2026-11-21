"""Fine-tune a small causal language model with LoRA. It answers a description with a coin name.

The training pairs come from make_pairs.py. Only the answer tokens count toward
the loss, so the model learns to name the coin and not to repeat the description.
"""

import argparse
import math
import os
import random
import time

import torch
from peft import LoraConfig, get_peft_model
from transformers import AutoModelForCausalLM, AutoTokenizer

from make_pairs import PROMPT, encode, read_rows  # noqa: F401  (PROMPT is re-exported)

HERE = os.path.dirname(os.path.abspath(__file__))
# Weights stay outside the repository, so they are never committed.
DEFAULT_ADAPTER = os.path.expanduser("~/.cache/euromince-search/adapter")


def batches(examples, batch_size, pad_id, rng):
    """Batches of similar length, in random order, so little compute goes to padding."""
    order = list(range(len(examples)))
    rng.shuffle(order)
    order.sort(key=lambda i: len(examples[i][0]))
    groups = [order[start:start + batch_size] for start in range(0, len(order), batch_size)]
    rng.shuffle(groups)
    for group in groups:
        chunk = [examples[i] for i in group]
        width = max(len(ids) for ids, _ in chunk)
        input_ids = torch.full((len(chunk), width), pad_id, dtype=torch.long)
        labels = torch.full((len(chunk), width), -100, dtype=torch.long)
        attention = torch.zeros((len(chunk), width), dtype=torch.long)
        for row, (ids, lab) in enumerate(chunk):
            input_ids[row, :len(ids)] = torch.tensor(ids)
            labels[row, :len(lab)] = torch.tensor(lab)
            attention[row, :len(ids)] = 1
        yield input_ids, attention, labels


def target_loss(model, input_ids, attention, labels):
    """Cross-entropy over the answer tokens only.

    The output layer scores about 152,000 vocabulary entries at every position.
    Scoring only the positions that predict an answer token keeps the memory small.
    """
    core = model.base_model.model
    hidden = core.model(input_ids=input_ids, attention_mask=attention).last_hidden_state
    targets = labels[:, 1:]
    keep = targets != -100
    logits = core.lm_head(hidden[:, :-1][keep])
    return torch.nn.functional.cross_entropy(logits.float(), targets[keep])


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--base", default="Qwen/Qwen2.5-0.5B")
    parser.add_argument("--train", default=os.path.join(HERE, "pairs", "train.jsonl"))
    parser.add_argument("--out", default=DEFAULT_ADAPTER)
    parser.add_argument("--epochs", type=int, default=2)
    parser.add_argument("--batch-size", type=int, default=16)
    parser.add_argument("--lr", type=float, default=3e-4)
    parser.add_argument("--rank", type=int, default=32)
    parser.add_argument("--log-every", type=int, default=50)
    parser.add_argument("--lora-layers", type=int, default=12,
                        help="put adapters only in the top N layers; the backward pass stops "
                             "below them (0 means every layer)")
    parser.add_argument("--checkpointing", action="store_true",
                        help="recompute activations in the backward pass: less memory, slower")
    parser.add_argument("--dtype", choices=["bfloat16", "float16", "float32"], default="bfloat16")
    parser.add_argument("--mps-fraction", type=float, default=0.4,
                        help="GPU memory cap as a share of the recommended working set "
                             "(11.8 GB on this Mac). Above the cap PyTorch raises an "
                             "out-of-memory error instead of letting the Mac swap.")
    parser.add_argument("--limit", type=int, default=0,
                        help="use only the first N training rows, for a timing run")
    parser.add_argument("--max-steps", type=int, default=0,
                        help="stop after N steps, for a timing run")
    parser.add_argument("--seed", type=int, default=0)
    args = parser.parse_args(argv)

    torch.manual_seed(args.seed)
    rng = random.Random(args.seed)
    device = torch.device("mps" if torch.backends.mps.is_available() else "cpu")
    print(f"device: {device}")
    if device.type == "mps":
        torch.mps.set_per_process_memory_fraction(args.mps_fraction)
        cap = args.mps_fraction * torch.mps.recommended_max_memory() / 2**30
        print(f"GPU memory cap: {cap:.2f} GB")

    tok = AutoTokenizer.from_pretrained(args.base)
    rows = read_rows(args.train)
    if args.limit:
        rows = rows[:args.limit]
    examples, skipped = encode(tok, rows)
    print(f"training examples: {len(examples)} (skipped {skipped} too long)")

    model = AutoModelForCausalLM.from_pretrained(args.base, dtype=getattr(torch, args.dtype))
    model.config.use_cache = False
    n_layers = model.config.num_hidden_layers
    top = args.lora_layers if 0 < args.lora_layers < n_layers else n_layers
    lora = LoraConfig(
        r=args.rank,
        lora_alpha=2 * args.rank,
        lora_dropout=0.0,
        target_modules=["q_proj", "k_proj", "v_proj", "o_proj", "gate_proj", "up_proj", "down_proj"],
        layers_to_transform=list(range(n_layers - top, n_layers)),
        task_type="CAUSAL_LM",
    )
    model = get_peft_model(model, lora).to(device)
    print(f"adapters in the top {top} of {n_layers} layers")
    if args.checkpointing:
        model.base_model.model.gradient_checkpointing_enable(gradient_checkpointing_kwargs={"use_reentrant": False})
    model.train()
    model.print_trainable_parameters()

    params = [p for p in model.parameters() if p.requires_grad]
    optimizer = torch.optim.AdamW(params, lr=args.lr)
    steps_per_epoch = math.ceil(len(examples) / args.batch_size)
    total = steps_per_epoch * args.epochs
    if args.max_steps:
        total = min(total, args.max_steps)
    warmup = max(1, min(100, total // 10))

    def lr_factor(step):
        if step < warmup:
            return (step + 1) / warmup
        return max(0.0, (total - step) / max(1, total - warmup))

    scheduler = torch.optim.lr_scheduler.LambdaLR(optimizer, lr_factor)
    step, started, running = 0, time.time(), 0.0
    for epoch in range(args.epochs):
        for input_ids, attention, labels in batches(examples, args.batch_size, tok.pad_token_id, rng):
            loss = target_loss(
                model,
                input_ids.to(device),
                attention.to(device),
                labels.to(device),
            )
            loss.backward()
            torch.nn.utils.clip_grad_norm_(params, 1.0)
            optimizer.step()
            scheduler.step()
            optimizer.zero_grad()
            step += 1
            running += loss.item()
            if step % args.log_every == 0:
                elapsed = time.time() - started
                gpu = torch.mps.current_allocated_memory() / 2**30 if device.type == "mps" else 0.0
                print(f"epoch {epoch + 1} step {step}/{total} loss {running / args.log_every:.4f} "
                      f"{elapsed / step:.2f}s per step, GPU {gpu:.2f} GB")
                running = 0.0
            if step >= total:
                break
        if step >= total:
            break

    os.makedirs(args.out, exist_ok=True)
    model.save_pretrained(args.out)
    print(f"saved adapter to {args.out} after {step} steps in {time.time() - started:.0f}s")


if __name__ == "__main__":
    main()
