package dev.redline.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.redline.Redline;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.setting.Setting;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Anti-cheat targets for testing several anti-cheats on your own server: each one is a name you pick
 * (e.g. the AC you're running right now), an optional profile it loads, and caps it puts on settings.
 * <ul>
 *   <li>{@code limits}: "Module.Setting" → max, e.g. {@code "KillAura.Range": 3.0}. Applied when values are
 *   read, never saved over yours — select "none" and your own values are back.</li>
 *   <li>{@code allowBlatant} false: dual-style modules run as Ghost, blatant-only modules are held off
 *   (they stay on in your config and start when you allow blatant or pick another target).</li>
 * </ul>
 * Nothing is detected automatically and nothing ships pre-filled: you choose the target and write its
 * limits ({@code .ac}), stored in {@code redline.json} next to the profiles.
 */
public final class AntiCheats implements Setting.Limiter {
	public static final class Target {
		public String profile = "";
		public boolean allowBlatant;
		final Map<String, Double> limits = new LinkedHashMap<>();

		public String profile() {
			return profile;
		}

		public boolean allowBlatant() {
			return allowBlatant;
		}

		public Map<String, Double> limits() {
			return limits;
		}
	}

	private final Map<String, Target> targets = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	private volatile Target active;
	private String activeName = "";

	// ---- limiting -----------------------------------------------------------

	@Override
	@SuppressWarnings("unchecked")
	public <T> T limit(Setting<T> setting, T value) {
		Target target = active;
		if (target == null) {
			return value;
		}
		if (setting instanceof NumberSetting) {
			Double max = target.limits.get(setting.key());
			if (max != null && (Double) value > max) {
				return (T) max;
			}
		} else if (!target.allowBlatant && value == Style.Blatant && setting instanceof EnumSetting<?> && setting.is("Style")) {
			return (T) Style.Ghost;
		}
		return value;
	}

	/** Whether {@code module} may run under the selected target (blatant-only modules need allowBlatant). */
	public boolean allows(Module module) {
		Target target = active;
		return target == null || target.allowBlatant || module.isDualStyle() || module.style() != Style.Blatant;
	}

	// ---- selection ----------------------------------------------------------

	public List<String> names() {
		return new ArrayList<>(targets.keySet());
	}

	/** The selected target's name, or "" for none. */
	public String activeName() {
		return activeName;
	}

	public Target get(String name) {
		return targets.get(name);
	}

	/** Creates (or returns) a target. */
	public Target create(String name) {
		return targets.computeIfAbsent(name, n -> new Target());
	}

	public boolean delete(String name) {
		if (targets.remove(name) == null) {
			return false;
		}
		if (name.equalsIgnoreCase(activeName)) {
			select("");
		}
		return true;
	}

	/** Selects a target ("" = none): loads its profile if it names one, then applies its limits. */
	public void select(String name) {
		Target target = name.isEmpty() ? null : targets.get(name);
		activeName = target == null ? "" : name;
		if (target != null && !target.profile.isEmpty() && Redline.config().profiles().contains(target.profile)
			&& !target.profile.equalsIgnoreCase(Redline.config().activeProfile())) {
			active = null; // load the profile unlimited; the limits apply on read anyway
			Redline.config().switchProfile(target.profile);
		}
		active = target;
		Setting.setLimiter(target == null ? null : this);
		refresh();
	}

	/** Re-applies the selected target to every module (call after changing its rules). */
	public void refresh() {
		Setting.setLimiter(active == null ? null : this);
		for (Module module : Redline.modules().all()) {
			module.refreshAllowed();
		}
	}

	// ---- json ---------------------------------------------------------------

	JsonObject toJson() {
		JsonObject json = new JsonObject();
		for (Map.Entry<String, Target> entry : targets.entrySet()) {
			Target target = entry.getValue();
			JsonObject t = new JsonObject();
			t.addProperty("profile", target.profile);
			t.addProperty("allowBlatant", target.allowBlatant);
			JsonObject limits = new JsonObject();
			target.limits.forEach(limits::addProperty);
			t.add("limits", limits);
			json.add(entry.getKey(), t);
		}
		return json;
	}

	void fromJson(JsonObject json, String selected) {
		targets.clear();
		for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
			if (!entry.getValue().isJsonObject()) {
				continue;
			}
			JsonObject t = entry.getValue().getAsJsonObject();
			Target target = new Target();
			try {
				target.profile = t.has("profile") ? t.get("profile").getAsString() : "";
				target.allowBlatant = t.has("allowBlatant") && t.get("allowBlatant").getAsBoolean();
				if (t.has("limits") && t.get("limits").isJsonObject()) {
					for (Map.Entry<String, JsonElement> limit : t.getAsJsonObject("limits").entrySet()) {
						target.limits.put(limit.getKey(), limit.getValue().getAsDouble());
					}
				}
			} catch (RuntimeException e) {
				Redline.LOGGER.warn("Bad anti-cheat target '{}' in config, skipping parts of it", entry.getKey());
			}
			targets.put(entry.getKey(), target);
		}
		Target target = selected.isEmpty() ? null : targets.get(selected);
		activeName = target == null ? "" : selected;
		active = target;
		Setting.setLimiter(target == null ? null : this);
	}
}
