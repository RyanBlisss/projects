# ===============================
# file: exercise_identifier.py
# Live CV2 app using exercise_model.pth to classify motions AND count reps
# via JSON-configured angle rules (rep_rules.json).
# Adds:
#   - Stickman skeleton
#   - Angle drawn at the relevant joint
#   - Right-side "Reps: N" overlay (mirrors the prediction placement)
# - Black-frame recovery
# - Gradual smoothing ramp for class probabilities
# - Time/dwell-based rep counter with cooldown
# - NEW: Rep backfill over the last N seconds when detection becomes confident or switches
# ===============================
from __future__ import annotations
import argparse
import time
from collections import deque
from pathlib import Path
from typing import Deque, Dict, Optional, Tuple, List

import numpy as np
import cv2
import torch
import torch.nn.functional as F
import mediapipe as mp
import json
import math
from dataclasses import dataclass

# -----------------------------------------------------------------------------
# Model imports (user-provided modules)
# -----------------------------------------------------------------------------
from exercise_model import TemporalNet, ModelConfig
from features import extract_pose_features_world


# -----------------------------------------------------------------------------
# Utility
# -----------------------------------------------------------------------------
def put_text(img, text, y, scale=0.7, thickness=2):
    cv2.putText(
        img, text, (20, y), cv2.FONT_HERSHEY_SIMPLEX, scale, (255, 255, 255), thickness
    )


def draw_prob_bars(
    frame,
    probs: np.ndarray,
    idx_to_label: Dict[int, str],
    x0=20,
    y0=130,
    w=260,
    h=18,
    gap=8,
):
    order = np.argsort(-probs)
    y = y0
    for i in order:
        label = idx_to_label.get(int(i), str(i))
        p = float(probs[i])
        bar_w = int(w * p)
        cv2.rectangle(frame, (x0, y), (x0 + w, y + h), (80, 80, 80), 1)
        cv2.rectangle(frame, (x0, y), (x0 + bar_w, y + h), (200, 200, 200), -1)
        txt = f"{label}: {p * 100:.1f}%"
        cv2.putText(
            frame,
            txt,
            (x0 + w + 12, y + h - 4),
            cv2.FONT_HERSHEY_SIMPLEX,
            0.55,
            (255, 255, 255),
            1,
        )
        y += h + gap


def open_camera(
    index: int | str, backend: str = "auto", width: int = 1280, height: int = 720
):
    def attempt(idx, use_avf: bool):
        cap = (
            cv2.VideoCapture(idx, cv2.CAP_AVFOUNDATION)
            if use_avf
            else cv2.VideoCapture(idx)
        )
        if not cap.isOpened():
            cap.release()
            return None
        cap.set(cv2.CAP_PROP_CONVERT_RGB, 1)
        cap.set(cv2.CAP_PROP_FRAME_WIDTH, width)
        cap.set(cv2.CAP_PROP_FRAME_HEIGHT, height)
        for _ in range(10):
            ok, frm = cap.read()
            if ok and frm is not None and frm.size and frm.mean() > 2.0:
                return cap
            time.sleep(0.05)
        cap.release()
        return None

    # allow str path or int index
    try:
        cam_idx = int(index)
    except (TypeError, ValueError):
        cam_idx = index

    if backend == "auto":
        for use_avf in (True, False):
            cap = attempt(cam_idx, use_avf)
            if cap:
                print(
                    f"[camera] Using idx={index} backend={'AVF' if use_avf else 'DEFAULT'}"
                )
                return cap
    elif backend == "avf":
        cap = attempt(cam_idx, True)
        if cap:
            print(f"[camera] Using idx={index} backend=AVF")
            return cap
    else:
        cap = attempt(cam_idx, False)
        if cap:
            print(f"[camera] Using idx={index} backend=DEFAULT")
            return cap
    raise RuntimeError(
        "No frames from camera. Try different --cam / --backend (phone unlocked?)."
    )


def load_checkpoint(ckpt_path: Path):
    ckpt = torch.load(ckpt_path, map_location="cpu")
    cfg_dict = ckpt["cfg"]
    if isinstance(cfg_dict, dict):
        cfg = ModelConfig(
            **{
                k: cfg_dict[k]
                for k in ModelConfig.__annotations__.keys()
                if k in cfg_dict
            }
        )
    else:
        cfg = ModelConfig(**getattr(cfg_dict, "__dict__", cfg_dict))

    label_to_idx: Dict[str, int] = ckpt["label_to_idx"]
    idx_to_label = {i: lbl for lbl, i in label_to_idx.items()}
    mean = np.asarray(ckpt["mean"], dtype=np.float32)
    std = np.asarray(ckpt["std"], dtype=np.float32)
    seq_len = int(ckpt.get("seq_len", 10))

    model = TemporalNet(cfg)
    model.load_state_dict(ckpt["state_dict"])
    model.eval()
    return model, mean, std, seq_len, idx_to_label


# -----------------------------------------------------------------------------
# Drawing helpers (stickman + angle on joint)
# -----------------------------------------------------------------------------
mp_drawing = mp.solutions.drawing_utils
mp_pose = mp.solutions.pose

LANDMARK_SPEC = mp_drawing.DrawingSpec(thickness=2, circle_radius=2)
CONNECTION_SPEC = mp_drawing.DrawingSpec(thickness=2)


def _lm_px(lm, w: int, h: int):
    return int(lm.x * w), int(lm.y * h)


def draw_stickman(frame, results):
    if results is None or results.pose_landmarks is None:
        return
    mp_drawing.draw_landmarks(
        frame,
        results.pose_landmarks,
        mp_pose.POSE_CONNECTIONS,
        landmark_drawing_spec=LANDMARK_SPEC,
        connection_drawing_spec=CONNECTION_SPEC,
    )


def draw_angle_triplet(frame, results, triplet, angle_value: float):
    if results is None or results.pose_landmarks is None:
        return
    h, w = frame.shape[:2]
    lms = results.pose_landmarks.landmark
    a_idx, b_idx, c_idx = triplet
    A = lms[a_idx]
    B = lms[b_idx]
    C = lms[c_idx]
    ax, ay = _lm_px(A, w, h)
    bx, by = _lm_px(B, w, h)
    cx, cy = _lm_px(C, w, h)
    cv2.circle(frame, (ax, ay), 6, (0, 255, 255), -1)
    cv2.circle(frame, (bx, by), 7, (0, 200, 0), -1)
    cv2.circle(frame, (cx, cy), 6, (0, 255, 255), -1)
    cv2.line(frame, (ax, ay), (bx, by), (255, 255, 255), 2)
    cv2.line(frame, (cx, cy), (bx, by), (255, 255, 255), 2)
    txt = f"{angle_value:.1f}°"
    cv2.putText(
        frame, txt, (bx + 10, by - 10), cv2.FONT_HERSHEY_SIMPLEX, 0.7, (50, 255, 50), 2
    )


# -----------------------------------------------------------------------------
# JSON Rep Rules + Angle helpers
# -----------------------------------------------------------------------------
LM = mp.solutions.pose.PoseLandmark


@dataclass
class RepRule:
    angle_key: str
    low_state_max: float
    high_state_min: float
    min_time_in_state_sec: float
    cooldown_sec: float
    count_edge: str
    min_angle: float
    max_angle: float


def load_rep_rules(path: Path) -> Dict[str, RepRule]:
    data = json.loads(Path(path).read_text())
    rules: Dict[str, RepRule] = {}
    for k, v in data.items():
        rules[k.lower().replace(" ", "_")] = RepRule(
            angle_key=v["angle_key"],
            low_state_max=float(v["low_state_max"]),
            high_state_min=float(v["high_state_min"]),
            min_time_in_state_sec=float(v.get("min_time_in_state_sec", 0.12)),
            cooldown_sec=float(v.get("cooldown_sec", 0.20)),
            count_edge=str(v.get("count_edge", "low_to_high")),
            min_angle=float(v.get("min_angle", 0.0)),
            max_angle=float(v.get("max_angle", 180.0)),
        )
    return rules


def _angle_between(a: np.ndarray, b: np.ndarray, c: np.ndarray) -> float:
    v1 = a - b
    v2 = c - b
    v1 = v1 / (np.linalg.norm(v1) + 1e-9)
    v2 = v2 / (np.linalg.norm(v2) + 1e-9)
    dot = float(np.clip(np.dot(v1, v2), -1.0, 1.0))
    return math.degrees(math.acos(dot))


def _lm_vec(lm) -> np.ndarray:
    return np.array([lm.x, lm.y, lm.z], dtype=np.float32)


# ---- Added: 2D/3D vector helpers for angle computation ----
def _lm_vec_image2d(lm) -> np.ndarray:
    # 2D image-plane vector (what you see on screen)
    return np.array([lm.x, lm.y], dtype=np.float32)


def _lm_vec_world3d(lm) -> np.ndarray:
    # 3D metric space (meters) from pose_world_landmarks
    return np.array([lm.x, lm.y, lm.z], dtype=np.float32)


def _angle_between_vecs(u: np.ndarray, v: np.ndarray) -> float:
    u = u / (np.linalg.norm(u) + 1e-9)
    v = v / (np.linalg.norm(v) + 1e-9)
    dot = float(np.clip(np.dot(u, v), -1.0, 1.0))
    return math.degrees(math.acos(dot))


def _triplet_for_key(angle_key: str) -> Optional[Tuple[int, int, int]]:
    key = angle_key.strip().lower()
    if not ("_left" in key or "_right" in key):
        key += "_right"
    joint, side = key.rsplit("_", 1)
    is_left = side == "left"

    SH = LM.LEFT_SHOULDER if is_left else LM.RIGHT_SHOULDER
    EL = LM.LEFT_ELBOW if is_left else LM.RIGHT_ELBOW
    WR = LM.LEFT_WRIST if is_left else LM.RIGHT_WRIST
    HP = LM.LEFT_HIP if is_left else LM.RIGHT_HIP
    KN = LM.LEFT_KNEE if is_left else LM.RIGHT_KNEE
    AN = LM.LEFT_ANKLE if is_left else LM.RIGHT_ANKLE
    FT = LM.LEFT_FOOT_INDEX if is_left else LM.RIGHT_FOOT_INDEX

    if joint == "elbow":
        return (SH.value, EL.value, WR.value)
    if joint == "knee":
        return (HP.value, KN.value, AN.value)
    if joint == "shoulder":
        return (EL.value, SH.value, HP.value)
    if joint == "hip":
        return (SH.value, HP.value, KN.value)
    if joint == "ankle":
        return (KN.value, AN.value, FT.value)
    return None


def get_joint_angle(results, angle_key: str, space: str = "image2d") -> Optional[float]:
    """
    Returns the interior angle at the middle joint (B) between segments BA and BC.
    space: "image2d" uses results.pose_landmarks (x,y) -> matches what you see.
           "world3d" uses results.pose_world_landmarks (x,y,z) -> metric space.
    """
    if results is None:
        return None
    triplet = _triplet_for_key(angle_key)
    if triplet is None:
        return None
    a_idx, b_idx, c_idx = triplet

    if (
        space == "world3d"
        and getattr(results, "pose_world_landmarks", None) is not None
    ):
        lms = results.pose_world_landmarks.landmark
        A = _lm_vec_world3d(lms[a_idx])
        B = _lm_vec_world3d(lms[b_idx])
        C = _lm_vec_world3d(lms[c_idx])
    else:
        if results.pose_landmarks is None:
            return None
        lms = results.pose_landmarks.landmark
        A = _lm_vec_image2d(lms[a_idx])
        B = _lm_vec_image2d(lms[b_idx])
        C = _lm_vec_image2d(lms[c_idx])

    # angle at B between BA and BC
    BA = A - B
    BC = C - B
    return _angle_between_vecs(BA, BC)


# --- predefined angle sets to compute each frame ---
DEFAULT_ANGLE_KEYS = [
    "shoulder_left",
    "shoulder_right",
    "elbow_left",
    "elbow_right",
    "hip_left",
    "hip_right",
    "knee_left",
    "knee_right",
]


def compute_angles_for_keys(results, keys=None, space: str = "image2d"):
    """Return dict: key -> (angle, triplet) for provided angle keys."""
    if keys is None:
        keys = DEFAULT_ANGLE_KEYS
    out: Dict[str, Tuple[float, Tuple[int, int, int]]] = {}
    if results is None or results.pose_landmarks is None:
        return out
    for key in keys:
        trip = _triplet_for_key(key)
        if not trip:
            continue
        ang = get_joint_angle(results, key, space=space)
        if ang is None or not np.isfinite(ang):
            continue
        out[key] = (float(ang), trip)
    return out


def _put_text_with_bg(
    frame, text, org, scale=0.55, color=(255, 255, 255), thickness=1, bg=(0, 0, 0)
):
    (tw, th), bl = cv2.getTextSize(text, cv2.FONT_HERSHEY_SIMPLEX, scale, thickness)
    x, y = org
    pad = 3
    cv2.rectangle(
        frame, (x - pad, y - th - pad), (x + tw + pad, y + pad), bg, cv2.FILLED
    )
    cv2.putText(
        frame,
        text,
        (x, y),
        cv2.FONT_HERSHEY_SIMPLEX,
        scale,
        color,
        thickness,
        cv2.LINE_AA,
    )


def draw_angles_overlay(
    frame,
    results,
    angles: Dict[str, Tuple[float, Tuple[int, int, int]]],
    highlight_key: Optional[str] = None,
):
    """Draw angle numbers at joint 'B' for each triplet. Highlight the active rule angle."""
    if results is None or results.pose_landmarks is None:
        return
    h, w = frame.shape[:2]
    lms = results.pose_landmarks.landmark

    for key, (angle, triplet) in angles.items():
        a_idx, b_idx, c_idx = triplet
        bx = int(lms[b_idx].x * w)
        by = int(lms[b_idx].y * h)
        text = f"{angle:.0f}°"

        # Highlight the one used by the rep rule (if any)
        if highlight_key and key == highlight_key:
            # small target circle + brighter text
            cv2.circle(frame, (bx, by), 7, (60, 255, 60), -1)
            _put_text_with_bg(
                frame,
                text,
                (bx + 10, by - 8),
                scale=0.65,
                color=(255, 255, 255),
                bg=(30, 60, 30),
            )
        else:
            _put_text_with_bg(
                frame,
                text,
                (bx + 8, by - 6),
                scale=0.55,
                color=(230, 230, 230),
                bg=(30, 30, 30),
            )


# -----------------------------------------------------------------------------
# Time-based Rep Counter
# -----------------------------------------------------------------------------
class RepCounterSM:
    def __init__(self, rule: RepRule):
        self.rule = rule
        self.state: Optional[str] = None
        self.pending_state: Optional[str] = None
        self.pending_since: float = 0.0
        self.last_count_time: float = 0.0
        self.reps: int = 0

    def _classify(self, angle: float) -> Optional[str]:
        if angle <= self.rule.low_state_max:
            return "LOW"
        if angle >= self.rule.high_state_min:
            return "HIGH"
        return None

    def update(self, angle: float, now_t: float) -> None:
        cls = self._classify(angle)
        if cls is None:
            self.pending_state = None
            return
        if self.pending_state != cls:
            self.pending_state = cls
            self.pending_since = now_t
            return
        if (now_t - self.pending_since) < self.rule.min_time_in_state_sec:
            return
        if self.state != cls:
            if (
                self.state == "LOW"
                and cls == "HIGH"
                and self.rule.count_edge == "low_to_high"
            ):
                if now_t - self.last_count_time >= self.rule.cooldown_sec:
                    self.reps += 1
                    self.last_count_time = now_t
            elif (
                self.state == "HIGH"
                and cls == "LOW"
                and self.rule.count_edge == "high_to_low"
            ):
                if now_t - self.last_count_time >= self.rule.cooldown_sec:
                    self.reps += 1
                    self.last_count_time = now_t
            self.state = cls

    def hud_state(self) -> str:
        return self.state or "-"


# -----------------------------------------------------------------------------
# Main
# -----------------------------------------------------------------------------
def main():
    parser = argparse.ArgumentParser(
        description="Exercise identifier + JSON rep counter"
    )
    parser.add_argument(
        "--ckpt", type=str, default="exercise_model.pth", help="Path to checkpoint .pth"
    )
    parser.add_argument(
        "--cam", type=str, default="0", help="Camera index or path to video"
    )
    parser.add_argument(
        "--interval", type=float, default=0.5, help="Seconds between feature samples"
    )
    parser.add_argument(
        "--smooth", type=int, default=8, help="TARGET smoothing window (final maxlen)"
    )
    parser.add_argument(
        "--smooth_init", type=int, default=5, help="Starting smoothing window"
    )
    parser.add_argument(
        "--smooth_ramp_every",
        type=int,
        default=1,
        help="Increase/decrease smoothing by 1 every N predictions",
    )
    parser.add_argument(
        "--conf", type=float, default=0.8, help="Min confidence to drive rep counter"
    )
    parser.add_argument(
        "--backend",
        choices=["auto", "avf", "default"],
        default="auto",
        help="Camera backend",
    )
    parser.add_argument(
        "--black_thr",
        type=float,
        default=2.0,
        help="Mean pixel threshold for a black frame",
    )
    parser.add_argument(
        "--black_recover",
        type=int,
        default=12,
        help="Black frames before reopening camera",
    )
    parser.add_argument(
        "--rep_cfg",
        type=str,
        default="rep_rules.json",
        help="Path to JSON with per-exercise rep rules",
    )
    parser.add_argument(
        "--rep_on", action="store_true", help="Enable rep counter overlay"
    )
    # --- Added: angle space toggle (2D image-plane by default) ---
    parser.add_argument(
        "--angle_space",
        choices=["image2d", "world3d"],
        default="image2d",
        help="Compute angles in 2D image space (x,y) or 3D world space (pose_world_landmarks).",
    )
    # existing CLI for angles overlay
    parser.add_argument(
        "--angles_overlay",
        choices=["off", "rule_only", "all"],
        default="all",
        help="Show angles at joints: off | only the rule joint | all common joints",
    )
    # --- NEW: how far back to backfill reps on detection start/switch ---
    parser.add_argument(
        "--backfill_sec",
        type=float,
        default=2.0,
        help="When detection becomes confident or switches, replay this many seconds of the angle history through the counter.",
    )

    args = parser.parse_args()

    black_count = 0
    current_backend = args.backend

    # Load model + stats
    model, mean, std, seq_len, idx_to_label = load_checkpoint(Path(args.ckpt))
    Fdim = mean.shape[0]
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    model.to(device)
    print(
        f"Loaded {args.ckpt}: seq_len={seq_len}, F={Fdim}, classes={len(idx_to_label)}"
    )

    # Load rep rules
    rep_rules: Dict[str, RepRule] = {}
    rep_counters: Dict[str, RepCounterSM] = {}
    if args.rep_on:
        try:
            rep_rules = load_rep_rules(Path(args.rep_cfg))
            for ex_name, rule in rep_rules.items():
                rep_counters[ex_name] = RepCounterSM(rule)
            print(f"[rep] Loaded rules for: {', '.join(rep_rules.keys())}")
        except Exception as e:
            print(f"[rep] Failed to load rep config: {e}")
            args.rep_on = False

    # --- NEW: per-angle_key rolling history for backfill (timestamp, angle) ---
    # Keep ~10 seconds worth by default (enough cushion over --backfill_sec)
    MAX_HISTORY_SECONDS = max(10.0, args.backfill_sec * 2.0)
    # capacity heuristic assuming up to ~60 FPS:
    MAX_HISTORY_CAP = int(MAX_HISTORY_SECONDS * 60)
    angles_hist: Dict[str, Deque[Tuple[float, float]]] = {}
    rule_angle_keys: List[str] = []
    if args.rep_on and rep_rules:
        rule_angle_keys = list(
            {r.angle_key.strip().lower() for r in rep_rules.values()}
        )
        angles_hist = {k: deque(maxlen=MAX_HISTORY_CAP) for k in rule_angle_keys}

    # Helper: backfill last N seconds into the counter of a given exercise
    def backfill_for_exercise(ex_key: str, now_t: float):
        if ex_key not in rep_rules or ex_key not in rep_counters:
            return
        rule = rep_rules[ex_key]
        key = rule.angle_key.strip().lower()
        hist = angles_hist.get(key)
        if not hist:
            return
        # select time window
        t_min = now_t - float(args.backfill_sec)
        # Replay past samples in chronological order
        # Clamp to rule.min/max so thresholds behave identically to live path
        samples = [item for item in hist if item[0] >= t_min]
        if not samples:
            return
        rc = rep_counters[ex_key]
        # IMPORTANT: we only replay history up to now_t (no future)
        for t_s, ang in samples:
            if t_s > now_t:
                break
            ang_clamped = max(rule.min_angle, min(rule.max_angle, float(ang)))
            rc.update(ang_clamped, t_s)
        # After backfill the HUD "last_reps_display" will be refreshed below from rc.reps

    # Camera + MediaPipe
    cap = open_camera(args.cam, args.backend)
    mp_holistic = mp.solutions.holistic

    feat_buf: Deque[np.ndarray] = deque(maxlen=seq_len)
    last_sample_t = 0.0

    # Smoothing ramp
    smooth_target = max(1, int(args.smooth))
    smooth_current = max(1, int(args.smooth_init))
    ramp_every = (
        0 if smooth_current == smooth_target else max(1, int(args.smooth_ramp_every))
    )
    prob_hist: Deque[np.ndarray] = deque(maxlen=smooth_current)
    ramp_step_counter = 0

    # Persisted display values
    last_reps_display = 0

    # --- NEW: track last confident exercise key to detect transitions ---
    prev_conf_ok: bool = False
    prev_ex_key: Optional[str] = None

    def set_smooth_len(new_len: int):
        nonlocal prob_hist, smooth_current
        new_len = int(max(1, new_len))
        if new_len == prob_hist.maxlen:
            return
        data = list(prob_hist)[-new_len:]
        prob_hist = deque(data, maxlen=new_len)
        smooth_current = new_len
        print(f"[Smooth] window → {smooth_current}")

    with mp_holistic.Holistic(
        model_complexity=1,
        refine_face_landmarks=False,
        min_detection_confidence=0.5,
        min_tracking_confidence=0.5,
    ) as holistic:
        while True:
            ok, frame = cap.read()
            if not ok or frame is None:
                black_count += 1
            else:
                black_count = (
                    black_count + 1 if float(frame.mean()) <= args.black_thr else 0
                )

            if black_count >= args.black_recover:
                try:
                    cap.release()
                except:
                    pass
                if current_backend != "auto":
                    current_backend = "default" if current_backend == "avf" else "avf"
                    print(
                        f"[camera] Black frames → switching backend to {current_backend}"
                    )
                cap = open_camera(args.cam, current_backend)
                feat_buf.clear()
                prob_hist.clear()
                black_count = 0
                # NOTE: do not clear rep counters or history on camera reopen
                continue

            rgb = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
            results = holistic.process(rgb)

            # Draw stickman
            draw_stickman(frame, results)

            # --- compute & draw angles (global overlay) ---
            highlight_key_for_frame = None
            angles_all = {}
            if args.angles_overlay in ("all", "rule_only"):
                if args.angles_overlay == "all":
                    angles_all = compute_angles_for_keys(
                        results, DEFAULT_ANGLE_KEYS, space=args.angle_space
                    )
                    draw_angles_overlay(frame, results, angles_all, highlight_key=None)

            # ---- UI ----
            y = 30
            put_text(
                frame,
                f"Buffer: {len(feat_buf)}/{seq_len} | sample every {args.interval:.2f}s",
                y,
            )
            y += 30

            # fix reference baselines for right-hand boxes
            right_y_pred = y
            right_y_reps = y + 100

            # Right-hand background boxes
            cv2.rectangle(
                frame,
                (int(frame.shape[1] - 190), int(right_y_pred) - 30),
                (
                    int(frame.shape[1] - 170) + 1000,
                    int(right_y_pred)
                    + 20
                    + cv2.getTextSize("Pred", cv2.FONT_HERSHEY_SIMPLEX, 0.85, 2)[0][1],
                ),
                (0, 0, 0),
                cv2.FILLED,
            )
            cv2.rectangle(
                frame,
                (int(frame.shape[1] - 190), int(right_y_reps) - 30),
                (
                    int(frame.shape[1] - 170) + 1000,
                    int(right_y_reps)
                    + 20
                    + cv2.getTextSize("Reps", cv2.FONT_HERSHEY_SIMPLEX, 0.85, 2)[0][1],
                ),
                (0, 0, 0),
                cv2.FILLED,
            )

            # Always collect angle history for all rule angle_keys (so we can backfill later)
            now_t = time.time()
            if args.rep_on and rule_angle_keys:
                for k in rule_angle_keys:
                    ang_hist_val = get_joint_angle(results, k, space=args.angle_space)
                    if ang_hist_val is not None and np.isfinite(ang_hist_val):
                        angles_hist[k].append((now_t, float(ang_hist_val)))
                # prune old by timestamp (in case FPS is very low/high)
                cutoff = now_t - MAX_HISTORY_SECONDS
                for k, dq in angles_hist.items():
                    while dq and dq[0][0] < cutoff:
                        dq.popleft()

            # Sampling for classifier (unchanged)
            if now_t - last_sample_t >= args.interval:
                last_sample_t = now_t
                feat = extract_pose_features_world(results)
                if feat is not None:
                    feat = np.nan_to_num(feat, nan=0.0, posinf=0.0, neginf=0.0).astype(
                        np.float32
                    )
                    if feat.shape[0] == Fdim:
                        feat = (feat - mean) / (std + 1e-6)
                        feat = np.nan_to_num(feat, nan=0.0, posinf=0.0, neginf=0.0)
                        feat_buf.append(feat)

            pred_label = "-"
            conf = 0.0
            current_angle = None
            current_state = None
            current_reps = None
            ex_key = None
            conf_ok_now = False

            # Predictions once buffer full
            if len(feat_buf) == seq_len:
                x = np.stack(list(feat_buf), axis=0)
                xt = torch.from_numpy(x).unsqueeze(0).to(device)
                with torch.no_grad():
                    logits = model(xt)
                    probs = F.softmax(logits, dim=1).cpu().numpy()[0]

                # smoothing
                prob_hist.append(probs.copy())
                avg_probs = np.mean(np.stack(prob_hist, axis=0), axis=0)

                # ramp smoothing gradually
                if ramp_every > 0 and smooth_current != smooth_target:
                    ramp_step_counter += 30
                    if ramp_step_counter % ramp_every == 0:
                        delta = 1 if smooth_target > smooth_current else -1
                        set_smooth_len(smooth_current + delta)

                top_idx = int(np.argmax(avg_probs))
                conf = float(avg_probs[top_idx])
                pred_label = idx_to_label.get(top_idx, str(top_idx))
                conf_ok_now = conf >= args.conf

                draw_prob_bars(frame, avg_probs, idx_to_label)

                # --- NEW: when we become confident or switch exercises, backfill ---
                if args.rep_on and conf_ok_now:
                    ex_key = pred_label.strip().lower().replace(" ", "_")

                    # Detect transition: (not confident before) -> confident now, OR changed exercise
                    transitioned = (not prev_conf_ok and conf_ok_now) or (
                        prev_conf_ok and (prev_ex_key != ex_key)
                    )
                    if transitioned and ex_key in rep_rules:
                        # Replay last args.backfill_sec of the angle history for this exercise
                        backfill_for_exercise(ex_key, now_t)

                    # Live rep integration (same as before)
                    if ex_key in rep_rules:
                        rule = rep_rules[ex_key]
                        ang = get_joint_angle(
                            results, rule.angle_key, space=args.angle_space
                        )
                        if ang is not None and np.isfinite(ang):
                            ang = max(rule.min_angle, min(rule.max_angle, float(ang)))
                            if ex_key not in rep_counters:
                                rep_counters[ex_key] = RepCounterSM(rule)
                            rep_counters[ex_key].update(ang, now_t)
                            current_angle = ang
                            triplet = _triplet_for_key(rule.angle_key)
                            if triplet is not None:
                                draw_angle_triplet(
                                    frame, results, triplet, current_angle
                                )
                            current_state = rep_counters[ex_key].hud_state()
                            current_reps = rep_counters[ex_key].reps
                            last_reps_display = current_reps  # persist
                            # highlight the joint used by the rule
                            highlight_key_for_frame = rule.angle_key.strip().lower()
                            if args.angles_overlay in ("all", "rule_only"):
                                angles_rule = compute_angles_for_keys(
                                    results,
                                    [highlight_key_for_frame],
                                    space=args.angle_space,
                                )
                                draw_angles_overlay(
                                    frame,
                                    results,
                                    angles_rule,
                                    highlight_key=highlight_key_for_frame,
                                )

            # --- Right-side displays ---
            right_x = int(frame.shape[1] - 175)

            # Prediction (right)
            if conf_ok_now:
                cv2.putText(
                    frame,
                    pred_label,
                    (right_x, int(right_y_pred + 7)),
                    cv2.FONT_HERSHEY_SIMPLEX,
                    0.85,
                    (255, 255, 255),
                    2,
                    cv2.LINE_AA,
                )
            else:
                cv2.putText(
                    frame,
                    "(low conf)",
                    (right_x, int(right_y_pred + 7)),
                    cv2.FONT_HERSHEY_SIMPLEX,
                    0.85,
                    (180, 180, 180),
                    2,
                    cv2.LINE_AA,
                )

            # Reps (right) – always show last known
            reps_to_show = int(last_reps_display)
            cv2.putText(
                frame,
                f"Reps: {reps_to_show}",
                (right_x, int(right_y_reps + 7)),
                cv2.FONT_HERSHEY_SIMPLEX,
                0.85,
                (255, 255, 255),
                2,
                cv2.LINE_AA,
            )

            # Left HUD
            y += 30
            put_text(
                frame,
                f"Keys: q=quit, r=reset buffer  |  smoothing={prob_hist.maxlen}/{smooth_target}",
                y,
                scale=0.6,
            )
            y += 30

            if len(feat_buf) == seq_len:
                put_text(frame, "READY: streaming predictions", y, scale=0.7)
                y += 26
            else:
                put_text(
                    frame,
                    "Collecting… step back / improve lighting if stuck.",
                    y,
                    scale=0.6,
                )
                y += 26

            # Optional detailed HUD (angle/state) on left
            if (
                args.rep_on
                and (current_angle is not None)
                and (ex_key in rep_rules if ex_key else False)
            ):
                y += 26
                put_text(frame, f"Angle({ex_key}): {current_angle:.1f}°", y, scale=0.7)
                y += 22
                put_text(
                    frame,
                    f"State: {current_state}   Reps: {current_reps}",
                    y,
                    scale=0.7,
                )
                y += 22

            cv2.imshow(
                "Exercise Identifier (JSON Rep Rules + Reps Right Overlay)", frame
            )
            k = cv2.waitKey(1) & 0xFF
            if k == ord("q"):
                break
            if k == ord("r"):
                feat_buf.clear()
                prob_hist.clear()
                smooth_current = max(1, int(args.smooth_init))
                set_smooth_len(smooth_current)
                ramp_step_counter = 0
                last_reps_display = 0
                # soft reset of counters (keep rules)
                for rc in rep_counters.values():
                    if rc is not None:
                        rc.state = None
                        rc.pending_state = None
                        rc.pending_since = 0.0
                        rc.last_count_time = 0.0
                        rc.reps = 0
                # clear angle history too (so backfill doesn't use stale)
                for dq in angles_hist.values():
                    dq.clear()
                prev_conf_ok = False
                prev_ex_key = None

            # --- track for next iteration (AFTER handling frame) ---
            if args.rep_on:
                if conf_ok_now:
                    prev_ex_key = pred_label.strip().lower().replace(" ", "_")
                    prev_conf_ok = True
                else:
                    prev_conf_ok = False

    cap.release()
    cv2.destroyAllWindows()


if __name__ == "__main__":
    main()
