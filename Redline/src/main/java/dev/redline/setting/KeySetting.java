package dev.redline.setting;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.mojang.blaze3d.platform.InputConstants;

import java.util.Locale;

/**
 * A keyboard key or a mouse button, stored by its vanilla name ({@code key.keyboard.g}, {@code key.mouse.4}).
 * Accepts short names in commands: {@code g}, {@code f6}, {@code right.shift}, {@code keypad.1}, mouse buttons
 * as {@code mouse.4}, {@code mouse4} or {@code mouse.middle}, or {@code none}. Mouse binds are for the middle and
 * side buttons: left and right click are the game's own and the menu's.
 * 26.3 uses SDL scancodes, so always go through {@link InputConstants} rather than raw key numbers.
 */
public final class KeySetting extends Setting<InputConstants.Key> {
	private static final String KEYBOARD_PREFIX = "key.keyboard.";
	private static final String MOUSE_PREFIX = "key.mouse.";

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

		String fullName;
		if (name.startsWith("key.")) {
			fullName = name;
		} else if (name.startsWith("mouse")) {
			String button = name.substring("mouse".length()).replaceFirst("^[.\\-_ ]", ""); // mouse4, mouse.4, mouse middle
			fullName = MOUSE_PREFIX + button;
		} else {
			fullName = KEYBOARD_PREFIX + name;
		}
		InputConstants.Key key;
		try {
			key = InputConstants.getKey(fullName);
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException("Unknown key '" + input + "' (examples: g, f6, right.shift, keypad.1, mouse.4, mouse.middle, none)");
		}
		set(key);
	}

	@Override
	public String display() {
		if (!isBound()) {
			return "none";
		}
		String name = get().getName();
		if (name.startsWith(MOUSE_PREFIX)) {
			return "mouse." + name.substring(MOUSE_PREFIX.length());
		}
		return name.startsWith(KEYBOARD_PREFIX) ? name.substring(KEYBOARD_PREFIX.length()) : name;
	}

	@Override
	public String typeHint() {
		return "key name (g, f6, right.shift, ...), mouse button (mouse.4, mouse.middle) or none";
	}

	@Override
	public JsonElement toJson() {
		return new JsonPrimitive(raw().getName());
	}

	@Override
	public void fromJson(JsonElement json) {
		parse(json.getAsString());
	}
}
