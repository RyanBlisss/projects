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
import java.util.Map;

/**
 * Persists module state, binds and settings to {@code config/redline.json}:
 * <pre>{@code
 * {
 *   "version": 1,
 *   "modules": {
 *     "Speed": { "enabled": false, "bind": "key.keyboard.v", "settings": { "Multiplier": 1.4 } }
 *   }
 * }
 * }</pre>
 * Unknown modules/settings are ignored and bad values fall back to defaults, so the file can be
 * edited by hand and survives adding or renaming settings.
 */
public final class ConfigManager {
	private static final int VERSION = 1;
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	private final Path file;
	private final ModuleManager modules;
	private boolean loading;
	private volatile boolean readOnly;

	/** While read-only, {@link #save()} does nothing (dev test harness). */
	public void setReadOnly(boolean readOnly) {
		this.readOnly = readOnly;
	}

	public ConfigManager(Path file, ModuleManager modules) {
		this.file = file;
		this.modules = modules;
	}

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

		loading = true;
		try {
			JsonObject modulesJson = root.has("modules") ? root.getAsJsonObject("modules") : new JsonObject();
			for (Map.Entry<String, JsonElement> entry : modulesJson.entrySet()) {
				Module module = modules.get(entry.getKey());
				if (module == null || !entry.getValue().isJsonObject()) {
					continue;
				}
				loadModule(module, entry.getValue().getAsJsonObject());
			}
		} finally {
			loading = false;
		}
		Redline.LOGGER.info("Loaded config from {}", file);
	}

	private void loadModule(Module module, JsonObject json) {
		if (json.has("settings") && json.get("settings").isJsonObject()) {
			for (Map.Entry<String, JsonElement> entry : json.getAsJsonObject("settings").entrySet()) {
				Setting<?> setting = module.getSetting(entry.getKey());
				if (setting != null) {
					loadSetting(module, setting, entry.getValue());
				}
			}
		}
		if (json.has("bind")) {
			loadSetting(module, module.bind(), json.get("bind"));
		}
		// Enable last, so onEnable sees the loaded settings.
		if (json.has("enabled") && module.persistsEnabled()) {
			module.setEnabled(json.get("enabled").getAsBoolean());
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

	public void save() {
		if (loading || readOnly) {
			return;
		}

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

		JsonObject root = new JsonObject();
		root.addProperty("version", VERSION);
		root.add("modules", modulesJson);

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
