package dev.redline.config;

import dev.redline.Redline;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.Setting;

import java.util.Map;

import static java.util.Map.entry;

/**
 * Built-in presets. {@link #applyGhost()} is the "preferred ghost" config — built to look human:
 * <ul>
 *   <li>every module that can be Ghost is switched to Ghost,</li>
 *   <li>Blatant-only modules that are on are turned off (nothing is turned on),</li>
 *   <li>the settings anti-cheats measure — aim and turn speeds, reaction delays, click rates, rotation
 *   return — get conservative, human-range values.</li>
 * </ul>
 * Your binds and module on/off states (apart from blatant ones) are kept.
 */
public final class Presets {
	private Presets() {
	}

	private static final Map<String, Map<String, String>> GHOST = Map.ofEntries(
		// Aiming and clicking: slow turns, human reaction times and click rates.
		entry("KillAura", Map.of("Range", "3.00", "FOV", "60", "AimSpeed", "5.0", "Timing", "Cooldown", "Cooldown", "0.95")),
		entry("MultiAura", Map.of("AimSpeed", "5.0", "Cooldown", "0.95")),
		entry("AimBot", Map.of("FOV", "60", "MinSpeed", "2.0", "MaxSpeed", "3.5", "Activation", "Clicking", "AimAt", "Best",
			"Smoothing", "EaseOut", "JitterYaw", "0.30", "JitterPitch", "0.20")),
		entry("BowAimbot", Map.of("FOV", "45", "Speed", "4")),
		entry("TriggerBot", Map.of("Charge", "95", "MinDelay", "90", "MaxDelay", "190", "HitChance", "90", "CritTiming", "Off")),
		entry("AutoClicker", Map.of("MinCPS", "8.0", "MaxCPS", "11.0", "OnEntities", "true", "OnBlocks", "false", "OnAir", "false")),
		entry("Velocity", Map.of("Chance", "80")),
		// Macros: delays a hand could manage.
		entry("CrystalAura", Map.of("ReactionMin", "2", "ReactionMax", "5")),
		entry("AnchorAura", Map.of("ReactionMin", "2", "ReactionMax", "5")),
		entry("BedAura", Map.of("ReactionMin", "2", "ReactionMax", "5")),
		entry("TNTAura", Map.of("ReactionMin", "2", "ReactionMax", "5")),
		entry("Surround", Map.of("MinDelay", "2", "MaxDelay", "4", "TurnSpeed", "25")),
		entry("AutoTrap", Map.of("MinDelay", "2", "MaxDelay", "4", "TurnSpeed", "25")),
		entry("HoleFill", Map.of("MinDelay", "2", "MaxDelay", "4", "TurnSpeed", "25")),
		entry("AutoWeb", Map.of("MinDelay", "2", "MaxDelay", "4", "TurnSpeed", "25")),
		entry("AutoTotem", Map.of("MinDelay", "3", "MaxDelay", "7")),
		entry("AutoArmor", Map.of("MinDelay", "3", "MaxDelay", "7")),
		entry("AutoSoup", Map.of("MinDelay", "2", "MaxDelay", "5")),
		entry("AutoPot", Map.of("TurnSpeed", "25")),
		entry("WindJump", Map.of("TurnSpeed", "30")),
		entry("PearlCatcher", Map.of("AimSpeed", "45")),
		entry("PearlMacro", Map.of("SwitchBackDelay", "2")),
		entry("AutoStun", Map.of("SwitchBackDelay", "2")),
		entry("AutoMace", Map.of("MinSwitchBack", "3", "MaxSwitchBack", "7", "TurnSpeed", "30")),
		entry("ManXP", Map.of("Interval", "3")),
		entry("AutoXP", Map.of("Interval", "3")),
		// Movement and world: barely past vanilla.
		entry("Speed", Map.of("AirBoost", "1.00")),
		entry("NoSlow", Map.of("ItemSpeed", "0.25")),
		entry("Scaffold", Map.of("Eagle", "true", "AimSpeed", "22", "MinDelay", "2", "MaxDelay", "4")),
		entry("FastPlace", Map.of("Delay", "3")),
		entry("FastBreak", Map.of("BreakDelay", "3")),
		entry("PingSpoof", Map.of("MinDelay", "40", "MaxDelay", "90")),
		// Client: hold silent rotations a moment and ease back; tell servers you're vanilla.
		entry("Rotations", Map.of("Hold", "4", "ReturnSpeed", "25", "SmoothCamera", "true")),
		entry("ClientBrand", Map.of("Brand", "vanilla"))
	);

	/** What applying a preset changed. */
	public record Result(int switchedToGhost, int turnedOff, int settingsChanged) {
	}

	public static Result applyGhost() {
		int ghosted = 0;
		int off = 0;
		int changed = 0;
		for (Module module : Redline.modules().all()) {
			if (module.isDualStyle() && module.style() != Style.Ghost) {
				module.getSetting("Style").parse(Style.Ghost.name());
				ghosted++;
			} else if (!module.isDualStyle() && module.style() == Style.Blatant && module.isEnabled() && module.category() != Category.Client) {
				module.setEnabled(false);
				off++;
			}
			for (Map.Entry<String, String> value : GHOST.getOrDefault(module.name(), Map.of()).entrySet()) {
				Setting<?> setting = module.getSetting(value.getKey());
				if (setting == null) {
					continue;
				}
				try {
					String before = setting.display();
					setting.parse(value.getValue());
					if (!before.equals(setting.display())) {
						changed++;
					}
				} catch (IllegalArgumentException e) {
					Redline.LOGGER.warn("Ghost preset: {}.{} = {} rejected: {}", module.name(), value.getKey(), value.getValue(), e.getMessage());
				}
			}
		}
		Redline.config().save();
		return new Result(ghosted, off, changed);
	}
}
