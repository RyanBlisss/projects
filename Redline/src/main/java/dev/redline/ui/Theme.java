package dev.redline.ui;

import dev.redline.module.Category;
import dev.redline.module.Style;

/**
 * Redline's palette. All values are ARGB (GUI drawing needs alpha); chat uses only the RGB part.
 * <p>
 * Warm neutrals with a terracotta accent and muted, desaturated category hues — calm enough to
 * stay out of the way during testing, distinct enough to scan at a glance.
 */
public final class Theme {
	// Surfaces
	public static final int PANEL = 0xE6111317;
	public static final int PANEL_HEADER = 0xF2171A1F;
	public static final int BORDER = 0xFF272B32;
	public static final int DIVIDER = 0xFF1F2328;
	public static final int WINDOW = 0xF2121418;
	public static final int SCRIM = 0xA0090A0D;
	public static final int SELECTION = 0x1FFFFFFF;
	public static final int SELECTION_IDLE = 0x0AFFFFFF;
	public static final int KEYCAP = 0xFF20242B;

	// Text
	public static final int TEXT = 0xFFE4DED3;
	public static final int TEXT_DIM = 0xFF8B9099;
	public static final int TEXT_FAINT = 0xFF565B64;

	// Semantics
	public static final int ACCENT = 0xFFE0694F;
	public static final int ON = 0xFF8FBF96;
	public static final int OFF = 0xFFC46A61;

	// Styles: cool mist for ghost (quiet), hot ember for blatant (loud). *_DIM for disabled modules.
	public static final int GHOST = 0xFF8FB8D0;
	public static final int GHOST_DIM = 0xFF4E6573;
	public static final int BLATANT = 0xFFEF6A5A;
	public static final int BLATANT_DIM = 0xFF7A3C35;

	// Categories
	public static final int MOVEMENT = 0xFF7DB8A0;
	public static final int COMBAT = 0xFFD7896B;
	public static final int PACKET = 0xFFA294D4;
	public static final int WORLD = 0xFFC8AE6B;
	public static final int CLIENT = 0xFF7E9CC0;
	public static final int RENDER = 0xFFCF8FB4;

	private Theme() {
	}

	public static int color(Category category) {
		return switch (category) {
			case Movement -> MOVEMENT;
			case Combat -> COMBAT;
			case Packet -> PACKET;
			case World -> WORLD;
			case Render -> RENDER;
			case Client -> CLIENT;
		};
	}

	public static int style(Style style) {
		return style == Style.Ghost ? GHOST : BLATANT;
	}

	public static int styleDim(Style style) {
		return style == Style.Ghost ? GHOST_DIM : BLATANT_DIM;
	}

	/** Nerd Font (Material Design) icon for a category. */
	public static String icon(Category category) {
		return switch (category) {
			case Movement -> Icons.RUN;
			case Combat -> Icons.SWORD;
			case Packet -> Icons.SWAP;
			case World -> Icons.CUBE;
			case Render -> Icons.EYE;
			case Client -> Icons.MONITOR;
		};
	}

	/** Replaces the alpha channel, e.g. for fading. */
	public static int withAlpha(int argb, float alpha) {
		int a = Math.round(((argb >>> 24) & 0xFF) * Math.clamp(alpha, 0f, 1f));
		return (a << 24) | (argb & 0x00FFFFFF);
	}
}
