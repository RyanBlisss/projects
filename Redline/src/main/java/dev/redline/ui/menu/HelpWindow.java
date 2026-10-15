package dev.redline.ui.menu;

import dev.redline.Redline;
import dev.redline.module.Module;
import dev.redline.ui.Fonts;
import dev.redline.ui.Icons;
import dev.redline.ui.Text;
import dev.redline.ui.Theme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Reference sheet: menu keys, then every module that has a key bound. */
final class HelpWindow extends MenuWindow {
	private record Line(String key, String text, boolean header) {
	}

	private List<Line> lines() {
		List<Line> lines = new ArrayList<>(List.of(
			new Line("", "menu", true),
			new Line("← →", "switch workspace (also 1–4)", false),
			new Line("tab", "focus next window (also h / l)", false),
			new Line("↑ ↓", "select (also k / j)", false),
			new Line("space", "toggle module", false),
			new Line("enter", "open settings / edit value", false),
			new Line("← →", "adjust value in settings", false),
			new Line("⇧ ctrl", "adjust ×10 / ×100", false),
			new Line("r", "reset setting to default", false),
			new Line("q", "close settings window", false),
			new Line("esc", "back / close menu", false),
			new Line("", "packets (workspace 4)", true),
			new Line("space", "pause / resume capture", false),
			new Line("/", "filter by packet id", false),
			new Line("d", "sent / received / both", false),
			new Line("c", "clear", false),
			new Line("f", "follow newest", false),
			new Line("enter", "inspect selected packet", false),
			new Line("", "binds", true)));
		for (Module module : Redline.modules().all()) {
			if (module.bind().isBound()) {
				lines.add(new Line(module.bind().display(), module.name(), false));
			}
		}
		return lines;
	}

	@Override
	public String icon() {
		return Icons.KEYBOARD;
	}

	@Override
	public String title() {
		return "keys";
	}

	@Override
	public int color() {
		return Theme.TEXT_DIM;
	}

	@Override
	public int rowCount() {
		return lines().size();
	}

	@Override
	protected void renderRow(GuiGraphicsExtractor g, Font font, int index, int x, int y, int width, boolean selected, boolean focused) {
		Line line = lines().get(index);
		if (line.header()) {
			g.text(font, Text.plain(line.text(), Fonts.uiBold()), x, y + 1, Theme.TEXT_DIM, false);
			return;
		}
		Component key = Text.plain(line.key(), Fonts.mono());
		int keyW = font.width(key);
		g.fill(x, y + 1, x + keyW + 4, y + ROW_H - 1, Theme.KEYCAP);
		g.text(font, key, x + 2, y + 1, Theme.TEXT, false);
		g.text(font, Text.plain(line.text(), Fonts.ui()), x + 52, y + 1, Theme.TEXT_DIM, false);
	}

	@Override
	protected Component footer() {
		return Text.of("redline · keyboard first", Theme.TEXT_FAINT);
	}

	@Override
	public List<Hint> hints() {
		return List.of(new Hint("↑↓", "scroll"), new Hint("←→", "workspace"), new Hint("tab", "focus"), new Hint("esc", "close"));
	}
}
