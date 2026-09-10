# ===============================
# file: rep_counter.py
# Angle-only rep counter driven by per-exercise thresholds from JSON.
# Works with any source of angles (e.g., derived from MediaPipe).
# ===============================
from __future__ import annotations
from dataclasses import dataclass
from typing import Dict, Optional
import json
import math
import time
from collections import defaultdict


@dataclass
class ExerciseRule:
    # Which angle to watch and how to count
    angle_key: str  # e.g., "elbow_right"
    low_state_max: float  # deg; <= LOW
    high_state_min: float  # deg; >= HIGH
    # Hysteresis band is (low_state_max, high_state_min) → MID
    min_time_in_state_sec: float = 0.2  # require dwell time to accept a state
    cooldown_sec: float = 0.25  # min time between consecutive reps
    # Which polar edge to count on:
    #   "low_to_high" → count when we accept HIGH after previously being LOW
    #   "high_to_low" → count when we accept LOW  after previously being HIGH
    count_edge: str = "low_to_high"
    # Optional clamping
    min_angle: float = 0.0
    max_angle: float = 180.0


def _classify_angle_state(angle_deg: float, low_max: float, high_min: float) -> str:
    """
    Returns "LOW", "MID", or "HIGH" based on angle thresholds.
    - LOW:  angle <= low_max
    - HIGH: angle >= high_min
    - MID:  otherwise (hysteresis band)
    """
    if angle_deg <= low_max:
        return "LOW"
    if angle_deg >= high_min:
        return "HIGH"
    return "MID"


class RepCounter:
    """
    Angle-only rep counter.
    Call `update(exercise_name, angles_dict, t=None)` each step.
    angles_dict: {"elbow_right": 54.2, "knee_left": 92.0, ...}
    """

    def __init__(self, thresholds_json_path: str):
        self.rules: Dict[str, ExerciseRule] = self._load_rules(thresholds_json_path)

        # Per-exercise counters/state
        self.counts: Dict[str, int] = defaultdict(int)

        # Accepted (debounced) state machine
        self.accepted_state: Dict[str, str] = {}  # "LOW"/"MID"/"HIGH"
        self.accepted_enter_time: Dict[str, float] = {}  # when we accepted that state

        # Instantaneous (raw) state tracking for debounce
        self.inst_state: Dict[str, str] = {}  # last instantaneous state seen
        self.inst_enter_time: Dict[
            str, float
        ] = {}  # since when in that instantaneous state

        # Polar phase memory for rep edges (only LOW/HIGH, ignore MID)
        self.last_polar_state: Dict[str, Optional[str]] = defaultdict(lambda: None)

        # Cooldowns
        self.cooldown_until: Dict[str, float] = defaultdict(float)

    # ---------- Public API ----------

    def reset_counts(self, exercise: Optional[str] = None):
        if exercise is None:
            self.counts.clear()
            self.accepted_state.clear()
            self.accepted_enter_time.clear()
            self.inst_state.clear()
            self.inst_enter_time.clear()
            self.last_polar_state.clear()
            self.cooldown_until.clear()
        else:
            self.counts[exercise] = 0
            self.accepted_state.pop(exercise, None)
            self.accepted_enter_time.pop(exercise, None)
            self.inst_state.pop(exercise, None)
            self.inst_enter_time.pop(exercise, None)
            self.last_polar_state.pop(exercise, None)
            self.cooldown_until.pop(exercise, None)

    def get_counts(self) -> Dict[str, int]:
        return dict(self.counts)

    def get_state(self, exercise: str) -> Optional[str]:
        return self.accepted_state.get(exercise)

    def update(
        self, exercise: str, angles: Dict[str, float], t: Optional[float] = None
    ) -> int:
        """
        Update counter for one exercise using current angles.
        Returns the current total reps for that exercise.
        """
        if exercise not in self.rules:
            return self.counts.get(exercise, 0)

        rule = self.rules[exercise]
        t = time.time() if t is None else float(t)

        # Pull angle and clamp
        if rule.angle_key not in angles:
            # Missing required angle; keep state, no count
            return self.counts.get(exercise, 0)

        ang = float(angles[rule.angle_key])
        if math.isnan(ang) or math.isinf(ang):
            return self.counts.get(exercise, 0)
        ang = max(rule.min_angle, min(rule.max_angle, ang))

        # Instantaneous classification
        inst = _classify_angle_state(ang, rule.low_state_max, rule.high_state_min)

        # Update instantaneous dwell tracking (without resetting every frame)
        prev_inst = self.inst_state.get(exercise)
        if prev_inst != inst:
            # new instantaneous bucket → start timing it now
            self.inst_state[exercise] = inst
            self.inst_enter_time[exercise] = t
        else:
            # continuing in same instantaneous bucket → keep old enter time
            pass

        # Accepted (debounced) state update
        prev_acc = self.accepted_state.get(exercise)
        if prev_acc is None:
            # Initialize accepted state from current instantaneous (no count)
            self.accepted_state[exercise] = inst
            self.accepted_enter_time[exercise] = t
            # Initialize polar memory if LOW/HIGH
            if inst in ("LOW", "HIGH"):
                self.last_polar_state[exercise] = inst
            return self.counts.get(exercise, 0)

        # If instantaneous differs from accepted, check dwell time before accepting
        if inst != prev_acc:
            dwell = t - self.inst_enter_time.get(exercise, t)
            if dwell >= rule.min_time_in_state_sec:
                # Accept the switch
                self.accepted_state[exercise] = inst
                self.accepted_enter_time[exercise] = t

                # Polar edge detection (ignore MID→MID etc.)
                self._maybe_count_on_polar_edge(exercise, prev_acc, inst, t, rule)
        # else: staying in same accepted state → nothing more to do

        return self.counts.get(exercise, 0)

    # ---------- Internals ----------

    def _maybe_count_on_polar_edge(
        self,
        exercise: str,
        prev_acc: str,
        new_acc: str,
        t: float,
        rule: ExerciseRule,
    ):
        """
        Count only when we ACCEPT a polar state (LOW or HIGH),
        and the last accepted polar state was the opposite pole.
        Passing through MID is fine; we remember the last polar side.
        """
        if t < self.cooldown_until[exercise]:
            return

        # Only act on polar states
        new_polar = new_acc if new_acc in ("LOW", "HIGH") else None
        if new_polar is None:
            return

        last_polar = self.last_polar_state.get(exercise)

        if rule.count_edge == "low_to_high":
            if last_polar == "LOW" and new_polar == "HIGH":
                self.counts[exercise] += 1
                self.cooldown_until[exercise] = t + rule.cooldown_sec
        elif rule.count_edge == "high_to_low":
            if last_polar == "HIGH" and new_polar == "LOW":
                self.counts[exercise] += 1
                self.cooldown_until[exercise] = t + rule.cooldown_sec

        # Update last polar state after evaluating edge
        if new_polar is not None:
            self.last_polar_state[exercise] = new_polar

    def _load_rules(self, path: str) -> Dict[str, ExerciseRule]:
        with open(path, "r") as f:
            raw = json.load(f)

        rules: Dict[str, ExerciseRule] = {}
        for name, cfg in raw.items():
            try:
                rules[name] = ExerciseRule(
                    angle_key=str(cfg["angle_key"]),
                    low_state_max=float(cfg["low_state_max"]),
                    high_state_min=float(cfg["high_state_min"]),
                    min_time_in_state_sec=float(cfg.get("min_time_in_state_sec", 0.2)),
                    cooldown_sec=float(cfg.get("cooldown_sec", 0.25)),
                    count_edge=str(cfg.get("count_edge", "low_to_high")),
                    min_angle=float(cfg.get("min_angle", 0.0)),
                    max_angle=float(cfg.get("max_angle", 180.0)),
                )
            except Exception as e:
                raise ValueError(f"Invalid rule for '{name}': {e}")
        return rules
