package dev.redline.ui;

import net.minecraft.client.Minecraft;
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

	/** Filled rectangle with smooth, anti-aliased rounded corners ({@code radius} in GUI pixels). */
	public static void roundRect(GuiGraphicsExtractor g, float x, float y, float width, float height, float radius, int color) {
		roundRect(g, x, y, width, height, radius, color, true, true);
	}

	/**
	 * Rounded rectangle in real screen pixels, so curves stay smooth at any GUI scale. Each corner is one
	 * stamp of a pre-rendered anti-aliased quarter circle ({@link Shapes}), so a shape costs ~7 quads,
	 * not hundreds. {@code roundTop}/{@code roundBottom} choose which corners are rounded.
	 */
	public static void roundRect(GuiGraphicsExtractor g, float x, float y, float width, float height, float radius, int color,
	                             boolean roundTop, boolean roundBottom) {
		if (width <= 0 || height <= 0 || (color >>> 24) == 0) {
			return;
		}
		int s = Minecraft.getInstance().getWindow().getGuiScale();
		int x0 = Math.round(x * s);
		int y0 = Math.round(y * s);
		int x1 = Math.round((x + width) * s);
		int y1 = Math.round((y + height) * s);
		int r = Math.min(Math.round(radius * s), Math.min(x1 - x0, y1 - y0) / 2);
		g.pose().pushMatrix();
		g.pose().scale(1f / s, 1f / s);
		if (r <= 0) {
			g.fill(x0, y0, x1, y1, color);
		} else {
			int top = roundTop ? r : 0;
			int bottom = roundBottom ? r : 0;
			g.fill(x0, y0 + top, x1, y1 - bottom, color);
			if (roundTop) {
				g.fill(x0 + r, y0, x1 - r, y0 + r, color);
				Shapes.corner(g, x0, y0, r, false, false, color);
				Shapes.corner(g, x1 - r, y0, r, true, false, color);
			}
			if (roundBottom) {
				g.fill(x0 + r, y1 - r, x1 - r, y1, color);
				Shapes.corner(g, x0, y1 - r, r, false, true, color);
				Shapes.corner(g, x1 - r, y1 - r, r, true, true, color);
			}
		}
		g.pose().popMatrix();
	}

	/** A soft drop shadow around a panel, slightly offset downward: one stretched pre-blurred frame. */
	public static void softShadow(GuiGraphicsExtractor g, float x, float y, float width, float height, float radius, float alpha) {
		int s = Minecraft.getInstance().getWindow().getGuiScale();
		int spread = Math.round(9 * s);
		int x0 = Math.round(x * s);
		int y0 = Math.round((y + 2) * s);
		int x1 = Math.round((x + width) * s);
		int y1 = Math.round((y + height + 2) * s);
		int color = Math.round(0x34 * Math.clamp(alpha, 0f, 1f)) << 24;
		if (color == 0) {
			return;
		}
		g.pose().pushMatrix();
		g.pose().scale(1f / s, 1f / s);
		Shapes.shadowFrame(g, x0, y0, x1, y1, spread, color);
		g.pose().popMatrix();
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
