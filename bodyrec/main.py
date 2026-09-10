import cv2
import math
import mediapipe as mp

# --- mediapipe modules
mp_drawing = mp.solutions.drawing_utils
mp_styles = mp.solutions.drawing_styles
mp_holistic = mp.solutions.holistic
mp_pose = mp.solutions.pose
mp_hands = mp.solutions.hands


# ---------- math helpers ----------
def angle_deg(pA, pB, pC):
    """Angle ABC (at B) in degrees."""
    bax, bay = pA[0] - pB[0], pA[1] - pB[1]
    bcx, bcy = pC[0] - pB[0], pC[1] - pB[1]
    mag_ba = math.hypot(bax, bay)
    mag_bc = math.hypot(bcx, bcy)
    if mag_ba < 1e-6 or mag_bc < 1e-6:
        return None
    dot = bax * bcx + bay * bcy
    det = bax * bcy - bay * bcx
    ang = abs(math.degrees(math.atan2(det, dot)))
    if ang > 180:
        ang = 360 - ang
    return ang


def lm_xy(image, lm):
    h, w = image.shape[:2]
    return (int(lm.x * w), int(lm.y * h))


def visible(lm, thresh=0.5):
    return getattr(lm, "visibility", 1.0) >= thresh


# ---------- joints to measure (pose only) ----------
PL = mp_pose.PoseLandmark
JOINTS = {
    "L_Elbow": (PL.LEFT_SHOULDER, PL.LEFT_ELBOW, PL.LEFT_WRIST),
    "R_Elbow": (PL.RIGHT_SHOULDER, PL.RIGHT_ELBOW, PL.RIGHT_WRIST),
    "L_Shoulder": (PL.LEFT_ELBOW, PL.LEFT_SHOULDER, PL.LEFT_HIP),
    "R_Shoulder": (PL.RIGHT_ELBOW, PL.RIGHT_SHOULDER, PL.RIGHT_HIP),
    "L_Hip": (PL.LEFT_SHOULDER, PL.LEFT_HIP, PL.LEFT_KNEE),
    "R_Hip": (PL.RIGHT_SHOULDER, PL.RIGHT_HIP, PL.RIGHT_KNEE),
    "L_Knee": (PL.LEFT_HIP, PL.LEFT_KNEE, PL.LEFT_ANKLE),
    "R_Knee": (PL.RIGHT_HIP, PL.RIGHT_KNEE, PL.RIGHT_ANKLE),
    "L_Ankle": (PL.LEFT_KNEE, PL.LEFT_ANKLE, PL.LEFT_FOOT_INDEX),
    "R_Ankle": (PL.RIGHT_KNEE, PL.RIGHT_ANKLE, PL.RIGHT_FOOT_INDEX),
}

# ---------- camera ----------
cap = cv2.VideoCapture("./IMG_1367.mov", cv2.CAP_AVFOUNDATION)
cap.set(cv2.CAP_PROP_FRAME_WIDTH, 1280)
cap.set(cv2.CAP_PROP_FRAME_HEIGHT, 720)
if not cap.isOpened():
    raise RuntimeError("Camera failed to open. Check permissions or try index 1.")

with mp_holistic.Holistic(
    model_complexity=1,
    refine_face_landmarks=False,  # no detailed face
    min_detection_confidence=0.5,
    min_tracking_confidence=0.5,
) as holistic:
    while True:
        ok, frame = cap.read()
        if not ok or frame is None:
            break

        # process
        rgb = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
        results = holistic.process(rgb)
        image = cv2.cvtColor(rgb, cv2.COLOR_RGB2BGR)

        # ---- Pose: draw skeleton
        if results.pose_landmarks:
            mp_drawing.draw_landmarks(
                image,
                results.pose_landmarks,
                mp_pose.POSE_CONNECTIONS,
                landmark_drawing_spec=mp_styles.get_default_pose_landmarks_style(),
            )

            # compute + draw angles
            lms = results.pose_landmarks.landmark
            for name, (a_idx, b_idx, c_idx) in JOINTS.items():
                la, lb, lc = lms[a_idx.value], lms[b_idx.value], lms[c_idx.value]
                if not (visible(la) and visible(lb) and visible(lc)):
                    continue
                a_xy, b_xy, c_xy = lm_xy(image, la), lm_xy(image, lb), lm_xy(image, lc)
                ang = angle_deg(a_xy, b_xy, c_xy)
                if ang is None:
                    continue
                cv2.circle(image, b_xy, 5, (0, 255, 0), -1)
                cv2.putText(
                    image,
                    f"{name}: {ang:.1f} degrees",
                    (b_xy[0] + 10, b_xy[1] - 10),
                    cv2.FONT_HERSHEY_SIMPLEX,
                    0.5,
                    (255, 255, 255),
                    2,
                )

        # ---- Hands: draw both, if present (no angle measurement)
        if results.left_hand_landmarks:
            mp_drawing.draw_landmarks(
                image,
                results.left_hand_landmarks,
                mp_hands.HAND_CONNECTIONS,
                landmark_drawing_spec=mp_styles.get_default_hand_landmarks_style(),
                connection_drawing_spec=mp_styles.get_default_hand_connections_style(),
            )
        if results.right_hand_landmarks:
            mp_drawing.draw_landmarks(
                image,
                results.right_hand_landmarks,
                mp_hands.HAND_CONNECTIONS,
                landmark_drawing_spec=mp_styles.get_default_hand_landmarks_style(),
                connection_drawing_spec=mp_styles.get_default_hand_connections_style(),
            )

        # (Face intentionally skipped)

        cv2.imshow("Pose + Angles + Hands (q to quit)", image)
        if cv2.waitKey(10) & 0xFF == ord("q"):
            break

cap.release()
cv2.destroyAllWindows()
