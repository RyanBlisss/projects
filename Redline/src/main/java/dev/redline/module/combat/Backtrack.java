package dev.redline.module.combat;

import dev.redline.Redline;
import dev.redline.event.Priority;
import dev.redline.event.events.AttackEvent;
import dev.redline.event.events.PacketEvent;
import dev.redline.event.events.RenderWorldEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.mixin.ClientboundMoveEntityPacketAccessor;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.ui.click.Glass;
import dev.redline.util.PacketUtil;
import dev.redline.util.Targets;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundEntityPositionSyncPacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.server.RunningOnDifferentThreadException;
import net.minecraft.world.entity.LivingEntity;

import java.util.Comparator;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Keeps a target where it was a moment ago: incoming packets are held for {@code MinDelay}–{@code MaxDelay}
 * ms while you fight, so the target you see (and hit) is its position from that long ago — hits it from
 * where it's already left.
 * <ul>
 *   <li>{@code Mode} Entity: only the target's movement packets are held; everything else (including an
 *   anti-cheat's ping/pong) arrives on time, so the server knows you've been told the newer position.
 *   All: every incoming packet is held, in order — to the server you just look laggy, consistently.</li>
 *   <li>{@code OnlyWhileFighting}: only within {@code FightWindow} ms of your last hit. Released at once
 *   when the target leaves {@code Range}, you get hurt ({@code FlushOnHurt}), or the module turns off.</li>
 * </ul>
 * <b>Ghost</b> always holds everything ({@code All}): an anti-cheat that pings you (transactions) then sees
 * you acknowledge the target's new position only when you'd also have received it — you look laggy, not
 * like you hit somewhere you'd been told it had left. <b>Blatant</b> lets you pick.
 * <p>
 * Held packets are released in arrival order, on the game thread.
 */
public final class Backtrack extends Module {
	public enum Mode { Entity, All }

	private final EnumSetting<Mode> mode = blatantOnly(choice("Mode",
		"Entity: hold only the target's movement. All: hold every incoming packet (looks like lag)", Mode.Entity));
	private final NumberSetting minDelay = number("MinDelay", "Shortest hold, ms (rolled each time a hold starts)", 100, 0, 1000, 10);
	private final NumberSetting maxDelay = number("MaxDelay", "Longest hold, ms", 200, 0, 10000, 50);
	private final NumberSetting range = number("Range", "Hold while the target is within this distance, blocks", 6.0, 2.0, 12.0, 0.5);
	private final BoolSetting onlyWhileFighting = bool("OnlyWhileFighting", "Only shortly after you hit something", true);
	private final NumberSetting fightWindow = when(onlyWhileFighting::isOn,
		number("FightWindow", "How long after your last hit to keep holding, ms", 800, 100, 5000, 50));
	private final BoolSetting flushOnHurt = bool("FlushOnHurt", "Release everything when you take damage (no delayed knockback)", true);
	private final BoolSetting showTarget = bool("ShowTarget", "Outline the target while holding", true);
	private final Targets targets = targets(true, false, false);

	private record Held(Packet<?> packet, long releaseAt) {
	}

	private final ConcurrentLinkedQueue<Held> queue = new ConcurrentLinkedQueue<>();
	/** Read on the network thread: the entity whose movement is held (-1 = none), and whether holding at all. */
	private volatile int targetId = -1;
	private volatile boolean holding;
	private volatile long delay;
	private long lastHit;
	private LivingEntity target;
	private ClientPacketListener connection;

	public Backtrack() {
		super("Backtrack", "Holds a target's position a moment in the past", Category.Combat, Style.Ghost, Style.Blatant);
		on(PacketEvent.Receive.class, this::onReceive, Priority.LOWEST);
		on(TickEvent.Pre.class, e -> tick(mc.player), Priority.HIGHEST);
		on(TickEvent.Any.class, e -> release(false));
		on(RenderWorldEvent.class, e -> {
			release(false);
			LivingEntity current = target;
			if (showTarget.isOn() && holding && current != null) {
				Gizmos.cuboid(current.getBoundingBox(), GizmoStyle.stroke(Glass.ACCENT, 1.5f));
			}
		});
		on(AttackEvent.Post.class, e -> lastHit = System.currentTimeMillis());
	}

	@Override
	protected void onEnable() {
		queue.clear();
		holding = false;
		targetId = -1;
		target = null;
		lastHit = 0;
	}

	@Override
	protected void onDisable() {
		holding = false;
		targetId = -1;
		release(true);
	}

	private void tick(LocalPlayer player) {
		if (mc.getConnection() != connection) {
			queue.clear(); // packets of a previous connection
			connection = mc.getConnection();
		}
		boolean fighting = !onlyWhileFighting.isOn() || System.currentTimeMillis() - lastHit <= fightWindow.getInt();
		if (flushOnHurt.isOn() && player.hurtTime > 0 && holding) {
			stop();
			return;
		}
		LivingEntity next = fighting ? targets.inRange(player, range.getDouble()).stream()
			.min(Comparator.comparingDouble(e -> e.distanceToSqr(player))).orElse(null) : null;
		if (next == null) {
			if (holding) {
				stop();
			}
			return;
		}
		if (next != target) {
			release(true); // a new target starts from where it really is
			int lo = Math.min(minDelay.getInt(), maxDelay.getInt());
			int hi = Math.max(minDelay.getInt(), maxDelay.getInt());
			delay = lo == hi ? lo : ThreadLocalRandom.current().nextInt(lo, hi + 1);
		}
		target = next;
		targetId = next.getId();
		holding = true;
	}

	private void stop() {
		holding = false;
		targetId = -1;
		target = null;
		release(true);
	}

	/** Network thread: hold the packets this mode holds. */
	private void onReceive(PacketEvent.Receive event) {
		if (!holding || event.isCancelled()) {
			return;
		}
		Packet<?> packet = event.packet();
		if (effectiveMode() == Mode.Entity && entityOf(packet) != targetId) {
			return;
		}
		event.cancel();
		queue.add(new Held(packet, System.currentTimeMillis() + delay));
	}

	private Mode effectiveMode() {
		return style() == Style.Ghost ? Mode.All : mode.get();
	}

	/** The entity a movement packet moves, or -1 for any other packet. */
	private static int entityOf(Packet<?> packet) {
		if (packet instanceof ClientboundMoveEntityPacket move) {
			return ((ClientboundMoveEntityPacketAccessor) move).redline$getEntityId();
		}
		if (packet instanceof ClientboundTeleportEntityPacket teleport) {
			return teleport.id();
		}
		if (packet instanceof ClientboundEntityPositionSyncPacket sync) {
			return sync.id();
		}
		return -1;
	}

	/** Game thread: hand over packets whose time has come (or all of them), in arrival order. */
	@SuppressWarnings({"unchecked", "rawtypes"})
	private void release(boolean all) {
		ClientPacketListener listener = mc.getConnection();
		long now = System.currentTimeMillis();
		Held head;
		while ((head = queue.peek()) != null && (all || head.releaseAt() <= now)) {
			queue.poll();
			if (listener == null) {
				continue;
			}
			try {
				((Packet) head.packet()).handle(listener);
			} catch (RunningOnDifferentThreadException expected) {
				// vanilla re-queued it onto the game thread
			} catch (RuntimeException e) {
				Redline.LOGGER.warn("Backtrack: held {} failed", PacketUtil.id(head.packet()), e);
			}
		}
	}

	@Override
	public String hudInfo() {
		return effectiveMode().name() + " " + minDelay.getInt() + "-" + maxDelay.getInt() + "ms";
	}
}
