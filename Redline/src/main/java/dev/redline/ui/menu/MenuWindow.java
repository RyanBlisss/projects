package dev.redline.ui.menu;

import dev.redline.ui.Anim;
import dev.redline.ui.Draw;
import dev.redline.ui.Fonts;
import dev.redline.ui.Text;
import dev.redline.ui.Theme;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * A tiled "window" in the menu: title row, a selectable list of rows, and a one-line footer.
 * Geometry is animated: the screen sets a target rectangle and the window glides to it, so
 * re-tiling (e.g. opening a settings window) looks like Hyprland's layout animations.
 */
public abstract class MenuWindow {
	protected static final int TITLE_H = 13;
	protected static final int ROW_H = 11;
	protected static final int FOOTER_H = 12;
	protected static final int PAD_X = 6;
	private static final float GEOMETRY_SPEED = 16f;
	private static final float SELECTION_SPEED = 22f;

	protected final Minecraft mc = Minecraft.getInstance();
	protected int selected;
	private int scroll;
	private float selectionY = -1;

	// Animated geometry; NaN until first placed.
	private float x = Float.NaN, y, w, h;

	// ---- content ------------------------------------------------------------

	public abstract String icon();

	public abstract String title();

	public abstract int color();

	/** Short text right-aligned in the title row, e.g. {@code 2/6}. */
	public String badge() {
		return "";
	}

	public abstract int rowCount();

	/** Draws row {@code index}'s content; the highlight is already drawn. */
	protected abstract void renderRow(GuiGraphicsExtractor g, Font font, int index, int x, int y, int width, boolean selected, boolean focused);

	/** One line under the list (e.g. the selected item's description), or empty. */
	protected Component footer() {
		return Component.empty();
	}

	/** Keys shown in the hint bar while this window is focused. */
	public abstract List<Hint> hints();

	/** Handles a key; returns false to let the screen handle it (e.g. ←/→ switch workspaces). */
	public boolean keyPressed(KeyEvent event) {
		if (event.isUp() || event.input() == com.mojang.blaze3d.platform.InputConstants.KEY_K) {
			move(-1);
			return true;
		}
		if (event.isDown() || event.input() == com.mojang.blaze3d.platform.InputConstants.KEY_J) {
			move(1);
			return true;
		}
		return false;
	}

	public boolean charTyped(int codepoint) {
		return false;
	}

	/** While true, this window receives every key (the screen's shortcuts are suspended). */
	public boolean isTyping() {
		return false;
	}

	/**
	 * Called once at the start of each frame, before {@link #rowCount()} and {@link #renderRow}.
	 * Windows whose rows can change asynchronously (e.g. live packets) snapshot them here so the
	 * count and the rows drawn always agree within a frame.
	 */
	protected void beginFrame() {
	}

	/** Whether ←/→ belong to this window right now (otherwise they switch workspaces). */
	public boolean wantsHorizontalKeys() {
		return false;
	}

	protected void move(int delta) {
		int count = rowCount();
		if (count > 0) {
			selected = Math.floorMod(selected + delta, count);
		}
	}

	// ---- layout -------------------------------------------------------------

	void setTarget(float tx, float ty, float tw, float th, float dt) {
		if (Float.isNaN(x)) {
			x = tx;
			y = ty;
			w = tw;
			h = th;
			return;
		}
		x = Anim.approach(x, tx, GEOMETRY_SPEED, dt);
		y = Anim.approach(y, ty, GEOMETRY_SPEED, dt);
		w = Anim.approach(w, tw, GEOMETRY_SPEED, dt);
		h = Anim.approach(h, th, GEOMETRY_SPEED, dt);
	}

	/** Starts this window at another window's rectangle, so it appears to split out of it. */
	void spawnFrom(MenuWindow parent) {
		x = parent.x;
		y = parent.y;
		w = parent.w;
		h = parent.h;
	}

	void resetGeometry() {
		x = Float.NaN;
	}

	// ---- rendering ----------------------------------------------------------

	void render(GuiGraphicsExtractor g, int offsetX, boolean focused, float dt, float alpha) {
		if (Float.isNaN(x)) {
			return;
		}
		beginFrame();
		Font font = mc.font;
		int wx = Math.round(x) + offsetX;
		int wy = Math.round(y);
		int ww = Math.round(w);
		int wh = Math.round(h);
		if (ww < 20 || wh < 30) {
			return;
		}

		// Chrome: shadow, panel, border (gradient when focused).
		Draw.shadow(g, wx, wy, ww, wh, alpha);
		g.fill(wx + 1, wy + 1, wx + ww - 1, wy + wh - 1, Theme.withAlpha(Theme.WINDOW, alpha));
		if (focused) {
			Draw.roundedBorder(g, wx, wy, ww, wh, Theme.withAlpha(Theme.ACCENT, alpha), Theme.withAlpha(color(), alpha));
		} else {
			Draw.roundedBorder(g, wx, wy, ww, wh, Theme.withAlpha(Theme.BORDER, alpha), Theme.withAlpha(Theme.BORDER, alpha));
		}

		// Title row.
		int tx = wx + PAD_X;
		int ty = wy + 3;
		Component icon = Text.plain(icon() + " ", Fonts.ui());
		Component title = Text.plain(title(), focused ? Fonts.uiBold() : Fonts.ui());
		g.text(font, icon, tx, ty, Theme.withAlpha(color(), alpha), false);
		g.text(font, title, tx + font.width(icon), ty, Theme.withAlpha(focused ? Theme.TEXT : Theme.TEXT_DIM, alpha), false);
		Component badge = Text.plain(badge(), Fonts.mono());
		g.text(font, badge, wx + ww - PAD_X - font.width(badge), ty, Theme.withAlpha(Theme.TEXT_FAINT, alpha), false);
		g.fill(wx + 1, wy + TITLE_H, wx + ww - 1, wy + TITLE_H + 1, Theme.withAlpha(Theme.DIVIDER, alpha));

		// List area, scrolled to keep the selection visible.
		int listTop = wy + TITLE_H + 2;
		int listBottom = wy + wh - FOOTER_H - 1;
		int visibleRows = Math.max(1, (listBottom - listTop) / ROW_H);
		int count = rowCount();
		selected = count == 0 ? 0 : Math.clamp(selected, 0, count - 1);
		if (selected < scroll) {
			scroll = selected;
		} else if (selected >= scroll + visibleRows) {
			scroll = selected - visibleRows + 1;
		}
		scroll = Math.clamp(scroll, 0, Math.max(0, count - visibleRows));

		g.enableScissor(wx + 1, listTop, wx + ww - 1, listBottom);
		float targetSelY = listTop + (selected - scroll) * ROW_H;
		selectionY = selectionY < 0 ? targetSelY : Anim.approach(selectionY, targetSelY, SELECTION_SPEED, dt);
		if (count > 0) {
			int sy = Math.round(selectionY);
			g.fill(wx + 2, sy, wx + ww - 2, sy + ROW_H, Theme.withAlpha(focused ? Theme.SELECTION : Theme.SELECTION_IDLE, alpha));
			if (focused) {
				g.fill(wx + 2, sy + 1, wx + 4, sy + ROW_H - 1, Theme.withAlpha(Theme.ACCENT, alpha));
			}
		}
		for (int i = scroll; i < Math.min(count, scroll + visibleRows + 1); i++) {
			renderRow(g, font, i, wx + PAD_X + 2, listTop + (i - scroll) * ROW_H, ww - PAD_X * 2 - 2, i == selected, focused);
		}
		g.disableScissor();

		// Scroll indicator.
		if (count > visibleRows) {
			int trackH = listBottom - listTop;
			int thumbH = Math.max(6, trackH * visibleRows / count);
			int thumbY = listTop + (trackH - thumbH) * scroll / Math.max(1, count - visibleRows);
			g.fill(wx + ww - 3, thumbY, wx + ww - 2, thumbY + thumbH, Theme.withAlpha(Theme.TEXT_FAINT, alpha));
		}

		// Footer.
		g.fill(wx + 1, wy + wh - FOOTER_H - 1, wx + ww - 1, wy + wh - FOOTER_H, Theme.withAlpha(Theme.DIVIDER, alpha));
		Component footer = footer();
		g.enableScissor(wx + 1, wy + wh - FOOTER_H, wx + ww - 1, wy + wh - 1);
		g.text(font, footer, wx + PAD_X, wy + wh - FOOTER_H + 1, Theme.withAlpha(Theme.TEXT_FAINT, alpha), false);
		g.disableScissor();
	}

	/** Draws {@code text} right-aligned so it ends at {@code right}. */
	protected static void textRight(GuiGraphicsExtractor g, Font font, Component text, int right, int y, int color) {
		g.text(font, text, right - font.width(text), y, color, false);
	}

	public record Hint(String key, String action) {
	}
}
