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
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.RunningOnDifferentThreadException;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * Delays packets individually, keeping their order — the server sees a high, jittery ping rather
 * than Blink's freeze-and-burst.
 * <ul>
 *   <li><b>Ghost</b>: outgoing only, a random {@code MinDelay}–{@code MaxDelay} per packet (bad Wi-Fi).</li>
 *   <li><b>Blatant</b>: a fixed {@code Delay}, optionally on incoming packets too.</li>
 * </ul>
 */
public final class FakeLag extends Module {
	private final EnumSetting<PacketFilter> packets = choice("Packets",
		"Movement: delay position/rotation only. All: everything except keep-alive, ping and chat", PacketFilter.All);
	private final NumberSetting minDelay = ghostOnly(number("MinDelay", "Shortest added delay, ms", 30, 0, 1000, 5));
	private final NumberSetting maxDelay = ghostOnly(number("MaxDelay", "Longest added delay, ms", 120, 0, 1000, 5));
	private final NumberSetting delay = blatantOnly(number("Delay", "Added delay, ms", 400, 0, 5000, 10));
	private final BoolSetting incoming = blatantOnly(bool("Incoming", "Also delay packets from the server", false));

	private ScheduledExecutorService scheduler;
	/** Release times only move forward, so jitter never reorders packets. */
	private long lastOutgoing;
	private long lastIncoming;

	public FakeLag() {
		super("FakeLag", "Delays packets to simulate a laggy connection", Category.Packet, Style.Ghost, Style.Blatant);
		on(PacketEvent.Send.class, this::onSend, Priority.LOWEST);
		on(PacketEvent.Receive.class, this::onReceive, Priority.LOWEST);
	}

	@Override
	protected void onEnable() {
		scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread thread = new Thread(r, "Redline FakeLag");
			thread.setDaemon(true);
			return thread;
		});
		lastOutgoing = lastIncoming = 0;
	}

	@Override
	protected void onDisable() {
		// Let everything already scheduled go out promptly, then stop.
		ScheduledExecutorService old = scheduler;
		scheduler = null;
		if (old != null) {
			old.shutdown();
		}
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
		if (executor == null || connection == null || event.isCancelled() || !packets.get().holds(event.packet())) {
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

	/** Network thread. The delayed packet is later handled exactly as vanilla would from the network thread. */
	@SuppressWarnings({"unchecked", "rawtypes"})
	private void onReceive(PacketEvent.Receive event) {
		ScheduledExecutorService executor = scheduler;
		ClientPacketListener connection = mc.getConnection();
		if (style() != Style.Blatant || !incoming.isOn() || executor == null || connection == null || event.isCancelled()) {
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
				Redline.LOGGER.warn("FakeLag: delayed {} failed", PacketUtil.id(packet), e);
			}
		}, Math.max(0, wait), TimeUnit.MILLISECONDS);
	}

	@Override
	public String hudInfo() {
		return style() == Style.Ghost
			? minDelay.getInt() + "-" + maxDelay.getInt() + "ms"
			: delay.getInt() + "ms" + (incoming.isOn() ? " ⇄" : "");
	}
}
