package dev.redline.module.client;

import dev.redline.event.Priority;
import dev.redline.event.events.PacketEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.ui.Notifications;
import dev.redline.util.ChatUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.item.Items;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * Tells you when the server set you back (a "lagback"): an anti-cheat rejected your movement and teleported
 * you to where it last agreed you were. Detected from the server's position packets: a setback puts you back
 * where you already were (within {@code Tolerance} of one of your positions from the last 2 s, up to
 * {@code MaxDistance} away), while a pearl, /tp or portal sends you somewhere new — those are left alone.
 * By default your own pearls count like any other teleport: a setback right after a pearl would otherwise hide
 * behind it. {@code IgnoreOwnPearls} skips teleports soon after you throw a pearl (or while one of yours is in
 * flight), for when a pearl landing where you were reads as a false alarm.
 * Shows how far you were pulled and how many setbacks in the last 10 s.
 */
public final class LagbackAlert extends Module {
	private final NumberSetting maxDistance = number("MaxDistance", "Teleports up to this far count as a lagback; longer ones are /tp, portals...", 12, 1, 64, 1);
	private final NumberSetting minDistance = number("MinDistance", "Ignore corrections smaller than this, blocks", 0.0, 0.0, 2.0, 0.05);
	private final NumberSetting tolerance = number("Tolerance", "How close to one of your recent positions a setback lands, blocks", 0.5, 0.05, 2.0, 0.05);
	private final BoolSetting ignoreOwnPearls = bool("IgnoreOwnPearls",
		"Off: a teleport back to where you were counts even right after your own pearl (a setback can hide behind one). On: skip those", false);
	private final BoolSetting chat = bool("Chat", "Also print it in chat", false);

	/** Your positions over the last 2 s, newest last. */
	private final ArrayDeque<Vec3> trail = new ArrayDeque<>();
	/** Until when a teleport is your own pearl landing: a short window after each throw, and while one flies. */
	private volatile long pearlWindowEnd;

	private final ArrayDeque<Long> recent = new ArrayDeque<>();
	/** Lagbacks seen since the game started (tests and the Flatline probe read it). */
	private static int total;

	public static int total() {
		return total;
	}

	public LagbackAlert() {
		super("LagbackAlert", "Notifies you when the server sets you back", Category.Client, Style.Ghost);
		on(TickEvent.Post.class, e -> {
			for (Entity entity : mc.level.entitiesForRendering()) {
				if (entity instanceof ThrownEnderpearl pearl && pearl.getOwner() == mc.player) {
					pearlWindowEnd = Math.max(pearlWindowEnd, System.currentTimeMillis() + 300);
				}
			}
			trail.addLast(mc.player.position());
			while (trail.size() > 40) {
				trail.removeFirst();
			}
		});
		// The throw itself (game thread, as it's used): a pearl thrown at your feet lands within a tick or two, so
		// it may never be seen in flight at all.
		on(PacketEvent.Send.class, e -> {
			if (e.packet() instanceof ServerboundUseItemPacket && mc.player != null && mc.player.getMainHandItem().is(Items.ENDER_PEARL)) {
				pearlWindowEnd = Math.max(pearlWindowEnd, System.currentTimeMillis() + 1500);
			}
		});
		on(PacketEvent.Receive.class, e -> {
			if (e.packet() instanceof ClientboundPlayerPositionPacket packet) {
				// Network thread: compare on the game thread, before vanilla's own handler (queued after this) moves you.
				mc.execute(() -> check(packet));
			}
		}, Priority.LOWEST);
		setEnabled(true); // on by default (after the listeners exist, or they'd never subscribe); the config can turn it off
	}

	private void check(ClientboundPlayerPositionPacket packet) {
		LocalPlayer player = mc.player;
		if (player == null || player.tickCount < 40) {
			return; // joining or respawning
		}
		Vec3 to = PositionMoveRotation.calculateAbsolute(PositionMoveRotation.of(player), packet.change(), packet.relatives()).position();
		double distance = to.distanceTo(player.position());
		if (distance > maxDistance.getDouble() || distance < minDistance.getDouble()) {
			return;
		}
		if (ignoreOwnPearls.isOn() && System.currentTimeMillis() < pearlWindowEnd) {
			return; // your own pearl landing, not a setback
		}
		double tol = tolerance.getDouble();
		if (trail.stream().noneMatch(p -> p.distanceToSqr(to) <= tol * tol)) {
			return; // somewhere you haven't just been: a pearl, /tp or the like, not a setback
		}
		total++;
		long now = System.currentTimeMillis();
		recent.addLast(now);
		while (!recent.isEmpty() && now - recent.peekFirst() > 10_000) {
			recent.removeFirst();
		}
		String text = String.format(Locale.ROOT, "Set back %.2f blocks", distance) + (recent.size() > 1 ? " · " + recent.size() + "× in 10 s" : "");
		Notifications.info("Lagback", text);
		if (chat.isOn()) {
			ChatUtil.info("Lagback: " + text);
		}
	}
}
