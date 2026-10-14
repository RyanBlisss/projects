package dev.redline.setting;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * A number within {@code [min, max]}, snapped to a multiple of {@code step} from {@code min}.
 * <p>
 * The step defines the precision: {@code step = 0.01} gives two decimals everywhere (chat, HUD, config).
 * {@code .set <module> <setting> ++} / {@code --} moves by exactly one step, for fine threshold searches.
 */
public final class NumberSetting extends Setting<Double> {
	private final double min;
	private final double max;
	private final double step;
	private final int decimals;

	public NumberSetting(String name, String description, double defaultValue, double min, double max, double step) {
		super(name, description, defaultValue);
		if (min > max || step <= 0) {
			throw new IllegalArgumentException("Invalid range for setting " + name);
		}
		this.min = min;
		this.max = max;
		this.step = step;
		this.decimals = Math.max(0, BigDecimal.valueOf(step).stripTrailingZeros().scale());
		set(validate(defaultValue));
	}

	@Override
	protected Double validate(Double newValue) {
		double clamped = Math.clamp(newValue, min, max);
		double snapped = min + Math.round((clamped - min) / step) * step;
		// Round to the step's precision so 0.1 + 0.2 shows as 0.30, not 0.30000000000000004.
		double rounded = BigDecimal.valueOf(snapped).setScale(decimals, RoundingMode.HALF_UP).doubleValue();
		return Math.clamp(rounded, min, max);
	}

	@Override
	public void parse(String input) {
		String trimmed = input.trim();
		if (trimmed.equals("++")) {
			set(get() + step);
			return;
		}
		if (trimmed.equals("--")) {
			set(get() - step);
			return;
		}

		double parsed;
		try {
			parsed = Double.parseDouble(trimmed);
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException("'" + input + "' is not a number");
		}
		if (!Double.isFinite(parsed) || parsed < min || parsed > max) {
			throw new IllegalArgumentException("Must be between " + format(min) + " and " + format(max));
		}
		set(parsed);
	}

	public double getDouble() {
		return get();
	}

	public float getFloat() {
		return get().floatValue();
	}

	public int getInt() {
		return (int) Math.round(get());
	}

	public double min() {
		return min;
	}

	public double max() {
		return max;
	}

	public double step() {
		return step;
	}

	@Override
	public String display() {
		return format(get());
	}

	@Override
	public String typeHint() {
		return format(min) + " – " + format(max) + ", step " + BigDecimal.valueOf(step).stripTrailingZeros().toPlainString();
	}

	private String format(double value) {
		return BigDecimal.valueOf(value).setScale(decimals, RoundingMode.HALF_UP).toPlainString();
	}

	@Override
	public JsonElement toJson() {
		return new JsonPrimitive(get());
	}

	@Override
	public void fromJson(JsonElement json) {
		set(json.getAsDouble());
	}
}
