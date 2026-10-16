package dev.redline.ui.menu;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.module.Module;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.KeySetting;
import dev.redline.setting.NumberSetting;
import dev.redline.setting.Setting;
import dev.redline.setting.StringSetting;
import dev.redline.ui.Fonts;
import dev.redline.ui.Icons;
import dev.redline.ui.Text;
import dev.redline.ui.Theme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Settings of one module. Keyboard model:
 * ←/→ adjust (numbers by one step, ×10 with Shift, ×100 with Ctrl; enums cycle; booleans flip),
 * Enter types an exact value (numbers/text) or captures a key (binds), R resets to default.
 */
final class SettingsWindow extends MenuWindow {
	private enum Mode { Browse, Edit, Capture }

	private final MenuScreen screen;
	final Module module;
	final MenuWindow parent;

	private Mode mode = Mode.Browse;
	private StringBuilder buffer = new StringBuilder();
	private String error;

	SettingsWindow(MenuScreen screen, MenuWindow parent, Module module) {
		this.screen = screen;
		this.parent = parent;
		this.module = module;
	}

	/** Visible settings for the current style/mode, plus the bind. Recomputed every frame. */
	private List<Setting<?>> rows() {
		List<Setting<?>> rows = new ArrayList<>();
		for (Setting<?> setting : module.settings()) {
			if (setting.isVisible()) {
				rows.add(setting);
			}
		}
		rows.add(module.bind());
		return rows;
	}

	private Setting<?> current() {
		List<Setting<?>> rows = rows();
		return rows.get(Math.clamp(selected, 0, rows.size() - 1));
	}

	@Override
	public boolean isTyping() {
		return mode != Mode.Browse;
	}

	@Override
	public String icon() {
		return Icons.COG;
	}

	@Override
	public String title() {
		return module.name();
	}

	@Override
	public int color() {
		return Theme.style(module.style());
	}

	@Override
	public String badge() {
		return module.style().name().toLowerCase(Locale.ROOT) + (module.isDualStyle() ? "*" : "");
	}

	@Override
	public int rowCount() {
		return rows().size();
	}

	@Override
	protected void renderRow(GuiGraphicsExtractor g, Font font, int index, int x, int y, int width, boolean selected, boolean focused) {
		Setting<?> setting = rows().get(index);
		g.text(font, Text.plain(setting.name(), Fonts.ui()), x, y + 1, selected ? Theme.TEXT : Theme.TEXT_DIM, false);

		int right = x + width;
		if (selected && mode == Mode.Edit) {
			boolean caretOn = (System.currentTimeMillis() / 500) % 2 == 0;
			Component edit = Text.plain(buffer + (caretOn ? "▏" : " "), Fonts.mono());
			textRight(g, font, edit, right, y + 1, error == null ? Theme.ACCENT : Theme.OFF);
			return;
		}
		if (selected && mode == Mode.Capture) {
			textRight(g, font, Text.plain("press a key…", Fonts.ui()), right, y + 1, Theme.ACCENT);
			return;
		}

		switch (setting) {
			case BoolSetting bool -> {
				Component label = Text.plain(bool.isOn() ? "on" : "off", Fonts.uiBold());
				textRight(g, font, label, right, y + 1, bool.isOn() ? Theme.ON : Theme.TEXT_FAINT);
			}
			case NumberSetting number -> {
				Component value = Text.plain(number.display(), Fonts.mono());
				textRight(g, font, value, right, y + 1, Theme.TEXT);
				// Slider track under the value column (right 40% of the row).
				double t = (number.getDouble() - number.min()) / Math.max(1e-9, number.max() - number.min());
				int trackX = right - Math.max(24, (right - x) * 2 / 5);
				int trackY = y + ROW_H - 1;
				g.fill(trackX, trackY, right, trackY + 1, Theme.DIVIDER);
				g.fill(trackX, trackY, trackX + (int) Math.round((right - trackX) * t), trackY + 1, selected ? Theme.ACCENT : Theme.TEXT_FAINT);
			}
			default -> {
				String text = setting.display();
				if (selected && setting instanceof EnumSetting<?>) {
					text = "‹ " + text + " ›";
				}
				int color = setting == module.bind() || setting instanceof KeySetting ? Theme.TEXT_DIM : Theme.TEXT;
				if (setting.name().equals("Style")) {
					color = module.style() == dev.redline.module.Style.Ghost ? Theme.GHOST : Theme.BLATANT;
				}
				textRight(g, font, Text.plain(text, Fonts.mono()), right, y + 1, color);
			}
		}
	}

	@Override
	protected Component footer() {
		if (error != null) {
			return Text.of(error, Theme.OFF);
		}
		Setting<?> setting = current();
		return Text.line()
			.append(Text.of(setting.description(), Theme.TEXT_FAINT))
			.append(Text.of("  " + setting.typeHint(), Theme.TEXT_FAINT));
	}

	@Override
	public boolean wantsHorizontalKeys() {
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		return switch (mode) {
			case Edit -> editKey(event);
			case Capture -> captureKey(event);
			case Browse -> browseKey(event);
		};
	}

	private boolean browseKey(KeyEvent event) {
		Setting<?> setting = current();
		int key = event.input();
		error = null;

		if (event.isLeft() || event.isRight()) {
			adjust(setting, event.isRight() ? 1 : -1, event);
			return true;
		}
		if (key == InputConstants.KEY_SPACE) {
			if (setting instanceof BoolSetting bool) {
				bool.set(!bool.isOn());
			} else if (setting instanceof EnumSetting<?> choice) {
				choice.cycle(1);
			}
			return true;
		}
		if (event.isConfirmation()) {
			switch (setting) {
				case BoolSetting bool -> bool.set(!bool.isOn());
				case EnumSetting<?> choice -> choice.cycle(1);
				case KeySetting ignored -> mode = Mode.Capture;
				default -> startEdit(setting);
			}
			return true;
		}
		if (key == InputConstants.KEY_R) {
			setting.reset();
			return true;
		}
		if (key == InputConstants.KEY_Q) {
			screen.closeSettings();
			return true;
		}
		return super.keyPressed(event);
	}

	private void adjust(Setting<?> setting, int direction, KeyEvent event) {
		switch (setting) {
			case NumberSetting number -> {
				int multiplier = event.hasControlDown() ? 100 : event.hasShiftDown() ? 10 : 1;
				number.set(number.getDouble() + direction * number.step() * multiplier);
			}
			case EnumSetting<?> choice -> choice.cycle(direction);
			case BoolSetting bool -> bool.set(direction > 0);
			default -> {
			}
		}
	}

	private void startEdit(Setting<?> setting) {
		buffer = new StringBuilder(setting instanceof StringSetting text ? text.get() : setting.display());
		mode = Mode.Edit;
		screen.setTextInput(true);
	}

	private void stopEdit() {
		mode = Mode.Browse;
		screen.setTextInput(false);
	}

	private boolean editKey(KeyEvent event) {
		int key = event.input();
		if (event.isEscape()) {
			error = null;
			stopEdit();
		} else if (event.isConfirmation()) {
			try {
				current().parse(buffer.toString());
				error = null;
				stopEdit();
			} catch (IllegalArgumentException e) {
				error = e.getMessage();
			}
		} else if (key == InputConstants.KEY_BACKSPACE && !buffer.isEmpty()) {
			buffer.deleteCharAt(buffer.length() - 1);
			error = null;
		}
		return true; // swallow everything while typing
	}

	@Override
	public boolean charTyped(int codepoint) {
		if (mode != Mode.Edit) {
			return false;
		}
		buffer.appendCodePoint(codepoint);
		error = null;
		return true;
	}

	private boolean captureKey(KeyEvent event) {
		KeySetting bind = (KeySetting) current();
		if (event.isEscape() || event.input() == InputConstants.KEY_BACKSPACE || event.input() == InputConstants.KEY_DELETE) {
			// Esc unbinds, same as Delete — it used to cancel and keep the old key.
			bind.set(InputConstants.UNKNOWN);
		} else {
			bind.set(InputConstants.getKey(event));
		}
		mode = Mode.Browse;
		screen.armCloseKey(false); // a freshly bound menu key must be released before it can close
		return true;
	}

	void cancelTyping() {
		if (mode == Mode.Edit) {
			stopEdit();
		}
		mode = Mode.Browse;
	}

	@Override
	public List<Hint> hints() {
		return switch (mode) {
			case Edit -> List.of(new Hint("type", "value"), new Hint("enter", "apply"), new Hint("esc", "cancel"));
			case Capture -> List.of(new Hint("any key", "bind"), new Hint("esc/del", "unbind"));
			case Browse -> List.of(new Hint("↑↓", "select"), new Hint("←→", "adjust"), new Hint("⇧/ctrl", "×10/×100"),
				new Hint("enter", "edit"), new Hint("r", "reset"), new Hint("q", "close"), new Hint("tab", "focus"));
		};
	}
}
