package dev.redline.ui;

/** Frame-rate independent easing helpers for UI animation. */
public final class Anim {
	private Anim() {
	}

	/** Moves {@code current} toward {@code target}; {@code speed} ≈ 1/time-constant in seconds. Snaps when close. */
	public static float approach(float current, float target, float speed, float dt) {
		float next = current + (target - current) * (1f - (float) Math.exp(-speed * dt));
		return Math.abs(target - next) < 0.01f ? target : next;
	}

	public static float easeOutCubic(float t) {
		float inv = 1f - Math.clamp(t, 0f, 1f);
		return 1f - inv * inv * inv;
	}

	/** Overshoots slightly past 1, then settles — the "jelly" pop. */
	public static float easeOutBack(float t) {
		float x = Math.clamp(t, 0f, 1f) - 1f;
		float c1 = 1.70158f;
		return 1f + (c1 + 1f) * x * x * x + c1 * x * x;
	}

	/** Seconds since the previous call on this clock, capped so a hitch doesn't skip animations. */
	public static final class Clock {
		private long last;

		public float tick() {
			long now = System.nanoTime();
			float dt = last == 0 ? 0f : (now - last) / 1_000_000_000f;
			last = now;
			return Math.min(dt, 0.25f);
		}
	}
}
