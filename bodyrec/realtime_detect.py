# ===============================
# file: realtime_detect.py
# Run live classification with sliding 5s window (10 frames) and overlay prediction
# ===============================
from collections import deque
import time
import json

import numpy as np
import torch
import cv2
import mediapipe as mp

from exercise_model import TemporalNet, ModelConfig
from features import extract_pose_features_world

SEQ_LEN = 10
WINDOW_SEC = 5.0
SAMPLE_EVERY_SEC = WINDOW_SEC / SEQ_LEN


@torch.no_grad()
def load_model(path="exercise_model.pth"):
    blob = torch.load(path, map_location="cpu")
    cfg = ModelConfig(**blob["cfg"])
    model = TemporalNet(cfg)
    model.load_state_dict(blob["state_dict"])
    model.eval()
    mean = np.array(blob["mean"], dtype=np.float32)
    std = np.array(blob["std"], dtype=np.float32)
    label_to_idx = blob["label_to_idx"]
    idx_to_label = {v: k for k, v in label_to_idx.items()}
    return model, mean, std, idx_to_label


def overlay_text(img, lines, org=(20, 30)):
    x, y = org
    for i, line in enumerate(lines):
        cv2.putText(
            img,
            line,
            (x, y + i * 24),
            cv2.FONT_HERSHEY_SIMPLEX,
            0.7,
            (255, 255, 255),
            2,
        )


def main_live():
    model, mean, std, idx_to_label = load_model("exercise_model.pth")
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    model.to(device)

    mp_holistic = mp.solutions.holistic
    cap = cv2.VideoCapture(0, cv2.CAP_AVFOUNDATION)
    cap.set(cv2.CAP_PROP_FRAME_WIDTH, 1280)
    cap.set(cv2.CAP_PROP_FRAME_HEIGHT, 720)

    window = deque(maxlen=SEQ_LEN)
    last_sample_t = 0.0
    last_pred = None
    last_prob = 0.0

    with mp_holistic.Holistic(
        model_complexity=1,
        refine_face_landmarks=False,
        min_detection_confidence=0.5,
        min_tracking_confidence=0.5,
    ) as holistic:
        while True:
            ok, frame = cap.read()
            if not ok:
                break

            rgb = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
            results = holistic.process(rgb)

            now = time.time()
            if now - last_sample_t >= SAMPLE_EVERY_SEC:
                last_sample_t = now
                feat = extract_pose_features_world(results)
                if feat is not None:
                    feat = np.nan_to_num(feat, nan=0.0)
                    window.append(feat)

            # Predict if window full
            if len(window) == SEQ_LEN:
                x = np.stack(list(window), axis=0)  # (T,F)
                x = (x - mean) / (std + 1e-6)
                xt = torch.from_numpy(x).unsqueeze(0).float().to(device)  # [1,T,F]
                logits = model(xt)
                probs = torch.softmax(logits, dim=1).squeeze(0).cpu().numpy()
                idx = int(probs.argmax())
                last_pred = idx_to_label[idx]
                last_prob = float(probs[idx])

            # Overlay
            lines = [
                f"Pred: {last_pred if last_pred else '-'} ({last_prob * 100:.1f}% if last_pred else '')",
                f"Window: {len(window)}/{SEQ_LEN}",
            ]
            overlay_text(frame, lines)
            cv2.imshow("Exercise Detection (q to quit)", frame)
            k = cv2.waitKey(1) & 0xFF
            if k == ord("q"):
                break

    cap.release()
    cv2.destroyAllWindows()


if __name__ == "__main__" and False:
    main_live()
