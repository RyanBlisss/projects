package dev.redline.setting;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.mojang.blaze3d.platform.InputConstants;

import java.util.Locale;

/**
 * A keyboard key, stored by its vanilla name ({@code key.keyboard.g}).
 * Accepts short names in commands: {@code g}, {@code f6}, {@code right.shift}, {@code keypad.1}, or {@code none}.
 * 26.3 uses SDL scancodes, so always go through {@link InputConstants} rather than raw key numbers.
 */
public final class KeySetting extends Setting<InputConstants.Key> {
	private static final String KEYBOARD_PREFIX = "key.keyboard.";

	public KeySetting(String name, String description, InputConstants.Key defaultValue) {
		super(name, description, defaultValue);
	}

	public boolean isBound() {
		return !get().equals(InputConstants.UNKNOWN);
	}

	public boolean matches(InputConstants.Key key) {
		return isBound() && get().equals(key);
	}

	@Override
	public void parse(String input) {
		String name = input.trim().toLowerCase(Locale.ROOT);
		if (name.equals("none") || name.equals("unbind") || name.isEmpty()) {
			set(InputConstants.UNKNOWN);
			return;
		}

		String fullName = name.startsWith("key.") ? name : KEYBOARD_PREFIX + name;
		InputConstants.Key key;
		try {
			key = InputConstants.getKey(fullName);
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException("Unknown key '" + input + "' (examples: g, f6, right.shift, keypad.1, none)");
		}
		set(key);
	}

	@Override
	public String display() {
		if (!isBound()) {
			return "none";
		}
		String name = get().getName();
		return name.startsWith(KEYBOARD_PREFIX) ? name.substring(KEYBOARD_PREFIX.length()) : name;
	}

	@Override
	public String typeHint() {
		return "key name (g, f6, right.shift, ...) or none";
	}

	@Override
	public JsonElement toJson() {
		return new JsonPrimitive(get().getName());
	}

	@Override
	public void fromJson(JsonElement json) {
		parse(json.getAsString());
	}
}
