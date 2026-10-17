package dev.redline.setting;

import com.google.gson.JsonElement;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * A typed, named, persistable module value.
 * <p>
 * Subclasses define validation, text parsing (for {@code .set}) and JSON (for the config).
 * Values are volatile because some are read from the network thread (e.g. Velocity).
 */
public abstract class Setting<T> {
	private final String name;
	private final String description;
	private final T defaultValue;
	private volatile T value;
	private final List<Consumer<T>> changeListeners = new ArrayList<>();
	private BooleanSupplier visibility = () -> true;
	/** "Module.Setting", set when a module adds it; what AC limits are keyed by. */
	private String key;

	/**
	 * Caps values while an anti-cheat target is selected (see {@code AntiCheats}): applied when a value is
	 * read, never stored — the config keeps your own values, and they're back once the target is off.
	 */
	public interface Limiter {
		<T> T limit(Setting<T> setting, T value);
	}

	private static volatile Limiter limiter;

	public static void setLimiter(Limiter newLimiter) {
		limiter = newLimiter;
	}

	protected Setting(String name, String description, T defaultValue) {
		this.name = name;
		this.description = description;
		this.defaultValue = defaultValue;
		this.value = defaultValue;
	}

	public String name() {
		return name;
	}

	public String description() {
		return description;
	}

	/** The value in effect: your value, capped by the selected anti-cheat target's limits. */
	public T get() {
		Limiter l = limiter;
		return l == null ? value : l.limit(this, value);
	}

	/** Your own value, ignoring limits (what the config saves). */
	public T raw() {
		return value;
	}

	/** Whether a limit is lowering this setting right now. */
	public boolean isLimited() {
		Limiter l = limiter;
		return l != null && !java.util.Objects.equals(l.limit(this, value), value);
	}

	/** Called once by the owning module. */
	public void setOwner(String module) {
		this.key = module + "." + name;
	}

	public String key() {
		return key == null ? name : key;
	}

	public T defaultValue() {
		return defaultValue;
	}

	/** Sets the value after {@link #validate validation} and notifies change listeners. */
	public void set(T newValue) {
		T validated = validate(newValue);
		if (!Objects.equals(validated, value)) {
			value = validated;
			for (Consumer<T> listener : changeListeners) {
				listener.accept(validated);
			}
		}
	}

	public void reset() {
		set(defaultValue);
	}

	/** Called whenever the value changes (e.g. to recompute cached state). */
	public Setting<T> onChange(Consumer<T> listener) {
		changeListeners.add(listener);
		return this;
	}

	/**
	 * Only show this setting (in {@code .get} and the menu) when {@code condition} holds, e.g. when a
	 * mode or style it belongs to is selected. Hidden settings keep their value and can still be {@code .set}.
	 */
	/** Adds a visibility condition; several stack (all must hold), e.g. ghost-only and a mode. */
	public void visibleWhen(BooleanSupplier condition) {
		BooleanSupplier previous = visibility;
		this.visibility = () -> previous.getAsBoolean() && condition.getAsBoolean();
	}

	public boolean isVisible() {
		return visibility.getAsBoolean();
	}

	/** Clamp/normalize a value. Must not throw. */
	protected T validate(T newValue) {
		return newValue;
	}

	/** Parses user input from {@code .set}. Throws {@link IllegalArgumentException} with a user-facing message. */
	public abstract void parse(String input);

	/** Value as shown in chat and the HUD. */
	public String display() {
		return String.valueOf(value);
	}

	/** Short description of accepted input, e.g. {@code "0.00 – 10.00, step 0.01"}. */
	public abstract String typeHint();

	public abstract JsonElement toJson();

	/** Loads a value from the config. Throws on malformed input; the caller logs and keeps the current value. */
	public abstract void fromJson(JsonElement json);

	public boolean is(String name) {
		return this.name.equalsIgnoreCase(name);
	}
}
