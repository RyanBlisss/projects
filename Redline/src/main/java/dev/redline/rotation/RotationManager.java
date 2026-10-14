package dev.redline.rotation;

import dev.redline.Redline;
import dev.redline.event.Listener;
import dev.redline.event.Priority;
import dev.redline.event.events.MovementPacketEvent;
import dev.redline.event.events.PacketEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

/**
 * Silent rotations, shared by all modules.
 * <p>
 * A module calls {@link #request} during the tick (before the movement packet). Right before
 * vanilla builds that packet the player's rotation is swapped to the request, and right after it is
 * restored — so the server sees the requested rotation while the camera never moves. Requests last
 * one tick; keep requesting every tick to hold a rotation. The highest priority request wins.
 * <p>
 * {@link #serverRotation()} tracks what was actually sent, which is what an anti-cheat compares
 * attacks and block placements against.
 */
public final class RotationManager {
	private Rotation requested;
	private int requestedPriority;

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

	private void apply() {
		LocalPlayer player = Minecraft.getInstance().player;
		if (requested == null || player == null) {
			return;
		}
		realYaw = player.getYRot();
		realPitch = player.getXRot();
		player.setYRot(requested.yaw());
		player.setXRot(requested.pitch());
		swapped = true;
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
