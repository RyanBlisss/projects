"""Fine-tune the yes/no reranker with MLX.

The reranker reads a description next to one catalog entry and answers Yes or No.
Training shows it one description with a group of entries: the right coin and
GROUP - 1 wrong ones, and the loss is a softmax over the group's Yes-minus-No scores.

Wrong coins come from BM25 on the description and from BM25 on the right coin's
name, so they share a country, a year or a denomination with it.

The training descriptions are sentences of the coin's own description, so the right
coin's text would contain them word for word. They are removed from every card in the
group, the wrong ones too. An earlier version removed them from the right card only,
while the wrong cards (found by BM25 on the same sentences) kept them, and the model
learned "the card does not contain the query, so Yes", which inverts at search time.

Realistic typed queries (make_realistic.py) can be mixed in with --realistic-share. Their wrong
coins are BM25's top hits for the query, minus coins of the same design and coins that contain
as many of the query's words as the right coin does, since the query cannot tell those apart.

The run saves a checkpoint (adapter, optimizer, step) every --checkpoint-every steps. After a
crash or a timeout, the same command with --resume continues from the last checkpoint.

    python train_rerank.py --max-steps 2000
    python train_rerank.py --card facts --realistic-share 0.5 --max-steps 3000 --out DIR --resume
"""

import argparse
import json
import os
import random
import signal
import sys
import time

import mlx.core as mx
import mlx.nn as nn
import mlx.optimizers as optim
from mlx_lm import load
from mlx_lm.tuner.trainer import grad_checkpoint
from mlx_lm.tuner.utils import linear_to_lora_layers
from mlx.utils import tree_flatten, tree_unflatten

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from make_pairs import load_coins, read_rows  # noqa: E402
from rerank import CANDIDATE_TOKENS, CARDS, DEFAULT_RERANK_ADAPTER, clip, single_token, split_prompt  # noqa: E402
from retrieve import Retriever, coin_tokens, weighted_expand  # noqa: E402
from train_mlx import LORA_KEYS, OPEN_ENDED, fmt_duration, log, save_adapter  # noqa: E402

DATA_DIR = os.path.join(HERE, "..", "data")
GROUP = 6


CARD = CARDS["name_desc"]  # main() sets the card from --card


def card_without(coin, query):
    """The coin's card with every sentence of the query taken out of the description."""
    text = CARD(coin)
    for sentence in query.split(". "):
        sentence = sentence.strip().rstrip(".")
        if len(sentence) > 12:
            text = text.replace(sentence, "")
    return " ".join(text.split())


def make_groups(rows, coins, retriever, rng):
    """For each row: (query, [right coin, wrong coins...]) as coin dicts."""
    by_pid = {c["product_id"]: c for c in coins}
    groups = []
    for row in rows:
        right = by_pid.get(row["product_id"])
        if right is None:
            continue
        # Cards are compared as the model will see them, with the query's sentences removed. A wrong
        # coin that then reads exactly like the right one cannot be told apart, so it is skipped.
        same = card_without(right, row["query"])

        def wrong(found):
            return [c for c, _ in found
                    if c["product_id"] != right["product_id"] and card_without(c, row["query"]) != same]

        by_query = wrong(retriever.search(row["query"], 30))
        by_name = wrong(retriever.search(right["name"], 20))
        picked = rng.sample(by_query, min(4, len(by_query)))
        for coin in rng.sample(by_name, len(by_name)):
            if len(picked) >= GROUP - 1:
                break
            if coin not in picked:
                picked.append(coin)
        while len(picked) < GROUP - 1:
            coin = rng.choice(coins)
            if coin["product_id"] != right["product_id"] and coin not in picked:
                picked.append(coin)
        groups.append((row["query"], [right] + picked, True))
    return groups


def make_realistic_groups(rows, coins, retriever, rng):
    """Groups for typed queries. The query is not copied from the right coin's text, so its card
    stays whole (the third item, False, says so)."""
    by_pid = {c["product_id"]: c for c in coins}
    words = {c["product_id"]: set(coin_tokens(c, retriever.features)) for c in coins}
    groups, dropped = [], 0
    for row in rows:
        right = by_pid[row["product_id"]]
        query_tokens = weighted_expand(row["query"], retriever.features, retriever.speller, retriever.dictionary)

        def coverage(pid):
            return sum(w for t, w in query_tokens if t in words[pid])

        bar = coverage(right["product_id"])
        siblings = set(row.get("siblings") or [])
        found = [c for c, _ in retriever.search(row["query"], 40)]
        wrong = [c for c in found if c["product_id"] not in siblings and c["product_id"] != right["product_id"]
                 and coverage(c["product_id"]) < bar]
        if len(wrong) < GROUP - 1:
            dropped += 1  # the query names too few facts to tell the right coin from the rest
            continue
        picked = wrong[:3] + rng.sample(wrong[3:], min(GROUP - 4, len(wrong) - 3))
        while len(picked) < GROUP - 1:
            coin = rng.choice(coins)
            if coin["product_id"] not in siblings and coin not in picked:
                picked.append(coin)
        groups.append((row["query"], [right] + picked, False))
    log(f"Realistic groups: {len(groups)}, dropped {dropped} queries too vague to have {GROUP - 1} wrong coins")
    return groups


def encode_group(tok, query, coins, copied=True):
    """Token IDs for each (query, coin) prompt. The right coin is first. When the query was copied
    from the right coin's description, its sentences are taken out of every card in the group,
    so whether a card contains the query says nothing about which card is right."""
    head, suffix = split_prompt(tok, query)
    rows = []
    for coin in coins:
        text = card_without(coin, query) if copied else CARD(coin)
        tail = tok(clip(tok, text, CANDIDATE_TOKENS) + suffix, add_special_tokens=False).input_ids
        rows.append(head + tail)
    return rows


def batch_arrays(encoded, pad_id):
    """Inputs padded to one width, and the flat index of each row's last real token."""
    width = max(len(ids) for ids in encoded)
    inputs = mx.array([ids + [pad_id] * (width - len(ids)) for ids in encoded])
    last = mx.array([r * width + len(ids) - 1 for r, ids in enumerate(encoded)])
    return inputs, last


def margins(model, inputs, last, choices):
    """Yes logit minus No logit at each row's last token."""
    hidden = model.model(inputs)
    batch, width, size = hidden.shape
    picked = hidden.reshape(batch * width, size)[last]
    head = model.model.embed_tokens.as_linear if model.args.tie_word_embeddings else model.lm_head
    two = mx.take(head(picked), choices, axis=1).astype(mx.float32)
    return two[:, 1] - two[:, 0]


def loss_fn(model, inputs, last, choices):
    scores = margins(model, inputs, last, choices).reshape(-1, GROUP)
    return nn.losses.cross_entropy(scores, mx.zeros(scores.shape[0], dtype=mx.int32), reduction="mean")


def held_out_top1(model, tok, groups, choices, per_batch):
    """Share of held-out groups where the right coin scores highest."""
    hits = 0
    for start in range(0, len(groups), per_batch):
        encoded = []
        for query, coins, copied in groups[start : start + per_batch]:
            encoded += encode_group(tok, query, coins, copied)
        inputs, last = batch_arrays(encoded, tok.pad_token_id)
        scores = margins(model, inputs, last, choices).reshape(-1, GROUP)
        hits += int((mx.argmax(scores, axis=1) == 0).sum().item())
    return hits / len(groups)


def epoch_order(n, epoch, seed):
    """Indexes of the n groups in the order one epoch visits them. The order depends only on the
    seed and the epoch, so a resumed run visits the same groups in the same order."""
    order = list(range(n))
    random.Random(seed * 1000003 + epoch).shuffle(order)
    return order


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--base", default="Qwen/Qwen2.5-0.5B-Instruct")
    parser.add_argument("--train", default=os.path.join(HERE, "pairs", "train.jsonl"))
    parser.add_argument("--val", default=os.path.join(HERE, "pairs", "eval.jsonl"))
    parser.add_argument("--data-dir", default=DATA_DIR)
    parser.add_argument("--out", default=DEFAULT_RERANK_ADAPTER)
    parser.add_argument("--queries", type=int, default=8000, help="training descriptions to sample")
    parser.add_argument("--val-queries", type=int, default=300)
    parser.add_argument("--per-batch", type=int, default=1, help="descriptions per step, each with GROUP coins")
    parser.add_argument("--lr", type=float, default=2e-4)
    parser.add_argument("--rank", type=int, default=16)
    parser.add_argument("--lora-layers", type=int, default=12)
    parser.add_argument("--max-steps", type=int, default=0, help="stop after N steps (0 for one pass)")
    parser.add_argument("--epochs", type=int, default=1, help="passes over the groups; 0 runs until Ctrl+C")
    parser.add_argument("--eval-every", type=int, default=250)
    parser.add_argument("--cap-gb", type=float, default=3.0, help="MLX memory limit")
    parser.add_argument(
        "--gpu-share", type=float, default=0.6,
        help="share of wall time the GPU may train; the rest it sleeps so the Mac stays responsive",
    )
    parser.add_argument("--card", default="name_desc", choices=sorted(CARDS))
    parser.add_argument("--realistic", default=os.path.join(HERE, "pairs", "realistic-train.jsonl"))
    parser.add_argument("--realistic-share", type=float, default=0.0,
                        help="share of training groups that use typed queries from --realistic")
    parser.add_argument("--init-adapter", help="start from this LoRA adapter instead of a fresh one")
    parser.add_argument("--checkpoint-every", type=int, default=100)
    parser.add_argument("--resume", action="store_true", help="continue from the checkpoint in --out/checkpoint")
    parser.add_argument("--seed", type=int, default=0)
    args = parser.parse_args(argv)
    global CARD
    CARD = CARDS[args.card]

    cap = int(args.cap_gb * 2**30)
    mx.set_memory_limit(cap)
    mx.set_cache_limit(min(cap // 4, 512 * 2**20))
    rng = random.Random(args.seed)
    mx.random.seed(args.seed)

    log(f"Loading {args.base}")
    model, wrapper = load(args.base)
    tok = wrapper._tokenizer
    model.set_dtype(mx.float16)
    model.freeze()
    lora_config = {"rank": args.rank, "scale": 2.0, "dropout": 0.0, "keys": LORA_KEYS}
    linear_to_lora_layers(model, args.lora_layers, lora_config)
    if args.init_adapter:
        model.load_weights(os.path.join(args.init_adapter, "adapters.safetensors"), strict=False)
        log(f"Started from adapter {args.init_adapter}")
    # Recompute each layer's activations during the backward pass instead of storing them.
    # Training then fits in a few GB, so it does not push the Mac into swap.
    grad_checkpoint(model.layers[0])
    model.train()
    choices = mx.array([single_token(tok, "No"), single_token(tok, "Yes")])

    coins = load_coins(args.data_dir)
    retriever = Retriever(coins)
    train_rows = read_rows(args.train)
    train_rows = rng.sample(train_rows, min(args.queries, len(train_rows)))
    # Checkpoints are chosen on val_rows, so they must not be rows eval_search.py scores.
    # The 200-row sample below mirrors eval_search.py's (random.Random(0), 200 rows of pairs/eval.jsonl).
    all_val = read_rows(args.val)
    scored = {(r["product_id"], r["query"]) for r in random.Random(0).sample(all_val, 200)}
    val_rows = random.Random(args.seed + 1).sample(
        [r for r in all_val if (r["product_id"], r["query"]) not in scored], args.val_queries)
    log(f"Building groups for {len(train_rows)} training and {len(val_rows)} held-out descriptions")
    started = time.time()
    groups = make_groups(train_rows, coins, retriever, rng)
    val_groups = make_groups(val_rows, coins, retriever, random.Random(args.seed + 2))
    if args.realistic_share > 0:
        typed = read_rows(args.realistic)
        random.Random(args.seed + 3).shuffle(typed)
        # The last val-queries typed rows are held out to pick the best checkpoint. Their designs
        # are still training designs; the eval designs were removed by make_realistic.py.
        typed_val, typed = typed[-args.val_queries:], typed[: -args.val_queries]
        n_typed = int(len(groups) * args.realistic_share / (1 - args.realistic_share)) if args.realistic_share < 1 else len(typed)
        typed_groups = make_realistic_groups(typed[:n_typed], coins, retriever, rng)
        val_groups += make_realistic_groups(typed_val, coins, retriever, random.Random(args.seed + 4))
        if args.realistic_share >= 1:
            groups = []
        groups += typed_groups
        rng.shuffle(groups)
    log(f"Groups built in {time.time() - started:.0f}s: {len(groups)} training, {len(val_groups)} held out")

    steps_per_epoch = len(groups) // args.per_batch
    total = steps_per_epoch * args.epochs if args.epochs else OPEN_ENDED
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

    checkpoint = os.path.join(args.out, "checkpoint")
    first = 1
    if args.resume and os.path.exists(os.path.join(checkpoint, "state.json")):
        with open(os.path.join(checkpoint, "state.json")) as f:
            state = json.load(f)
        model.load_weights(os.path.join(checkpoint, "adapters.safetensors"), strict=False)
        optimizer.init(model.trainable_parameters())
        optimizer.state = tree_unflatten(list(mx.load(os.path.join(checkpoint, "optimizer.safetensors")).items()))
        first, best = state["step"] + 1, state["best"]
        log(f"Resumed after step {state['step']}, best held-out top-1 so far {best:.3f}")
    else:
        model.eval()
        best = held_out_top1(model, tok, val_groups, choices, args.per_batch * 2)
        log(f"Held-out top-1 within a group of {GROUP} before training: {best:.3f}")
        model.train()

    def save_checkpoint(step):
        os.makedirs(checkpoint, exist_ok=True)
        mx.save_safetensors(os.path.join(checkpoint, "adapters.safetensors"), dict(tree_flatten(model.trainable_parameters())))
        mx.save_safetensors(os.path.join(checkpoint, "optimizer.safetensors"), dict(tree_flatten(optimizer.state)))
        with open(os.path.join(checkpoint, "state.json"), "w") as f:
            json.dump({"step": step, "best": best, "total": total}, f)
        save_adapter(model, os.path.join(args.out, "snapshots", f"step-{step:07d}"), args.lora_layers, lora_config)

    stop = []
    signal.signal(signal.SIGINT, lambda *_: stop.append(True))
    signal.signal(signal.SIGTERM, lambda *_: stop.append(True))
    started = time.time()
    running, window = 0.0, 0
    order, shuffled_for = None, -1
    for step in range(first, total + 1):
        step_started = time.time()
        epoch, pos = divmod(step - 1, steps_per_epoch)
        if epoch != shuffled_for:
            order = epoch_order(len(groups), epoch, args.seed)
            shuffled_for = epoch
        chunk = [groups[i] for i in order[pos * args.per_batch : (pos + 1) * args.per_batch]]
        encoded = []
        for query, group, copied in chunk:
            encoded += encode_group(tok, query, group, copied)
        inputs, last = batch_arrays(encoded, tok.pad_token_id)
        loss, grads = loss_and_grad(model, inputs, last, choices)
        optimizer.update(model, grads)
        mx.eval(model.trainable_parameters(), optimizer.state, loss)
        running += loss.item()
        window += 1
        if args.gpu_share < 1:
            busy = time.time() - step_started
            time.sleep(busy * (1 - args.gpu_share) / args.gpu_share)
        rate = (time.time() - started) / (step - first + 1)
        if step % 25 == 0 or step == 1:
            open_ended = total >= OPEN_ENDED
            where = f"step {step}" if open_ended else f"step {step}/{total}"
            eta = "open-ended" if open_ended else f"ETA {fmt_duration(rate * (total - step))}"
            log(f"{where} loss {running / window:.4f} {rate:.2f}s/step {eta} "
                f"peak {mx.get_peak_memory() / 2**30:.2f} GB")
            running, window = 0.0, 0
        if step % args.eval_every == 0 or step == total or stop:
            model.eval()
            top1 = held_out_top1(model, tok, val_groups, choices, args.per_batch * 2)
            model.train()
            if top1 > best:
                best = top1
                save_adapter(model, args.out, args.lora_layers, lora_config)
                log(f"step {step}: held-out top-1 {top1:.3f}, new best, saved")
            else:
                log(f"step {step}: held-out top-1 {top1:.3f}, best {best:.3f}")
        if step % args.checkpoint_every == 0 or step == total or stop:
            save_checkpoint(step)
        if stop:
            log("Stopped by Ctrl+C")
            break
    log(f"Finished in {fmt_duration(time.time() - started)}. Best held-out top-1 {best:.3f}, adapter in {args.out}")


if __name__ == "__main__":
    main()
