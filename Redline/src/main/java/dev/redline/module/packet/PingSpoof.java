package dev.redline.module.packet;

import dev.redline.Redline;
import dev.redline.event.Priority;
import dev.redline.event.events.PacketEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.PacketUtil;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.server.RunningOnDifferentThreadException;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * Makes the server think your ping is higher than it is.
 * <p>
 * The server measures ping by timing your reply to its keep-alive (sent every 15 s) and averages
 * it as {@code (3·old + new) / 4}, so a new value takes about a minute to settle. Anti-cheats (e.g.
 * Grim) also time their own ping/pong "transactions" to know which state you've seen; delaying
 * those makes you look like you're reacting late.
 * <ul>
 *   <li><b>Ghost</b>: only keep-alive replies, with jitter — the tab-list ping rises, nothing else
 *   changes. Looks like a bad connection.</li>
 *   <li><b>Blatant</b>: choose what to delay — keep-alives, transactions, both, or every packet
 *   (full fake lag, optionally incoming too) — by a fixed amount.</li>
 * </ul>
 * Keep-alive replies must still arrive within 15 s or the server times you out, hence the cap.
 * Released packets keep their order.
 */
public final class PingSpoof extends Module {
	public enum Packets { KeepAlive, Transactions, Both, All }

	private final NumberSetting minDelay = ghostOnly(number("MinDelay", "Shortest added delay, ms", 120, 0, 1000, 5));
	private final NumberSetting maxDelay = ghostOnly(number("MaxDelay", "Longest added delay, ms", 220, 0, 1000, 5));
	private final EnumSetting<Packets> packets = blatantOnly(choice("Packets",
		"KeepAlive: server ping only. Transactions: anti-cheat ping/pong. Both. All: every packet (fake lag)", Packets.Both));
	private final NumberSetting delay = blatantOnly(number("Delay", "Added delay, ms (keep-alives must arrive within 15 000)", 500, 0, 14000, 10));
	private final BoolSetting incoming = when(() -> style() == Style.Blatant && packets.is(Packets.All),
		bool("Incoming", "Also delay packets from the server", false));

	private ScheduledExecutorService scheduler;
	/** Release times only move forward, so jitter never reorders packets. */
	private long lastOutgoing;
	private long lastIncoming;

	public PingSpoof() {
		super("PingSpoof", "Fakes a higher ping by delaying replies", Category.Packet, Style.Ghost, Style.Blatant);
		on(PacketEvent.Send.class, this::onSend, Priority.LOWEST);
		on(PacketEvent.Receive.class, this::onReceive, Priority.LOWEST);
	}

	@Override
	protected void onEnable() {
		scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread thread = new Thread(r, "Redline PingSpoof");
			thread.setDaemon(true);
			return thread;
		});
		lastOutgoing = lastIncoming = 0;
	}

	@Override
	protected void onDisable() {
		// Already-scheduled packets still go out on time; then the thread stops.
		ScheduledExecutorService old = scheduler;
		scheduler = null;
		if (old != null) {
			old.shutdown();
		}
	}

	private boolean delays(Packet<?> packet) {
		boolean keepAlive = packet instanceof ServerboundKeepAlivePacket;
		boolean transaction = packet instanceof ServerboundPongPacket;
		if (style() == Style.Ghost) {
			return keepAlive;
		}
		return switch (packets.get()) {
			case KeepAlive -> keepAlive;
			case Transactions -> transaction;
			case Both -> keepAlive || transaction;
			case All -> true;
		};
	}

	private long nextDelayMillis() {
		if (style() == Style.Blatant) {
			return delay.getInt();
		}
		int lo = Math.min(minDelay.getInt(), maxDelay.getInt());
		int hi = Math.max(minDelay.getInt(), maxDelay.getInt());
		return lo == hi ? lo : ThreadLocalRandom.current().nextInt(lo, hi + 1);
	}

	private synchronized long releaseAt(boolean outgoing) {
		long at = System.currentTimeMillis() + nextDelayMillis();
		if (outgoing) {
			lastOutgoing = at = Math.max(at, lastOutgoing);
		} else {
			lastIncoming = at = Math.max(at, lastIncoming);
		}
		return at;
	}

	private void onSend(PacketEvent.Send event) {
		ScheduledExecutorService executor = scheduler;
		ClientPacketListener connection = mc.getConnection();
		if (executor == null || connection == null || event.isCancelled() || !delays(event.packet())) {
			return;
		}
		Packet<?> packet = event.packet();
		event.cancel();
		long wait = releaseAt(true) - System.currentTimeMillis();
		executor.schedule(() -> {
			if (mc.getConnection() == connection) {
				PacketUtil.sendSilently(packet);
			}
		}, Math.max(0, wait), TimeUnit.MILLISECONDS);
	}

	/** Network thread. Delayed packets are later handled exactly as vanilla would from the network thread. */
	@SuppressWarnings({"unchecked", "rawtypes"})
	private void onReceive(PacketEvent.Receive event) {
		ScheduledExecutorService executor = scheduler;
		ClientPacketListener connection = mc.getConnection();
		if (!incoming.isVisible() || !incoming.isOn() || executor == null || connection == null || event.isCancelled()) {
			return;
		}
		Packet packet = event.packet();
		event.cancel();
		long wait = releaseAt(false) - System.currentTimeMillis();
		executor.schedule(() -> {
			if (mc.getConnection() != connection) {
				return;
			}
			try {
				packet.handle(connection);
			} catch (RunningOnDifferentThreadException expected) {
				// Vanilla's signal that the handler re-queued itself onto the main thread.
			} catch (RuntimeException e) {
				Redline.LOGGER.warn("PingSpoof: delayed {} failed", PacketUtil.id(packet), e);
			}
		}, Math.max(0, wait), TimeUnit.MILLISECONDS);
	}

	/** The ping the server reports for you (tab list), or -1 when unknown. */
	private int reportedPing() {
		ClientPacketListener connection = mc.getConnection();
		PlayerInfo info = connection == null || mc.player == null ? null : connection.getPlayerInfo(mc.player.getUUID());
		return info == null ? -1 : info.getLatency();
	}

	@Override
	public String hudInfo() {
		String added = style() == Style.Ghost ? "+" + minDelay.getInt() + "-" + maxDelay.getInt() : "+" + delay.getInt();
		int ping = reportedPing();
		return added + (ping >= 0 ? " · " + ping + "ms" : "");
	}
}
