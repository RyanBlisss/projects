package dev.redline.setting;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/** Free text, e.g. a comma-separated filter list. {@code .set} passes everything after the setting name. */
public final class StringSetting extends Setting<String> {
	public StringSetting(String name, String description, String defaultValue) {
		super(name, description, defaultValue);
	}

	@Override
	protected String validate(String newValue) {
		return newValue == null ? "" : newValue.trim();
	}

	@Override
	public void parse(String input) {
		set(input.equals("\"\"") ? "" : input);
	}

	@Override
	public String display() {
		return get().isEmpty() ? "\"\"" : get();
	}

	@Override
	public String typeHint() {
		return "text (\"\" for empty)";
	}

	@Override
	public JsonElement toJson() {
		return new JsonPrimitive(get());
	}

	@Override
	public void fromJson(JsonElement json) {
		set(json.getAsString());
	}
}
