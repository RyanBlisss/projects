package dev.redline.ui.menu;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.Redline;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.ui.Fonts;
import dev.redline.ui.Icons;
import dev.redline.ui.Text;
import dev.redline.ui.Theme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.List;

/** One category's modules. Space toggles, Enter opens the settings window. */
final class ModuleWindow extends MenuWindow {
	private final MenuScreen screen;
	private final Category category;
	private final List<Module> modules;

	ModuleWindow(MenuScreen screen, Category category) {
		this.screen = screen;
		this.category = category;
		this.modules = Redline.modules().inCategory(category);
	}

	Module selectedModule() {
		return modules.isEmpty() ? null : modules.get(Math.clamp(selected, 0, modules.size() - 1));
	}

	@Override
	public String icon() {
		return Theme.icon(category);
	}

	@Override
	public String title() {
		return category.name().toLowerCase(java.util.Locale.ROOT);
	}

	@Override
	public int color() {
		return Theme.color(category);
	}

	@Override
	public String badge() {
		long on = modules.stream().filter(Module::isEnabled).count();
		return on + "/" + modules.size();
	}

	@Override
	public int rowCount() {
		return modules.size();
	}

	@Override
	protected void renderRow(GuiGraphicsExtractor g, Font font, int index, int x, int y, int width, boolean selected, boolean focused) {
		Module module = modules.get(index);
		boolean on = module.isEnabled();
		int styleColor = on ? Theme.style(module.style()) : Theme.styleDim(module.style());

		Component dot = Text.plain(Icons.DOT, Fonts.ui());
		g.text(font, dot, x, y + 1, styleColor, false);
		int nameX = x + font.width(dot) + 4;
		g.text(font, Text.plain(module.name(), on ? Fonts.uiBold() : Fonts.ui()), nameX, y + 1, on ? Theme.TEXT : Theme.TEXT_DIM, false);

		// Right column: live value when on, key bind when off.
		String right = on ? module.hudInfo() : (module.bind().isBound() ? module.bind().display() : null);
		if (right != null) {
			textRight(g, font, Text.plain(right, Fonts.mono()), x + width, y + 1, on ? Theme.TEXT_DIM : Theme.TEXT_FAINT);
		}
	}

	@Override
	protected Component footer() {
		Module module = selectedModule();
		if (module == null) {
			return Component.empty();
		}
		return Text.line()
			.append(Text.of(module.style().name().toLowerCase(java.util.Locale.ROOT) + (module.isDualStyle() ? "*" : "") + "  ",
				Theme.style(module.style())))
			.append(Text.of(module.description(), Theme.TEXT_FAINT));
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		Module module = selectedModule();
		if (module != null && event.input() == InputConstants.KEY_SPACE) {
			module.toggle();
			return true;
		}
		if (module != null && event.isConfirmation()) {
			screen.openSettings(this, module);
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public List<Hint> hints() {
		return List.of(new Hint("↑↓", "select"), new Hint("space", "toggle"), new Hint("enter", "settings"),
			new Hint("←→", "workspace"), new Hint("tab", "focus"), new Hint("esc", "close"));
	}
}
