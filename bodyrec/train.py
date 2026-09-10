# ===============================
# file: train.py
# Train the model on saved .npy sequences in data/<label>/
# ===============================
from __future__ import annotations
import json
import math
import random
from pathlib import Path
from typing import List, Dict, Tuple, Optional, DefaultDict
from collections import defaultdict

import numpy as np
import torch
from torch.utils.data import Dataset, DataLoader
from exercise_model import TemporalNet, ModelConfig

# -------- config --------
DATA_DIR = Path("data")
SEQ_LEN = 10  # keep in sync with collector
VAL_RATIO = 0.2
MIN_VAL_PER_CLASS = (
    2  # try to keep at least this many per class in val (if enough samples)
)
EPOCHS = 1000
PATIENCE = 300  # early stopping on val_loss
LR = 1e-3
WEIGHT_DECAY = 1e-4
RNG_SEED = 42
BATCH_MAX = 32  # safe for tiny datasets
CKPT_PATH = "exercise_model.pth"
LABELS_JSON = "labels.json"
NORM_JSON = "norm_stats.json"


# -------- utils --------
def set_all_seeds(seed: int = RNG_SEED):
    random.seed(seed)
    np.random.seed(seed)
    torch.manual_seed(seed)
    torch.cuda.manual_seed_all(seed)
    torch.backends.cudnn.deterministic = True
    torch.backends.cudnn.benchmark = False


def discover_files() -> Tuple[List[Path], Dict[str, int]]:
    classes = sorted([p.name for p in DATA_DIR.iterdir() if p.is_dir()])
    assert classes, f"No class folders under {DATA_DIR.resolve()}"
    label_to_idx = {c: i for i, c in enumerate(classes)}
    files: List[Path] = []
    for c in classes:
        files += sorted((DATA_DIR / c).glob("*.npy"))
    assert files, "No .npy sequences found under ./data/<label>/"
    return files, label_to_idx


def shape_of(path: Path) -> Tuple[int, int]:
    arr = np.load(path)
    return arr.shape  # (T, F)


def filter_by_shape(
    files: List[Path], expected_T: int
) -> Tuple[List[Path], Optional[int]]:
    """Keep only files with T==expected_T. Return kept files and inferred F."""
    kept: List[Path] = []
    F_inferred: Optional[int] = None
    for p in files:
        try:
            T, F = shape_of(p)
        except Exception:
            continue
        if T == expected_T:
            kept.append(p)
            if F_inferred is None:
                F_inferred = F
    return kept, F_inferred


def stratified_split(
    files: List[Path],
    val_ratio: float = VAL_RATIO,
    seed: int = RNG_SEED,
    min_val_per_class: int = MIN_VAL_PER_CLASS,
) -> Tuple[List[Path], List[Path]]:
    """
    Per-class split so each class (when possible) goes to both train and val.
    Tries to allocate at least `min_val_per_class` to val if the class has enough samples.
    """
    buckets: DefaultDict[str, List[Path]] = defaultdict(list)
    for p in files:
        buckets[p.parent.name].append(p)

    train, val = [], []
    rnd = random.Random(seed)

    for cls, arr in buckets.items():
        rnd.shuffle(arr)
        if len(arr) <= 1:
            # With 1 sample, put it to val; train will miss this class (tiny dataset edge case)
            val += arr
            continue

        target_val = max(1, int(round(len(arr) * val_ratio)))
        if len(arr) >= 2 * min_val_per_class:
            target_val = max(target_val, min_val_per_class)

        target_val = min(target_val, len(arr) - 1)  # keep at least 1 for train
        val += arr[:target_val]
        train += arr[target_val:]

    return train, val


def compute_norm_stats(files: List[Path]) -> Tuple[np.ndarray, np.ndarray]:
    feats = []
    for p in files:
        arr = np.load(p)  # (T, F)
        feats.append(arr)
    all_arr = np.concatenate(feats, axis=0)  # (N*T, F)
    mean = np.nan_to_num(np.nanmean(all_arr, axis=0), nan=0.0)
    std = np.nan_to_num(np.nanstd(all_arr, axis=0), nan=1.0)
    std = np.where(std < 1e-6, 1.0, std)  # avoid tiny std
    return mean.astype(np.float32), std.astype(np.float32)


def class_counts(files: List[Path]) -> Dict[str, int]:
    cnt: DefaultDict[str, int] = defaultdict(int)
    for p in files:
        cnt[p.parent.name] += 1
    return dict(cnt)


# -------- dataset --------
class SequenceDataset(Dataset):
    def __init__(
        self,
        files: List[Path],
        label_to_idx: Dict[str, int],
        mean: Optional[np.ndarray] = None,
        std: Optional[np.ndarray] = None,
    ):
        self.files = files
        self.label_to_idx = label_to_idx
        self.mean = mean
        self.std = std

    def __len__(self):
        return len(self.files)

    def __getitem__(self, idx):
        path = self.files[idx]
        x = np.load(path).astype(np.float32)  # (T, F)
        x = np.nan_to_num(x, nan=0.0, posinf=0.0, neginf=0.0)
        if self.mean is not None and self.std is not None:
            x = (x - self.mean) / (self.std + 1e-6)
            x = np.nan_to_num(x, nan=0.0, posinf=0.0, neginf=0.0)
        y = self.label_to_idx[path.parent.name]
        return torch.from_numpy(x), torch.tensor(y, dtype=torch.long)


# -------- training / evaluation --------
def evaluate(
    model, loader, device, criterion
) -> Tuple[float, float, np.ndarray, np.ndarray]:
    """
    Returns: (val_loss, val_acc, y_true_np, y_pred_np)
    """
    model.eval()
    vtotal, vcorrect, vloss_sum = 0, 0, 0.0
    y_true, y_pred = [], []
    with torch.no_grad():
        for xb, yb in loader:
            xb = xb.to(device)  # (B, T, F)
            yb = yb.to(device)  # (B,)
            logits = model(xb)  # (B, C)
            vloss = criterion(logits, yb)
            vloss_sum += float(vloss.item()) * xb.size(0)

            pred = logits.argmax(dim=1)
            vcorrect += int((pred == yb).sum().item())
            vtotal += xb.size(0)

            y_true.append(yb.cpu().numpy())
            y_pred.append(pred.cpu().numpy())

    val_loss = vloss_sum / max(vtotal, 1)
    val_acc = vcorrect / max(vtotal, 1)
    y_true_np = (
        np.concatenate(y_true, axis=0) if y_true else np.array([], dtype=np.int64)
    )
    y_pred_np = (
        np.concatenate(y_pred, axis=0) if y_pred else np.array([], dtype=np.int64)
    )
    return val_loss, val_acc, y_true_np, y_pred_np


def confusion_matrix(
    y_true: np.ndarray, y_pred: np.ndarray, num_classes: int
) -> np.ndarray:
    cm = np.zeros((num_classes, num_classes), dtype=np.int32)
    for t, p in zip(y_true, y_pred):
        cm[t, p] += 1
    return cm


def train_main():
    set_all_seeds()

    files, label_to_idx = discover_files()

    # Enforce expected temporal length and infer feature dim
    files, F = filter_by_shape(files, expected_T=SEQ_LEN)
    assert files, f"No sequences with T={SEQ_LEN} found. Did you change SEQ_LEN?"
    assert F is not None, "Could not infer feature dimension F."
    print(
        f"Discovered {len(files)} sequences across {len(label_to_idx)} classes. Feature dim F={F}."
    )

    # Stratified split
    train_files, val_files = stratified_split(files)
    print("Train counts:", class_counts(train_files))
    print("Val counts  :", class_counts(val_files))
    assert len(val_files) > 0, (
        "Validation split is empty. Add more data or lower MIN_VAL_PER_CLASS."
    )

    # Normalize on TRAIN only
    mean, std = compute_norm_stats(train_files)

    # Datasets / loaders
    train_ds = SequenceDataset(train_files, label_to_idx, mean, std)
    val_ds = SequenceDataset(val_files, label_to_idx, mean, std)

    batch_size = min(BATCH_MAX, max(1, len(train_ds)))  # safe for tiny sets
    train_loader = DataLoader(
        train_ds, batch_size=batch_size, shuffle=True, num_workers=0
    )
    val_loader = DataLoader(val_ds, batch_size=batch_size, shuffle=False, num_workers=0)

    # Model
    cfg = ModelConfig(in_dim=F, num_classes=len(label_to_idx))
    model = TemporalNet(cfg)
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    model.to(device)

    # Optimizer / loss
    optim = torch.optim.AdamW(model.parameters(), lr=LR, weight_decay=WEIGHT_DECAY)

    # Class-weighted CE to reduce imbalance
    counts = class_counts(train_files)
    weights = np.array(
        [
            1.0 / max(1, counts.get(cls, 1))
            for cls, _ in sorted(label_to_idx.items(), key=lambda x: x[1])
        ],
        dtype=np.float32,
    )
    weights = weights / weights.sum() * len(weights)  # roughly normalize
    class_weights = torch.tensor(weights, dtype=torch.float32, device=device)
    criterion = torch.nn.CrossEntropyLoss(weight=class_weights)

    # Training loop with early stopping on val_loss
    best_val_loss = float("inf")
    best_epoch = 0

    for epoch in range(1, EPOCHS + 1):
        # ---- train ----
        model.train()
        total, correct, loss_sum = 0, 0, 0.0
        for xb, yb in train_loader:
            xb = xb.to(device)  # (B, T, F)
            yb = yb.to(device)  # (B,)
            optim.zero_grad()
            logits = model(xb)  # (B, C)
            loss = criterion(logits, yb)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            optim.step()

            loss_sum += float(loss.item()) * xb.size(0)
            pred = logits.argmax(dim=1)
            correct += int((pred == yb).sum().item())
            total += xb.size(0)

        train_acc = correct / max(total, 1)
        train_loss = loss_sum / max(total, 1)

        # ---- val ----
        val_loss, val_acc, y_true_np, y_pred_np = evaluate(
            model, val_loader, device, criterion
        )

        print(
            f"Epoch {epoch:02d} | train_loss={train_loss:.4f} acc={train_acc:.3f} | "
            f"val_loss={val_loss:.4f} acc={val_acc:.3f}"
        )

        # Save best on val_loss
        if (val_loss + 1e-6) < best_val_loss:
            best_val_loss = val_loss
            best_epoch = epoch
            payload_cfg = getattr(cfg, "__dict__", cfg)
            payload = {
                "state_dict": model.state_dict(),
                "cfg": payload_cfg,
                "label_to_idx": label_to_idx,
                "mean": mean.tolist(),
                "std": std.tolist(),
                "seq_len": SEQ_LEN,
            }
            torch.save(payload, CKPT_PATH)
            with open(LABELS_JSON, "w") as f:
                json.dump(label_to_idx, f, indent=2)
            with open(NORM_JSON, "w") as f:
                json.dump({"mean": payload["mean"], "std": payload["std"]}, f, indent=2)
            print(f"Saved best model → {CKPT_PATH}")

        # Early stopping
        if epoch - best_epoch >= PATIENCE:
            print(
                f"No val_loss improvement for {PATIENCE} epochs. Stopping early at epoch {epoch}."
            )
            break

    # Final quick report on current val split
    _, _, y_true_np, y_pred_np = evaluate(model, val_loader, device, criterion)
    if y_true_np.size > 0:
        cm = confusion_matrix(y_true_np, y_pred_np, num_classes=len(label_to_idx))
        print("Confusion matrix (rows=true, cols=pred):")
        print(cm)


if __name__ == "__main__":
    train_main()
