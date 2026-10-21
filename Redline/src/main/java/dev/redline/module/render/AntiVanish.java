package dev.redline.module.render;

import dev.redline.event.events.RenderWorldEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.ui.Notifications;
import dev.redline.util.ChatUtil;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Reveals players you're not meant to see — the ones the server DOES send but that don't look like ordinary
 * players. A player the server hides completely (a real vanish) is never sent to your client and can't be
 * found from here, and whether someone unseen is watching you can't be known either; what shows up is:
 * <ul>
 *   <li><b>invisible</b>: players with the invisibility effect or flag (drawn through walls, boxed and named),</li>
 *   <li><b>spectator</b>: players in spectator mode, by their entity or the tab list's game mode,</li>
 *   <li><b>no tab entry</b>: a player in the world with no tab-list entry — typically a fake player or NPC
 *   (an anti-cheat's bait, or a plugin's), the kind that gets mistaken for a real player.</li>
 * </ul>
 * New finds raise a notification once. The tab list is also checked for spectators that aren't in view.
 */
public final class AntiVanish extends Module {
	private final BoolSetting invisible = bool("Invisible", "Reveal invisible players", true);
	private final BoolSetting spectators = bool("Spectators", "Reveal players in spectator mode", true);
	private final BoolSetting noTabEntry = bool("NoTabEntry", "Reveal players that have no tab-list entry (fake players / NPCs)", true);
	private final BoolSetting tabListSpectators = bool("TabListSpectators", "Also report tab-list spectators that aren't near you (no entity to draw)", true);
	private final NumberSetting range = number("Range", "Only within this distance, blocks", 128, 8, 512, 1);
	private final BoolSetting alerts = bool("Alerts", "Notification when a new one shows up", true);
	private final BoolSetting chat = bool("Chat", "Also print finds in chat", false);
	private final NumberSetting lineWidth = number("LineWidth", "Box line thickness", 2.0, 0.5, 6.0, 0.5);
	private final NumberSetting scale = number("Scale", "Label size", 0.6, 0.2, 3.0, 0.05);

	/** A find: the player and why. */
	public record Find(Player player, List<String> reasons) {
	}

	private static final int COLOR = 0xFFE5C07B;

	private volatile List<Find> finds = List.of();
	/** "uuid:reason" already announced, so each find is announced once. */
	private final Set<String> announced = new HashSet<>();

	public AntiVanish() {
		super("AntiVanish", "Shows invisible, spectator and fake players", Category.Render, Style.Ghost);
		on(TickEvent.Post.class, e -> scan());
		on(RenderWorldEvent.class, this::render);
	}

	@Override
	protected void onEnable() {
		announced.clear();
		finds = List.of();
	}

	/** Why {@code player} counts as hidden or fake, in the order invisible, spectator, no tab entry (empty = ordinary). */
	public static List<String> reasons(Player player, boolean invisible, boolean spectators, boolean noTabEntry) {
		List<String> reasons = new ArrayList<>();
		var connection = net.minecraft.client.Minecraft.getInstance().getConnection();
		if (invisible && player.isInvisible()) {
			reasons.add("invisible");
		}
		if (spectators) {
			PlayerInfo info = connection == null ? null : connection.getPlayerInfo(player.getUUID());
			if (player.isSpectator() || info != null && info.getGameMode() == GameType.SPECTATOR) {
				reasons.add("spectator");
			}
		}
		if (noTabEntry && connection != null && connection.getPlayerInfo(player.getUUID()) == null) {
			reasons.add("no tab entry");
		}
		return reasons;
	}

	private void scan() {
		if (mc.player == null || mc.level == null) {
			return;
		}
		List<Find> found = new ArrayList<>();
		Set<UUID> inWorld = new HashSet<>();
		double max = range.getDouble() * range.getDouble();
		for (Player player : mc.level.players()) {
			inWorld.add(player.getUUID());
			if (player == mc.player || player.distanceToSqr(mc.player) > max) {
				continue;
			}
			List<String> reasons = reasons(player, invisible.isOn(), spectators.isOn(), noTabEntry.isOn());
			if (!reasons.isEmpty()) {
				found.add(new Find(player, reasons));
				announce(player.getUUID(), player.getGameProfile().name(), reasons, player.distanceTo(mc.player));
			}
		}
		if (tabListSpectators.isOn() && mc.getConnection() != null) {
			for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) {
				if (info.getGameMode() == GameType.SPECTATOR && !info.getProfile().id().equals(mc.player.getUUID()) && !inWorld.contains(info.getProfile().id())) {
					announce(info.getProfile().id(), info.getProfile().name(), List.of("spectator (tab list, not in view)"), -1);
				}
			}
		}
		finds = found;
	}

	private void announce(UUID id, String name, List<String> reasons, float distance) {
		for (String reason : reasons) {
			if (announced.add(id + ":" + reason)) {
				String text = name + ": " + reason + (distance >= 0 ? " · " + Math.round(distance) + "m" : "");
				if (alerts.isOn()) {
					Notifications.info("AntiVanish", text);
				}
				if (chat.isOn()) {
					ChatUtil.info("AntiVanish: " + text);
				}
			}
		}
	}

	private void render(RenderWorldEvent event) {
		for (Find find : finds) {
			Player player = find.player();
			if (!player.isAlive()) {
				continue;
			}
			Vec3 offset = player.getPosition(event.partialTick()).subtract(player.position());
			Gizmos.cuboid(player.getBoundingBox().move(offset), GizmoStyle.stroke(COLOR, lineWidth.getFloat())).setAlwaysOnTop();
			Vec3 at = player.getPosition(event.partialTick()).add(0, player.getBbHeight() + 0.5, 0);
			Gizmos.billboardText(player.getGameProfile().name() + " (" + String.join(", ", find.reasons()) + ")", at,
				TextGizmo.Style.forColorAndCentered(COLOR).withScale(scale.getFloat())).setAlwaysOnTop();
		}
	}

	@Override
	public String hudInfo() {
		int count = finds.size();
		return count == 0 ? null : String.valueOf(count);
	}
}
