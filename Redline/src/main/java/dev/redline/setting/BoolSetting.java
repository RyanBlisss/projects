package dev.redline.setting;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

import java.util.Locale;

public final class BoolSetting extends Setting<Boolean> {
	public BoolSetting(String name, String description, boolean defaultValue) {
		super(name, description, defaultValue);
	}

	public boolean isOn() {
		return get();
	}

	@Override
	public void parse(String input) {
		switch (input.trim().toLowerCase(Locale.ROOT)) {
			case "true", "on", "yes", "1" -> set(true);
			case "false", "off", "no", "0" -> set(false);
			case "toggle", "!" -> set(!get());
			default -> throw new IllegalArgumentException("Expected true/false (or on/off, toggle)");
		}
	}

	@Override
	public String typeHint() {
		return "true / false / toggle";
	}

	@Override
	public JsonElement toJson() {
		return new JsonPrimitive(raw());
	}

	@Override
	public void fromJson(JsonElement json) {
		set(json.getAsBoolean());
	}
}
