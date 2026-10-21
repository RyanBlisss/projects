package dev.redline.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.redline.Redline;
import dev.redline.module.Module;
import dev.redline.module.ModuleManager;
import dev.redline.setting.Setting;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Persists module state, binds and settings to {@code config/redline.json}, in named profiles so you can
 * keep several loadouts in one file:
 * <pre>{@code
 * {
 *   "version": 2,
 *   "active": "default",
 *   "profiles": {
 *     "default": { "modules": { "Speed": { "enabled": false, "bind": "key.keyboard.v", "settings": {...} } } },
 *     "ghost":   { "modules": { ... } }
 *   }
 * }
 * }</pre>
 * The active profile is written from the live state on every {@link #save()}; the others are kept as they
 * were saved. Unknown modules/settings are ignored and bad values fall back to defaults, so the file can
 * be edited by hand and survives adding or renaming settings. A pre-v2 file (modules at the root) is read
 * as the "default" profile.
 */
public final class ConfigManager {
	private static final int VERSION = 2;
	private static final String DEFAULT = "default";
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	private final Path file;
	private final ModuleManager modules;
	private boolean loading;
	private volatile boolean readOnly;

	/** Inactive profiles, kept as their saved module trees. The active one lives in the modules themselves. */
	private final Map<String, JsonObject> profiles = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
	private String active = DEFAULT;
	private final AntiCheats antiCheats = new AntiCheats();

	public ConfigManager(Path file, ModuleManager modules) {
		this.file = file;
		this.modules = modules;
	}

	/** While read-only, nothing is written to disk (dev test harness); profiles still work in memory. */
	public void setReadOnly(boolean readOnly) {
		this.readOnly = readOnly;
	}

	// ---- loading ------------------------------------------------------------

	public void load() {
		if (!Files.exists(file)) {
			save();
			return;
		}
		JsonObject root;
		try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			root = JsonParser.parseReader(reader).getAsJsonObject();
		} catch (IOException | RuntimeException e) {
			Redline.LOGGER.error("Could not read {}, keeping defaults", file, e);
			backupBrokenFile();
			return;
		}

		profiles.clear();
		if (root.has("profiles") && root.get("profiles").isJsonObject()) {
			for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject("profiles").entrySet()) {
				if (entry.getValue().isJsonObject()) {
					profiles.put(entry.getKey(), entry.getValue().getAsJsonObject());
				}
			}
			active = root.has("active") ? root.get("active").getAsString() : DEFAULT;
		} else {
			// Pre-v2: the whole file is one profile's module tree.
			JsonObject profile = new JsonObject();
			profile.add("modules", root.has("modules") ? root.getAsJsonObject("modules") : new JsonObject());
			profiles.put(DEFAULT, profile);
			active = DEFAULT;
		}
		if (!profiles.containsKey(active)) {
			active = profiles.isEmpty() ? DEFAULT : profiles.keySet().iterator().next();
		}
		// Targets first, so blatant modules a target holds off are never started.
		antiCheats.fromJson(root.has("anticheats") && root.get("anticheats").isJsonObject() ? root.getAsJsonObject("anticheats") : new JsonObject(),
			root.has("anticheat") ? root.get("anticheat").getAsString() : "");
		applyProfile(active);
		Redline.LOGGER.info("Loaded config from {} (profile '{}')", file, active);
	}

	/** Applies a stored profile to the live modules. */
	private void applyProfile(String name) {
		JsonObject profile = profiles.get(name);
		if (profile == null) {
			return;
		}
		JsonObject modulesJson = profile.has("modules") ? profile.getAsJsonObject("modules") : new JsonObject();
		loading = true;
		try {
			for (Module module : modules.all()) {
				JsonElement entry = modulesJson.get(module.name());
				applyModule(module, entry != null && entry.isJsonObject() ? entry.getAsJsonObject() : new JsonObject());
			}
		} finally {
			loading = false;
		}
	}

	/** Loads one module from its JSON, resetting anything the profile doesn't mention to its default. */
	private void applyModule(Module module, JsonObject json) {
		JsonObject settings = json.has("settings") && json.get("settings").isJsonObject() ? json.getAsJsonObject("settings") : new JsonObject();
		for (Setting<?> setting : module.settings()) {
			if (settings.has(setting.name())) {
				loadSetting(module, setting, settings.get(setting.name()));
			} else {
				setting.reset();
			}
		}
		if (json.has("bind")) {
			loadSetting(module, module.bind(), json.get("bind"));
		} else {
			module.bind().reset();
		}
		// Enable last, so onEnable sees the loaded settings.
		if (module.persistsEnabled()) {
			// Not in this profile (e.g. a module added since it was saved): its default, like a fresh config.
			module.setEnabled(json.has("enabled") ? json.get("enabled").getAsBoolean() : module.defaultEnabled());
		}
	}

	private static void loadSetting(Module module, Setting<?> setting, JsonElement value) {
		try {
			setting.fromJson(value);
		} catch (RuntimeException e) {
			Redline.LOGGER.warn("Invalid value {} for {}.{}, using default", value, module.name(), setting.name());
			setting.reset();
		}
	}

	// ---- saving -------------------------------------------------------------

	/** The live module state as a profile's module tree. */
	private JsonObject snapshot() {
		JsonObject modulesJson = new JsonObject();
		for (Module module : modules.all()) {
			JsonObject moduleJson = new JsonObject();
			if (module.persistsEnabled()) {
				moduleJson.addProperty("enabled", module.isEnabled());
			}
			moduleJson.add("bind", module.bind().toJson());
			JsonObject settingsJson = new JsonObject();
			for (Setting<?> setting : module.settings()) {
				settingsJson.add(setting.name(), setting.toJson());
			}
			moduleJson.add("settings", settingsJson);
			modulesJson.add(module.name(), moduleJson);
		}
		JsonObject profile = new JsonObject();
		profile.add("modules", modulesJson);
		return profile;
	}

	public void save() {
		if (loading) {
			return;
		}
		profiles.put(active, snapshot()); // the active profile always reflects the live state
		writeFile();
	}

	private void writeFile() {
		if (readOnly) {
			return; // profiles still change in memory
		}
		JsonObject profilesJson = new JsonObject();
		for (Map.Entry<String, JsonObject> entry : profiles.entrySet()) {
			profilesJson.add(entry.getKey(), entry.getValue());
		}
		JsonObject root = new JsonObject();
		root.addProperty("version", VERSION);
		root.addProperty("active", active);
		root.add("profiles", profilesJson);
		root.addProperty("anticheat", antiCheats.activeName());
		root.add("anticheats", antiCheats.toJson());
		try {
			Files.createDirectories(file.getParent());
			// Write to a temp file and move it into place, so a crash mid-write can't corrupt the config.
			Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
				GSON.toJson(root, writer);
			}
			try {
				Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException e) {
			Redline.LOGGER.error("Could not save {}", file, e);
		}
	}

	// ---- profiles -----------------------------------------------------------

	public AntiCheats antiCheats() {
		return antiCheats;
	}

	/** Writes the file (e.g. after changing anti-cheat targets). */
	public void persist() {
		save();
	}

	public String activeProfile() {
		return active;
	}

	public List<String> profiles() {
		return new ArrayList<>(profiles.keySet());
	}

	/** Saves the live state as the active profile and switches to {@code name}, loading it if it exists. */
	public void switchProfile(String name) {
		save();
		active = name;
		if (profiles.containsKey(name)) {
			applyProfile(name);
		} else {
			profiles.put(name, snapshot()); // new profile: start from what's loaded now
		}
		writeFile();
	}

	/** Overwrites {@code name} with the current live state (without switching to it). */
	public void saveAs(String name) {
		profiles.put(name, snapshot());
		if (name.equalsIgnoreCase(active)) {
			active = name;
		}
		writeFile();
	}

	/** Removes a profile. The active profile can't be deleted. Returns false if it didn't exist or is active. */
	public boolean deleteProfile(String name) {
		if (name.equalsIgnoreCase(active) || !profiles.containsKey(name)) {
			return false;
		}
		profiles.remove(name);
		writeFile();
		return true;
	}

	private void backupBrokenFile() {
		try {
			Files.copy(file, file.resolveSibling(file.getFileName() + ".broken"), StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			Redline.LOGGER.error("Could not back up broken config", e);
		}
	}

	public Path file() {
		return file;
	}
}
