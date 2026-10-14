package dev.redline.module.packet;

import dev.redline.event.Priority;
import dev.redline.event.events.PacketEvent;
import dev.redline.event.events.RenderWorldEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.ui.Theme;
import dev.redline.util.PacketUtil;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Holds outgoing packets and releases them in one burst — to the server you freeze, then teleport.
 * <ul>
 *   <li><b>Ghost</b>: short pulses ({@code PulseMin}–{@code PulseMax} ticks), like a connection hiccup.</li>
 *   <li><b>Blatant</b>: holds until disabled (or {@code MaxHold} ticks).</li>
 * </ul>
 * Released packets keep their order and still show up in PacketLogger.
 */
public final class Blink extends Module {
	private final EnumSetting<PacketFilter> packets = choice("Packets",
		"Movement: hold position/rotation only. All: everything except keep-alive, ping and chat", PacketFilter.All);
	private final NumberSetting pulseMin = ghostOnly(number("PulseMin", "Shortest hold, ticks", 3, 1, 40, 1));
	private final NumberSetting pulseMax = ghostOnly(number("PulseMax", "Longest hold, ticks", 8, 1, 40, 1));
	private final NumberSetting maxHold = blatantOnly(number("MaxHold",
		"Release automatically after this many ticks (0 = hold until disabled)", 0, 0, 1200, 1));
	private final BoolSetting showServerPos = bool("ShowServerPos", "Outline where the server last saw you", true);

	private final Queue<Packet<?>> held = new ConcurrentLinkedQueue<>();
	private ClientPacketListener heldFor;
	private int ticksHeld;
	private int pulseLength;
	private Vec3 serverPos;

	public Blink() {
		super("Blink", "Holds outgoing packets and releases them at once", Category.Packet, Style.Ghost, Style.Blatant);
		// LOWEST: capture packets in their final form, after other modules modified them.
		on(PacketEvent.Send.class, this::onSend, Priority.LOWEST);
		on(TickEvent.Post.class, e -> onTick());
		on(RenderWorldEvent.class, e -> drawServerPos());
	}

	@Override
	protected void onEnable() {
		held.clear();
		heldFor = mc.getConnection();
		ticksHeld = 0;
		pulseLength = nextPulse();
		serverPos = mc.player != null ? mc.player.position() : null;
	}

	@Override
	protected void onDisable() {
		release();
	}

	private void onSend(PacketEvent.Send event) {
		if (!event.isCancelled() && mc.getConnection() != null && packets.get().holds(event.packet())) {
			held.add(event.packet());
			event.cancel();
		}
	}

	private void onTick() {
		ticksHeld++;
		boolean due = style() == Style.Ghost
			? ticksHeld >= pulseLength
			: maxHold.getInt() > 0 && ticksHeld >= maxHold.getInt();
		if (due) {
			release();
			pulseLength = nextPulse();
		}
	}

	/** Sends everything held, in order, to the connection it was captured on. */
	private void release() {
		ClientPacketListener connection = mc.getConnection();
		if (connection == null || connection != heldFor) {
			held.clear(); // world/server changed: these packets belong to a dead connection
			heldFor = connection;
		}
		Packet<?> packet;
		while ((packet = held.poll()) != null) {
			if (packet instanceof ServerboundMovePlayerPacket move && move.hasPosition()) {
				serverPos = new Vec3(move.getX(0), move.getY(0), move.getZ(0));
			}
			// Silent: already processed by other modules once; still logged as Sent.
			PacketUtil.sendSilently(packet);
		}
		ticksHeld = 0;
	}

	private int nextPulse() {
		int lo = Math.min(pulseMin.getInt(), pulseMax.getInt());
		int hi = Math.max(pulseMin.getInt(), pulseMax.getInt());
		return ThreadLocalRandom.current().nextInt(lo, hi + 1);
	}

	private void drawServerPos() {
		if (showServerPos.isOn() && serverPos != null && mc.player != null && !held.isEmpty()) {
			double halfWidth = mc.player.getBbWidth() / 2;
			AABB box = new AABB(serverPos.x - halfWidth, serverPos.y, serverPos.z - halfWidth,
				serverPos.x + halfWidth, serverPos.y + mc.player.getBbHeight(), serverPos.z + halfWidth);
			Gizmos.cuboid(box, GizmoStyle.stroke(Theme.style(style()), 1.5f));
		}
	}

	@Override
	public String hudInfo() {
		return held.size() + " held";
	}
}
