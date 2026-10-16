package dev.redline.ui;

import dev.redline.Redline;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;

/**
 * Redline's typefaces, bundled under {@code assets/redline/font/} (licenses in {@code licenses/}):
 * <ul>
 *   <li>{@link #ui()} / {@link #uiBold()}: Inter Regular / Medium — interface text.</li>
 *   <li>{@link #light()}, {@link #title()} (13 px), {@link #logo()} (24 px): Inter Light — titles and the
 *   logo, rasterized at their real size so large text stays sharp (never scale small text up).</li>
 *   <li>{@link #mono()}: Geist Mono Medium — numbers and anything that must line up in columns.</li>
 * </ul>
 * Each falls back to Symbols Nerd Font for icons ({@link Icons}).
 * <p>
 * Minecraft samples its glyph atlas with NEAREST filtering, so a TTF glyph is only crisp when it is
 * rasterized at exactly the screen resolution. Each font is therefore defined once per GUI scale
 * ({@code ui_x2/x3/x4.json}, matching {@code oversample}), and we pick the one for the current scale.
 */
public final class Fonts {
	private static final int MIN_SCALE = 2;
	private static final int MAX_SCALE = 4;

	private static final FontDescription[] UI = load("ui");
	private static final FontDescription[] UI_BOLD = load("ui_bold");
	private static final FontDescription[] MONO = load("mono");
	private static final FontDescription[] LIGHT = load("light");
	private static final FontDescription[] TITLE = load("title");
	private static final FontDescription[] LOGO = load("logo");

	private Fonts() {
	}

	public static FontDescription ui() {
		return UI[scaleIndex()];
	}

	public static FontDescription uiBold() {
		return UI_BOLD[scaleIndex()];
	}

	public static FontDescription mono() {
		return MONO[scaleIndex()];
	}

	public static FontDescription light() {
		return LIGHT[scaleIndex()];
	}

	public static FontDescription title() {
		return TITLE[scaleIndex()];
	}

	public static FontDescription logo() {
		return LOGO[scaleIndex()];
	}

	private static int scaleIndex() {
		int scale = Minecraft.getInstance().getWindow().getGuiScale();
		return Math.clamp(scale, MIN_SCALE, MAX_SCALE) - MIN_SCALE;
	}

	private static FontDescription[] load(String name) {
		FontDescription[] fonts = new FontDescription[MAX_SCALE - MIN_SCALE + 1];
		for (int scale = MIN_SCALE; scale <= MAX_SCALE; scale++) {
			Identifier id = Identifier.fromNamespaceAndPath(Redline.MOD_ID, name + "_x" + scale);
			fonts[scale - MIN_SCALE] = new FontDescription.Resource(id);
		}
		return fonts;
	}
}
