# ===============================
# file: collect_dataset.py
# Capture sequences (5s window, 10 frames) and save as .npy under data/<label>/
# ===============================
from __future__ import annotations
import time
from collections import deque
from pathlib import Path
from typing import Deque, Optional

import numpy as np
import cv2
import mediapipe as mp
from features import extract_pose_features_world

SEQ_LEN = 10
WINDOW_SEC = 5.0
SAMPLE_EVERY_SEC = WINDOW_SEC / SEQ_LEN  # 0.5s

LABELS = {
    "1": "bicep_curl",
    "2": "squat",
    "3": "lateral_raise",
    "4": "idle",
}
KEYCODES = {ord(k) for k in LABELS.keys()}  # here

OUT_DIR = Path("data")
OUT_DIR.mkdir(parents=True, exist_ok=True)


def _open_camera():
    # Prefer AVFoundation on macOS; gracefully fall back
    cap = cv2.VideoCapture(0, cv2.CAP_AVFOUNDATION)
    if not cap.isOpened():
        cap = cv2.VideoCapture(0)  # CAP_ANY fallback
    if not cap.isOpened():
        raise RuntimeError(
            "Could not open camera. Try a different index or grant permissions."
        )
    # Optional: set a friendly resolution
    cap.set(cv2.CAP_PROP_FRAME_WIDTH, 1280)
    cap.set(cv2.CAP_PROP_FRAME_HEIGHT, 720)
    return cap


def main_collect():
    mp_holistic = mp.solutions.holistic
    cap = _open_camera()

    current_label: Optional[str] = None
    buf: Deque[np.ndarray] = deque(maxlen=SEQ_LEN)
    last_sample_t = 0.0
    last_save_text = ""  # here: UI feedback
    feat_dim: Optional[int] = None  # here: ensure consistent feature size

    with mp_holistic.Holistic(
        model_complexity=1,
        refine_face_landmarks=False,
        min_detection_confidence=0.5,
        min_tracking_confidence=0.5,
    ) as holistic:
        while True:
            ok, frame = cap.read()
            if not ok:
                print("Failed to read from camera. Exiting.")
                break

            rgb = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
            results = holistic.process(rgb)

            now = time.time()
            if now - last_sample_t >= SAMPLE_EVERY_SEC:
                last_sample_t = now
                feat = extract_pose_features_world(results)
                if feat is not None:
                    # here: lock feature dimensionality on first good frame
                    if feat_dim is None:
                        feat_dim = int(feat.shape[0])
                    if feat.shape[0] == feat_dim:
                        buf.append(feat)
                    else:
                        # ignore inconsistent feature shape
                        pass

            # ------------ UI overlay ------------
            h, w = frame.shape[:2]
            y = 30

            def put(text, yoff, scale=0.7, thick=2):
                cv2.putText(
                    frame,
                    text,
                    (20, yoff),
                    cv2.FONT_HERSHEY_SIMPLEX,
                    scale,
                    (255, 255, 255),
                    thick,
                )

            put(
                f"Label: {current_label if current_label else '-'} | Saved to ./data/<label>/",
                y,
            )
            y += 30
            put(
                "Keys: 1=bicep_curl, 2=squat, 3=lateral_raise, 4=idle, s=save, r=reset, q=quit",
                y,
                0.6,
                2,
            )
            y += 30
            put(f"Window: {len(buf)}/{SEQ_LEN}", y, 0.6, 2)
            y += 30

            if len(buf) == SEQ_LEN:
                put("READY: press 's' to save sequence", y, 0.7, 2)
                y += 30
            if last_save_text:
                put(last_save_text, y, 0.6, 2)

            cv2.imshow("Collect Sequences", frame)

            k = cv2.waitKey(1) & 0xFF
            if k == ord("q"):
                break
            if k in KEYCODES:
                current_label = LABELS[chr(k)]
                print("Current label:", current_label)
            if k == ord("r"):
                buf.clear()
                last_save_text = "Buffer cleared."
                time.sleep(5)
            if k == ord("s") and current_label and len(buf) == SEQ_LEN:
                arr = np.stack(list(buf), axis=0)  # (T, F)
                class_dir = OUT_DIR / current_label
                class_dir.mkdir(parents=True, exist_ok=True)
                ts = int(time.time() * 1000)
                out_path = class_dir / f"seq_{ts}.npy"
                np.save(out_path, arr)
                print("Saved:", out_path)
                last_save_text = f"Saved: {out_path}"
                # optional beep (may or may not sound on all terminals)
                try:
                    print("\a", end="", flush=True)
                except Exception:
                    pass
                buf.clear()  # start fresh after save

    cap.release()
    cv2.destroyAllWindows()


if __name__ == "__main__":
    main_collect()
