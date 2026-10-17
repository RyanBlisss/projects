package dev.redline.module.combat;

import dev.redline.Redline;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import java.util.regex.Pattern;

/**
 * Keeps every targeting module (KillAura, AimBot, TriggerBot, the auras, ...) off fake players: NPCs and
 * the bots anti-cheats spawn to catch auras. Each check can be switched on or off, so you can see which
 * ones your server's bots trip.
 */
public final class AntiBot extends Module {
	private static final Pattern VALID_NAME = Pattern.compile("[A-Za-z0-9_]{3,16}");

	private final BoolSetting tabList = bool("TabList", "Not in the tab list (most NPC/bot plugins don't add them)", true);
	private final BoolSetting nameCheck = bool("NameCheck", "Name isn't a valid Minecraft name (3–16 letters, digits or _)", true);
	private final BoolSetting duplicate = bool("Duplicate", "Several entities share the name", true);
	private final NumberSetting minAge = number("MinAge", "Ignore players that appeared less than this long ago, ticks (0 = off)", 10, 0, 200, 1);
	private final BoolSetting noGameMode = bool("NoGameMode", "Tab entry has no game mode", false);
	private final BoolSetting zeroPing = bool("ZeroPing", "Tab entry shows 0 ms ping (some real players do too)", false);

	public AntiBot() {
		super("AntiBot", "Ignores fake players and NPCs as targets", Category.Combat, Style.Ghost);
	}

	/** Whether {@code entity} looks like a bot — always false while AntiBot is off. */
	public static boolean isBot(Entity entity) {
		AntiBot module = Redline.modules().get(AntiBot.class);
		return module != null && module.isEnabled() && entity instanceof Player player && module.check(player);
	}

	private boolean check(Player player) {
		Minecraft mc = Minecraft.getInstance();
		if (player == mc.player) {
			return false;
		}
		String name = player.getGameProfile().name();
		if (nameCheck.isOn() && !VALID_NAME.matcher(name).matches()) {
			return true;
		}
		if (minAge.getInt() > 0 && player.tickCount < minAge.getInt()) {
			return true;
		}
		PlayerInfo info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(player.getUUID());
		if (tabList.isOn() && info == null) {
			return true;
		}
		if (info != null && ((noGameMode.isOn() && info.getGameMode() == null) || (zeroPing.isOn() && info.getLatency() == 0))) {
			return true;
		}
		if (duplicate.isOn()) {
			int same = 0;
			for (Player other : mc.level.players()) {
				if (other.getGameProfile().name().equals(name) && ++same > 1) {
					return true;
				}
			}
		}
		return false;
	}
}
