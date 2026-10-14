package dev.redline.ui;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Small drawing primitives on top of {@link GuiGraphicsExtractor} (which only fills rectangles). */
public final class Draw {
	private Draw() {
	}

	/**
	 * A panel with a 1px border and 1px-cut corners, which reads as a subtle rounding at GUI scale.
	 * Border and fill never overlap, so translucent colors don't double up.
	 */
	public static void roundedPanel(GuiGraphicsExtractor g, int x, int y, int width, int height, int fill, int border) {
		roundedBorder(g, x, y, width, height, border, border);
		g.fill(x + 1, y + 1, x + width - 1, y + height - 1, fill);
	}

	/** 1px border with cut corners, fading from {@code top} to {@code bottom} (Hyprland-style active border). */
	public static void roundedBorder(GuiGraphicsExtractor g, int x, int y, int width, int height, int top, int bottom) {
		int x2 = x + width;
		int y2 = y + height;
		g.fill(x + 1, y, x2 - 1, y + 1, top);
		g.fill(x + 1, y2 - 1, x2 - 1, y2, bottom);
		g.fillGradient(x, y + 1, x + 1, y2 - 1, top, bottom);
		g.fillGradient(x2 - 1, y + 1, x2, y2 - 1, top, bottom);
	}

	/** Soft drop shadow: a few translucent rings, offset slightly downward. */
	public static void shadow(GuiGraphicsExtractor g, int x, int y, int width, int height, float alpha) {
		int[] alphas = {0x28, 0x16, 0x0A};
		for (int i = 0; i < alphas.length; i++) {
			int spread = i + 1;
			int color = Math.round(alphas[i] * alpha) << 24;
			g.fill(x - spread, y - spread + 1, x + width + spread, y + height + spread + 1, color);
		}
	}
}
