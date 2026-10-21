package dev.redline.module;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.Redline;
import dev.redline.event.Listener;
import dev.redline.event.Priority;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.KeySetting;
import dev.redline.setting.NumberSetting;
import dev.redline.setting.Setting;
import dev.redline.setting.StringSetting;
import dev.redline.util.Targets;
import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Base class for all modules.
 * <p>
 * A module declares its settings and event listeners in its constructor:
 * <pre>{@code
 * public final class Sprint extends Module {
 *     private final BoolSetting omni = bool("Omni", "Sprint in every direction", false);
 *
 *     public Sprint() {
 *         super("Sprint", "Keeps you sprinting", Category.Movement, Style.Ghost);
 *         on(TickEvent.Pre.class, e -> mc.player.setSprinting(true));
 *     }
 * }
 * }</pre>
 * Every module declares the {@link Style}s it supports; dual-style modules branch on {@link #style()}.
 * Listeners are only subscribed while the module is enabled, so disabled modules cost nothing.
 * Register new modules in {@link ModuleManager#registerAll()}.
 */
public abstract class Module {
	protected static final Minecraft mc = Minecraft.getInstance();

	private final String name;
	private final String description;
	private final Category category;
	private final List<Setting<?>> settings = new ArrayList<>();
	private final List<Listener<?>> listeners = new ArrayList<>();
	private final KeySetting bind = new KeySetting("Bind", "Key that toggles this module", InputConstants.UNKNOWN);
	private final Style fixedStyle;
	private final EnumSetting<Style> styleSetting;
	private boolean enabled;
	/** On or off when created (some, like the HUD, start on): what a profile without this module gets. */
	private boolean defaultEnabled;
	/** On, but held off by the selected anti-cheat target (no listeners, onEnable not run). */
	private boolean suspended;

	/**
	 * @param styles the styles this module supports: {@code Style.Ghost}, {@code Style.Blatant}, or both.
	 *               With both, a {@code Style} setting is added (default Ghost) and {@link #style()} follows it.
	 */
	protected Module(String name, String description, Category category, Style... styles) {
		this.name = name;
		this.description = description;
		this.category = category;

		Set<Style> supported = styles.length == 0 ? EnumSet.noneOf(Style.class) : EnumSet.copyOf(Arrays.asList(styles));
		if (supported.isEmpty()) {
			throw new IllegalArgumentException(name + " must declare at least one Style");
		}
		if (supported.size() > 1) {
			this.fixedStyle = null;
			this.styleSetting = choice("Style", "Ghost: legit-looking behavior. Blatant: obvious, no limits", Style.Ghost);
		} else {
			this.fixedStyle = supported.iterator().next();
			this.styleSetting = null;
		}
	}

	// ---- lifecycle -------------------------------------------------------

	/** Called when the module turns on. May run outside a world (e.g. config load at startup). */
	protected void onEnable() {
	}

	/** Called when the module turns off, after its listeners were removed. */
	protected void onDisable() {
	}

	/** Whether the on/off state is saved to the config. UI modules like the menu return false. */
	public boolean persistsEnabled() {
		return true;
	}

	/** Short value shown next to the name in the HUD (e.g. {@code "1.40"}), or {@code null}. */
	public String hudInfo() {
		return null;
	}

	public final void toggle() {
		setEnabled(!enabled);
	}

	public final void setEnabled(boolean enabled) {
		if (this.enabled == enabled) {
			return;
		}
		this.enabled = enabled;

		if (suspended) {
			suspended = false; // was never really running: nothing to start or stop
			if (!enabled) {
				return;
			}
		}
		if (enabled && Redline.antiCheats() != null && !Redline.antiCheats().allows(this)) {
			suspended = true; // stays on in your config; runs once the target allows it
			return;
		}
		if (enabled) {
			try {
				onEnable();
			} catch (RuntimeException e) {
				Redline.LOGGER.error("{} failed to enable", name, e);
				this.enabled = false;
				return;
			}
			listeners.forEach(Redline.EVENTS::subscribe);
		} else {
			// Unsubscribe first so onDisable can e.g. flush held packets without re-capturing them.
			listeners.forEach(Redline.EVENTS::unsubscribe);
			try {
				onDisable();
			} catch (RuntimeException e) {
				Redline.LOGGER.error("{} failed to disable cleanly", name, e);
			}
		}
	}

	/** Re-checks the anti-cheat target: starts a held-off module it now allows, holds off one it doesn't. */
	public final void refreshAllowed() {
		boolean allowed = Redline.antiCheats() == null || Redline.antiCheats().allows(this);
		if (enabled && suspended && allowed) {
			setEnabled(false);
			setEnabled(true);
		} else if (enabled && !suspended && !allowed) {
			setEnabled(false);
			this.enabled = true;
			suspended = true;
		}
	}

	/** Remembers the current on/off state as this module's default (called once, when registered). */
	public final void markDefaultEnabled() {
		defaultEnabled = enabled;
	}

	public final boolean defaultEnabled() {
		return defaultEnabled;
	}

	/** On in your config, but held off by the selected anti-cheat target. */
	public final boolean isSuspended() {
		return suspended;
	}

	// ---- declaration helpers for subclasses ------------------------------

	protected final <E> void on(Class<E> type, Consumer<E> handler) {
		on(type, handler, Priority.NORMAL);
	}

	protected final <E> void on(Class<E> type, Consumer<E> handler, int priority) {
		listeners.add(new Listener<>(type, handler, priority, this));
	}

	protected final <S extends Setting<?>> S add(S setting) {
		if (getSetting(setting.name()) != null) {
			throw new IllegalStateException(name + " already has a setting named " + setting.name());
		}
		settings.add(setting);
		setting.setOwner(this.name);
		return setting;
	}

	protected final NumberSetting number(String name, String description, double defaultValue, double min, double max, double step) {
		return add(new NumberSetting(name, description, defaultValue, min, max, step));
	}

	protected final BoolSetting bool(String name, String description, boolean defaultValue) {
		return add(new BoolSetting(name, description, defaultValue));
	}

	protected final <E extends Enum<E>> EnumSetting<E> choice(String name, String description, E defaultValue) {
		return add(new EnumSetting<>(name, description, defaultValue));
	}

	protected final StringSetting text(String name, String description, String defaultValue) {
		return add(new StringSetting(name, description, defaultValue));
	}

	/** Adds the standard target filter settings (players/hostiles/passives/invisibles/teammates). */
	protected final Targets targets(boolean players, boolean hostiles, boolean passives) {
		Targets targets = new Targets(players, hostiles, passives);
		targets.settings().forEach(this::add);
		return targets;
	}

	/** Shows {@code setting} only while {@code condition} holds (e.g. a mode is selected). */
	protected final <S extends Setting<?>> S when(BooleanSupplier condition, S setting) {
		setting.visibleWhen(condition);
		return setting;
	}

	/** A setting that only applies in Ghost style (dual-style modules). */
	protected final <S extends Setting<?>> S ghostOnly(S setting) {
		return when(() -> style() == Style.Ghost, setting);
	}

	/** A setting that only applies in Blatant style (dual-style modules). */
	protected final <S extends Setting<?>> S blatantOnly(S setting) {
		return when(() -> style() == Style.Blatant, setting);
	}

	/** True when a world is loaded and the player exists. */
	protected static boolean inGame() {
		return mc.player != null && mc.level != null;
	}

	// ---- accessors ------------------------------------------------------

	public final String name() {
		return name;
	}

	public final String description() {
		return description;
	}

	public final Category category() {
		return category;
	}

	public final boolean isEnabled() {
		return enabled;
	}

	/** The style currently in effect. */
	public final Style style() {
		return styleSetting != null ? styleSetting.get() : fixedStyle;
	}

	/** Whether the user can switch this module between Ghost and Blatant. */
	public final boolean isDualStyle() {
		return styleSetting != null;
	}

	public final KeySetting bind() {
		return bind;
	}

	public final List<Setting<?>> settings() {
		return Collections.unmodifiableList(settings);
	}

	public final Setting<?> getSetting(String name) {
		for (Setting<?> setting : settings) {
			if (setting.is(name)) {
				return setting;
			}
		}
		return null;
	}

	@Override
	public String toString() {
		return name;
	}
}
