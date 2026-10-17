package dev.redline.module.client;

import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.ui.click.ClickGuiScreen;
import dev.redline.ui.menu.MenuScreen;

/**
 * The click GUI (Right Shift by default). Enabled exactly while the menu is open;
 * that state is never saved, so the menu doesn't pop up on the next launch.
 */
public final class MenuModule extends Module {
	/** Set while the screen itself is closing, so onDisable doesn't try to close it again. */
	private boolean closingFromScreen;

	public MenuModule() {
		super("Menu", "Keyboard-driven module menu", Category.Client, Style.Ghost);
		bind().parse("right.shift");
	}

	@Override
	protected void onEnable() {
		if (!(mc.gui.screen() instanceof ClickGuiScreen)) {
			// Outside a world, closing the menu goes back to the screen it was opened from (title, server list).
			mc.gui.setScreen(new ClickGuiScreen(this, mc.level == null ? mc.gui.screen() : null));
		}
	}

	@Override
	protected void onDisable() {
		if (!closingFromScreen && mc.gui.screen() instanceof ClickGuiScreen gui) {
			gui.onClose();
		} else if (!closingFromScreen && mc.gui.screen() instanceof MenuScreen) {
			mc.gui.setScreen(null);
		}
	}

	/** Called by {@link MenuScreen#removed()}. */
	public void onMenuClosed() {
		closingFromScreen = true;
		try {
			setEnabled(false);
		} finally {
			closingFromScreen = false;
		}
	}

	@Override
	public boolean persistsEnabled() {
		return false;
	}
}
