package dev.redline.setting;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * One of a fixed set of options. Constants are shown by their Java name, so name them for
 * display (e.g. {@code enum Mode { Vanilla, Motion }}). Parsing is case-insensitive.
 */
public final class EnumSetting<E extends Enum<E>> extends Setting<E> {
	private final E[] values;

	public EnumSetting(String name, String description, E defaultValue) {
		super(name, description, defaultValue);
		this.values = defaultValue.getDeclaringClass().getEnumConstants();
	}

	public boolean is(E value) {
		return get() == value;
	}

	/** Moves to the next ({@code +1}) or previous ({@code -1}) option, wrapping around. */
	public void cycle(int direction) {
		int next = Math.floorMod(get().ordinal() + direction, values.length);
		set(values[next]);
	}

	@Override
	public void parse(String input) {
		String trimmed = input.trim();
		for (E value : values) {
			if (value.name().equalsIgnoreCase(trimmed)) {
				set(value);
				return;
			}
		}
		throw new IllegalArgumentException("Expected one of: " + typeHint());
	}

	@Override
	public String display() {
		return get().name();
	}

	@Override
	public String typeHint() {
		return Arrays.stream(values).map(Enum::name).collect(Collectors.joining(" / "));
	}

	@Override
	public JsonElement toJson() {
		return new JsonPrimitive(raw().name());
	}

	@Override
	public void fromJson(JsonElement json) {
		parse(json.getAsString());
	}
}
