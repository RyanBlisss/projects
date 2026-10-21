package dev.redline.rotation;

import dev.redline.Redline;
import dev.redline.event.Listener;
import dev.redline.event.Priority;
import dev.redline.event.events.MovementPacketEvent;
import dev.redline.event.events.PacketEvent;
import dev.redline.event.events.RenderWorldEvent;
import dev.redline.module.client.Rotations;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import dev.redline.event.events.MovementInputEvent;
import dev.redline.event.events.PhysicsEvent;
import dev.redline.mixin.ClientInputAccessor;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;

/**
 * Silent rotations, shared by all modules.
 * <p>
 * A module calls {@link #request} during the tick, in the same tick as the action it aims (vanilla also
 * sends the click first and the movement packet with the matching rotation right after). Right before
 * vanilla builds that packet the player's rotation is swapped to the request, and right after it is
 * restored — so the server and the player model see the requested rotation while the camera never
 * moves. Requests last one tick; keep requesting every tick to hold a rotation. The highest priority
 * request wins.
 * <p>
 * When requests stop, the {@link Rotations} settings decide what happens: hold the last rotation for a
 * few ticks, then turn back to the camera at a limited speed (instead of a one-tick flick back).
 * <p>
 * {@link #serverRotation()} tracks what was actually sent, which is what an anti-cheat compares
 * attacks and block placements against.
 */
public final class RotationManager {
	/** Vanilla {@code Entity.turn} multiplies mouse deltas by this. */
	private static final double TURN_FACTOR = 0.15;

	private Rotation requested;
	private int requestedPriority;
	/** This tick's request is the last one: no Hold / ReturnSpeed afterwards (the module turned back itself). */
	private boolean noHold;

	/** What we swapped in this tick and last tick; null while the camera's own rotation is being sent. */
	private Rotation silent;
	private Rotation previousSilent;
	private int holdLeft;

	private boolean swapped;
	private float realYaw;
	private float realPitch;

	private volatile Rotation serverRotation;

	/** Camera turn queued by aim modules, spread over the frames until the next tick. */
	private float pendingYaw;
	private float pendingPitch;
	private long lastFrameNanos;

	public void init() {
		Redline.EVENTS.subscribe(new Listener<>(RenderWorldEvent.class, e -> smoothCameraFrame(), Priority.HIGHEST, "RotationManager"));
		Redline.EVENTS.subscribe(new Listener<>(MovementPacketEvent.Pre.class, e -> apply(), Priority.LOWEST, "RotationManager"));
		Redline.EVENTS.subscribe(new Listener<>(MovementPacketEvent.Post.class, e -> restore(), Priority.HIGHEST, "RotationManager"));
		Redline.EVENTS.subscribe(new Listener<>(PacketEvent.Send.class, e -> {
			if (!e.isCancelled()) {
				track(e.packet());
			}
		}, Priority.LOWEST, "RotationManager"));
		// Send, not Sent: Send runs on the game thread the moment the item is used, before this tick's movement
		// packet. Sent can come later from the network thread (on a real server), a tick too late.
		Redline.EVENTS.subscribe(new Listener<>(PacketEvent.Send.class, e -> {
			if (!e.isCancelled() && e.packet() instanceof ServerboundUseItemPacket use && !Boolean.getBoolean("redline.noUseSync")) {
				usedWith = new Rotation(use.yRot(), use.xRot());
			}
		}, Priority.LOWEST, "RotationManager"));
		Redline.EVENTS.subscribe(new Listener<>(MovementInputEvent.class, this::fixMovement, Priority.LOWEST, "RotationManager"));
		// MoveFix, part two: the physics step turns keys into motion with getYRot(), so it runs with the
		// head's yaw (restored right after, the camera never renders it).
		Redline.EVENTS.subscribe(new Listener<>(PhysicsEvent.Pre.class, e -> physicsYaw(true), Priority.LOWEST, "RotationManager"));
		Redline.EVENTS.subscribe(new Listener<>(PhysicsEvent.Post.class, e -> physicsYaw(false), Priority.HIGHEST, "RotationManager"));
	}

	/** Ask for the server to see {@code rotation} this tick. */
	public void request(Rotation rotation, int priority) {
		if (requested == null || priority >= requestedPriority) {
			requested = rotation;
			requestedPriority = priority;
		}
	}

	/**
	 * Marks this tick's request as the end of a module's own turn back to the camera: when it stops, the
	 * head is released at once instead of being held for {@code Hold} ticks and eased back.
	 */
	public void releaseAfterThisTick() {
		noHold = true;
	}

	/** The rotation the server last received (falls back to the player's own rotation). */
	public Rotation serverRotation() {
		Rotation sent = serverRotation;
		if (sent != null) {
			return sent;
		}
		LocalPlayer player = Minecraft.getInstance().player;
		return player == null ? new Rotation(0, 0) : new Rotation(player.getYRot(), player.getXRot());
	}

	/** The rotation to draw the local player's model with, or null to follow the camera as usual. */
	public Rotation modelRotation(float partialTick) {
		Rotation now = silent;
		Rotations settings = settings();
		if (now == null || !settings.isEnabled() || !settings.showOnModel()) {
			return null;
		}
		Rotation from = previousSilent != null ? previousSilent : now;
		return new Rotation(Mth.rotLerp(partialTick, from.yaw(), now.yaw()), Mth.lerp(partialTick, from.pitch(), now.pitch()));
	}

	// ---- camera turns (aim modules) -------------------------------------------

	/** Where the camera is headed once queued turns are applied — aim modules plan from here. */
	public Rotation cameraTarget(LocalPlayer player) {
		return new Rotation(player.getYRot() + pendingYaw, player.getXRot() + pendingPitch);
	}

	/**
	 * Turns the camera by this tick's step. With SmoothCamera on, the step is applied a little every
	 * frame over the tick (like a real mouse), so the view glides instead of jumping 20 times a second;
	 * the per-tick totals, which is what the server sees, are unchanged.
	 */
	public void turnCamera(LocalPlayer player, float dYaw, float dPitch) {
		if (!settings().isEnabled() || !settings().smoothCamera()) {
			player.turn(dYaw / TURN_FACTOR, dPitch / TURN_FACTOR);
			return;
		}
		pendingYaw += dYaw;
		pendingPitch += dPitch;
	}

	private void smoothCameraFrame() {
		long now = System.nanoTime();
		float dt = lastFrameNanos == 0 ? 0f : Math.min((now - lastFrameNanos) / 1e9f, 0.25f);
		lastFrameNanos = now;
		LocalPlayer player = Minecraft.getInstance().player;
		if (player == null) {
			pendingYaw = pendingPitch = 0;
			return;
		}
		if (pendingYaw == 0 && pendingPitch == 0) {
			return;
		}
		// The share of the remaining turn that belongs to this frame: all of it after a tick's time.
		float portion = Math.min(1f, dt / 0.05f);
		float grid = mouseStep();
		float yaw = snap(pendingYaw * portion, pendingYaw, grid);
		float pitch = snap(pendingPitch * portion, pendingPitch, grid);
		float pitchBefore = player.getXRot();
		player.turn(yaw / TURN_FACTOR, pitch / TURN_FACTOR);
		pendingYaw -= yaw;
		// Pitch is clamped at ±90: whatever didn't apply is dropped, not carried forever.
		pendingPitch = Math.abs(player.getXRot() - pitchBefore - pitch) > 1e-3 ? 0 : pendingPitch - pitch;
	}

	/** One frame's turn on the mouse grid; always moves at least one step while any turn is left. */
	private static float snap(float amount, float remaining, float grid) {
		if (Math.abs(remaining) < grid) {
			return remaining; // the last fraction of a step: finish exactly
		}
		float steps = Math.round(amount / grid);
		if (steps == 0) {
			steps = Math.signum(remaining);
		}
		return steps * grid;
	}

	/** Degrees per mouse count at the current sensitivity (vanilla: (s·0.6+0.2)³ · 8 · 0.15). */
	private static float mouseStep() {
		double s = Minecraft.getInstance().options.sensitivity().get() * 0.6 + 0.2;
		return (float) (s * s * s * 8.0 * 0.15);
	}

	private static Rotations settings() {
		return Redline.modules().get(Rotations.class);
	}

	private void apply() {
		LocalPlayer player = Minecraft.getInstance().player;
		if (player == null) {
			return;
		}
		Rotation camera = new Rotation(player.getYRot(), player.getXRot());
		Rotation next = next(camera);
		Rotation use = usedWith;
		usedWith = null;
		if (use != null) {
			// An item went out with this rotation: the movement packet must say exactly the same (BadPacketsJ).
			next = use.yaw() == camera.yaw() && use.pitch() == camera.pitch() ? null : use;
		}
		previousSilent = silent;
		silent = next;
		if (next == null) {
			return;
		}
		realYaw = player.getYRot();
		realPitch = player.getXRot();
		player.setYRot(next.yaw());
		player.setXRot(next.pitch());
		swapped = true;
	}

	/** This tick's silent rotation: the request, else hold the last one, else turn back toward the camera. */
	private Rotation next(Rotation camera) {
		Rotations settings = settings();
		if (requested != null) {
			holdLeft = settings.isEnabled() && !noHold ? settings.hold() : 0;
			// Yaw continuous with what was sent last, like real mouse movement (no 360° jumps).
			return RotationUtil.step(silent != null ? silent : camera, requested, 0);
		}
		if (silent == null || !settings.isEnabled()) {
			return null;
		}
		if (holdLeft > 0) {
			holdLeft--;
			return silent;
		}
		Rotation back = RotationUtil.step(silent, camera, settings.returnSpeed());
		return RotationUtil.angle(back, camera) < 0.5f ? null : back;
	}
	/**
	 * The rotation an item-use packet carried this tick (null = none). Vanilla's use-item packet holds the
	 * rotation it was used with, and anti-cheats require the tick's movement packet to match it exactly
	 * (Flatline's BadPacketsJ) — a throw with your camera's rotation while a module turns the head silently
	 * would break that. So whatever an item was used with wins this tick's rotation.
	 */
	private volatile Rotation usedWith;

	/** What {@link #next} will return this tick, without its side effects (for MoveFix, earlier in the tick). */
	private Rotation upcoming(Rotation camera) {
		Rotation use = usedWith;
		if (use != null) {
			return use.yaw() == camera.yaw() && use.pitch() == camera.pitch() ? null : use;
		}
		Rotations settings = settings();
		if (requested != null) {
			return RotationUtil.step(silent != null ? silent : camera, requested, 0);
		}
		if (silent == null || !settings.isEnabled()) {
			return null;
		}
		if (holdLeft > 0) {
			return silent;
		}
		Rotation back = RotationUtil.step(silent, camera, settings.returnSpeed());
		return RotationUtil.angle(back, camera) < 0.5f ? null : back;
	}

	/**
	 * MoveFix. A movement prediction (Flatline's Simulation) moves you by your keys <em>relative to the yaw
	 * you sent</em>. With the head turned silently, W pressed toward the camera's front is "W" toward the
	 * silent yaw's front — a different direction than you actually go, so every tick mismatches. Here the
	 * keys are re-picked among the 8 combinations relative to the silent yaw, taking the one closest to the
	 * direction you meant: then keys, head and movement agree (and sprint, which needs "forward", stops by
	 * itself when the closest is sideways or back).
	 */
	private void fixMovement(MovementInputEvent event) {
		LocalPlayer player = Minecraft.getInstance().player;
		Rotations settings = settings();
		physicsRotation = null;
		if (player == null || !settings.isEnabled() || !settings.moveFix()) {
			return;
		}
		Rotation head = upcoming(new Rotation(player.getYRot(), player.getXRot()));
		if (head == null) {
			return;
		}
		float offset = Mth.wrapDegrees(head.yaw() - player.getYRot());
		boolean pitchMatters = !Boolean.getBoolean("redline.noPhysicsPitch");
		if (Math.abs(offset) >= 1f || pitchMatters && head.pitch() != player.getXRot()) {
			// The server simulates this tick with the head's rotation — yaw for walking, pitch too for gliding
			// and swimming — even with no keys held (an elytra glides without any).
			physicsRotation = pitchMatters ? head : new Rotation(head.yaw(), player.getXRot());
		}
		Input keys = event.input().keyPresses;
		float forward = (keys.forward() ? 1 : 0) - (keys.backward() ? 1 : 0);
		float strafe = (keys.left() ? 1 : 0) - (keys.right() ? 1 : 0);
		if (forward == 0 && strafe == 0 || Math.abs(offset) < 1f) {
			return;
		}
		// The direction you meant, as an angle relative to the camera; then relative to the head.
		// (Vanilla: world = (strafe·cos − forward·sin, forward·cos + strafe·sin) of the yaw, so turning the
		// reference yaw by +offset turns the local angle atan2(strafe, forward) by +offset too.)
		double wanted = Math.atan2(strafe, forward) + Math.toRadians(offset);
		int bestF = 0;
		int bestS = 0;
		double bestDot = -2;
		for (int f = -1; f <= 1; f++) {
			for (int s = -1; s <= 1; s++) {
				if (f == 0 && s == 0) {
					continue;
				}
				double dot = Math.cos(Math.atan2(s, f) - wanted);
				if (dot > bestDot + 1e-6) {
					bestDot = dot;
					bestF = f;
					bestS = s;
				}
			}
		}
		event.input().keyPresses = new Input(bestF > 0, bestF < 0, bestS > 0, bestS < 0, keys.jump(), keys.shift(), keys.sprint());
		((ClientInputAccessor) event.input()).redline$setMoveVector(new Vec2(bestS, bestF).normalized());
	}

	/** The head's rotation for this tick's physics step (null = the camera's), and the camera's to restore. */
	private Rotation physicsRotation;
	private float physicsCameraYaw;
	private float physicsCameraPitch;
	private boolean physicsSwapped;

	private void physicsYaw(boolean before) {
		LocalPlayer player = Minecraft.getInstance().player;
		if (player == null) {
			return;
		}
		if (before) {
			Rotation head = physicsRotation;
			if (head != null) {
				physicsCameraYaw = player.getYRot();
				physicsCameraPitch = player.getXRot();
				player.setYRot(head.yaw());
				player.setXRot(head.pitch());
				physicsSwapped = true;
			}
		} else if (physicsSwapped) {
			player.setYRot(physicsCameraYaw);
			player.setXRot(physicsCameraPitch);
			physicsSwapped = false;
			physicsRotation = null;
		}
	}

	private void restore() {
		LocalPlayer player = Minecraft.getInstance().player;
		if (swapped && player != null) {
			player.setYRot(realYaw);
			player.setXRot(realPitch);
		}
		swapped = false;
		requested = null;
		noHold = false;
	}

	private void track(net.minecraft.network.protocol.Packet<?> packet) {
		if (packet instanceof ServerboundMovePlayerPacket move && move.hasRotation()) {
			serverRotation = new Rotation(move.getYRot(0), move.getXRot(0));
		}
	}
}
