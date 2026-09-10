# ===============================
# file: features.py
# Angle/pose feature extraction using MediaPipe Pose (world landmarks)
# ===============================
import math
from typing import Dict, List, Optional

import numpy as np

try:
    import mediapipe as mp
except Exception:
    mp = None  # allow training without mediapipe installed


# ---- math helpers ----
def _angle3d(a: np.ndarray, b: np.ndarray, c: np.ndarray) -> Optional[float]:
    """Unsigned angle ABC (at B) in degrees using robust atan2 with cross product.
    a,b,c: (3,) arrays
    """
    ba = a - b
    bc = c - b
    nba = np.linalg.norm(ba)
    nbc = np.linalg.norm(bc)
    if nba < 1e-6 or nbc < 1e-6:
        return None
    dot = float(np.dot(ba, bc))
    cross = np.linalg.norm(np.cross(ba, bc))
    ang = abs(math.degrees(math.atan2(cross, dot)))
    if ang > 180:
        ang = 360 - ang
    return ang


def _safe_stack(vals: List[Optional[float]], fill: float = np.nan) -> np.ndarray:
    return np.array([v if v is not None else fill for v in vals], dtype=np.float32)


# ---- feature extraction ----
POSE_POINTS = [
    "LEFT_SHOULDER",
    "RIGHT_SHOULDER",
    "LEFT_ELBOW",
    "RIGHT_ELBOW",
    "LEFT_WRIST",
    "RIGHT_WRIST",
    "LEFT_HIP",
    "RIGHT_HIP",
    "LEFT_KNEE",
    "RIGHT_KNEE",
    "LEFT_ANKLE",
    "RIGHT_ANKLE",
    # needed for ankle angles (you referenced them later)
    "LEFT_FOOT_INDEX",
    "RIGHT_FOOT_INDEX",
]


def _get_world_xyz(landmarks, name: str) -> Optional[np.ndarray]:
    try:
        idx = getattr(mp.solutions.pose.PoseLandmark, name).value
        lm = landmarks[idx]
        return np.array([lm.x, lm.y, lm.z], dtype=np.float32)
    except Exception:
        return None


def extract_pose_features_world(results) -> Optional[np.ndarray]:
    """Return a feature vector (1D np.array float32) from MediaPipe results.
    Uses pose_world_landmarks (meters) for view-invariance. Hands are not required
    for detection, but you can extend later.

    Feature composition per frame:
      - 11 joint angles (deg): L/R elbow, shoulder, hip, knee, ankle; torso tilt
      - 18 normalized positions: L/R wrists, knees, ankles (3D each) centered at pelvis and
        scaled by shoulder-to-hip vertical distance.
      - 4 coarse distances: wrist-to-shoulder (L/R), hip-to-ankle (L/R)
    Total dims: 11 + 18 + 4 = 33
    """
    if results is None or getattr(results, "pose_world_landmarks", None) is None:
        return None

    lms = results.pose_world_landmarks.landmark
    # Points we need
    pts: Dict[str, Optional[np.ndarray]] = {
        name: _get_world_xyz(lms, name) for name in POSE_POINTS
    }

    # Centers
    l_sh = pts["LEFT_SHOULDER"]
    r_sh = pts["RIGHT_SHOULDER"]
    l_hip = pts["LEFT_HIP"]
    r_hip = pts["RIGHT_HIP"]

    # robust None check (avoid numpy ambiguity)
    if any(v is None for v in (l_sh, r_sh, l_hip, r_hip)):
        return None

    sh_center = (l_sh + r_sh) / 2.0
    hip_center = (l_hip + r_hip) / 2.0
    torso_vec = sh_center - hip_center  # roughly vertical

    # scale for normalization: distance hip->shoulder center (avoid 0)
    scale = np.linalg.norm(torso_vec)
    if scale < 1e-6:
        scale = 1.0

    # Angles
    angs = [
        _angle3d(pts["LEFT_SHOULDER"], pts["LEFT_ELBOW"], pts["LEFT_WRIST"]),  # L elbow
        _angle3d(
            pts["RIGHT_SHOULDER"], pts["RIGHT_ELBOW"], pts["RIGHT_WRIST"]
        ),  # R elbow
        _angle3d(
            pts["LEFT_ELBOW"], pts["LEFT_SHOULDER"], pts["LEFT_HIP"]
        ),  # L shoulder
        _angle3d(
            pts["RIGHT_ELBOW"], pts["RIGHT_SHOULDER"], pts["RIGHT_HIP"]
        ),  # R shoulder
        _angle3d(pts["LEFT_SHOULDER"], pts["LEFT_HIP"], pts["LEFT_KNEE"]),  # L hip
        _angle3d(pts["RIGHT_SHOULDER"], pts["RIGHT_HIP"], pts["RIGHT_KNEE"]),  # R hip
        _angle3d(pts["LEFT_HIP"], pts["LEFT_KNEE"], pts["LEFT_ANKLE"]),  # L knee
        _angle3d(pts["RIGHT_HIP"], pts["RIGHT_KNEE"], pts["RIGHT_ANKLE"]),  # R knee
        _angle3d(
            pts["LEFT_KNEE"], pts["LEFT_ANKLE"], pts["LEFT_FOOT_INDEX"]
        ),  # L ankle
        _angle3d(
            pts["RIGHT_KNEE"], pts["RIGHT_ANKLE"], pts["RIGHT_FOOT_INDEX"]
        ),  # R ankle
    ]

    # Torso tilt vs global +Y: angle between torso_vec and [0,1,0]
    y_axis = np.array([0.0, 1.0, 0.0], dtype=np.float32)
    torso_tilt = _angle3d(hip_center + y_axis, hip_center, hip_center + torso_vec)
    angs.append(torso_tilt)

    angs_vec = _safe_stack(angs)

    # Positions normalized (pelvis-centered)
    def _norm(p: Optional[np.ndarray]) -> np.ndarray:
        if p is None:
            return np.array([np.nan, np.nan, np.nan], dtype=np.float32)
        return (p - hip_center) / scale

    pos_list = []
    for name in [
        "LEFT_WRIST",
        "RIGHT_WRIST",
        "LEFT_KNEE",
        "RIGHT_KNEE",
        "LEFT_ANKLE",
        "RIGHT_ANKLE",
    ]:
        pos_list.append(_norm(pts[name]))
    pos_vec = np.concatenate(pos_list, axis=0)  # 18 dims

    # Coarse distances (normalized)
    def _dist(a: Optional[np.ndarray], b: Optional[np.ndarray]) -> float:
        if a is None or b is None:
            return np.nan
        return float(np.linalg.norm(a - b)) / (scale + 1e-6)

    dists = np.array(
        [
            _dist(pts["LEFT_WRIST"], pts["LEFT_SHOULDER"]),
            _dist(pts["RIGHT_WRIST"], pts["RIGHT_SHOULDER"]),
            _dist(pts["LEFT_HIP"], pts["LEFT_ANKLE"]),
            _dist(pts["RIGHT_HIP"], pts["RIGHT_ANKLE"]),
        ],
        dtype=np.float32,
    )

    feat = np.concatenate([angs_vec, pos_vec, dists], axis=0)  # (33,)
    return feat

