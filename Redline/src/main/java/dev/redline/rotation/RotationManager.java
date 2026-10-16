package dev.redline.rotation;

import dev.redline.Redline;
import dev.redline.event.Listener;
import dev.redline.event.Priority;
import dev.redline.event.events.MovementPacketEvent;
import dev.redline.event.events.PacketEvent;
import dev.redline.module.client.Rotations;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.util.Mth;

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
	private Rotation requested;
	private int requestedPriority;

	/** What we swapped in this tick and last tick; null while the camera's own rotation is being sent. */
	private Rotation silent;
	private Rotation previousSilent;
	private int holdLeft;

	private boolean swapped;
	private float realYaw;
	private float realPitch;

	private volatile Rotation serverRotation;

	public void init() {
		Redline.EVENTS.subscribe(new Listener<>(MovementPacketEvent.Pre.class, e -> apply(), Priority.LOWEST, "RotationManager"));
		Redline.EVENTS.subscribe(new Listener<>(MovementPacketEvent.Post.class, e -> restore(), Priority.HIGHEST, "RotationManager"));
		Redline.EVENTS.subscribe(new Listener<>(PacketEvent.Sent.class, this::track, Priority.NORMAL, "RotationManager"));
	}

	/** Ask for the server to see {@code rotation} this tick. */
	public void request(Rotation rotation, int priority) {
		if (requested == null || priority >= requestedPriority) {
			requested = rotation;
			requestedPriority = priority;
		}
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

	private static Rotations settings() {
		return Redline.modules().get(Rotations.class);
	}

	private void apply() {
		LocalPlayer player = Minecraft.getInstance().player;
		if (player == null) {
			return;
		}
		Rotation next = next(new Rotation(player.getYRot(), player.getXRot()));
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
			holdLeft = settings.isEnabled() ? settings.hold() : 0;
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
	private void restore() {
		LocalPlayer player = Minecraft.getInstance().player;
		if (swapped && player != null) {
			player.setYRot(realYaw);
			player.setXRot(realPitch);
		}
		swapped = false;
		requested = null;
	}

	private void track(PacketEvent.Sent event) {
		if (event.packet() instanceof ServerboundMovePlayerPacket move && move.hasRotation()) {
			serverRotation = new Rotation(move.getYRot(0), move.getXRot(0));
		}
	}
}
