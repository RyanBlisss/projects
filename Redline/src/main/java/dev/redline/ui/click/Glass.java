package dev.redline.ui.click;

import dev.redline.module.Style;

/** The light "frosted glass" palette of the click GUI: near-white panels over the blurred game. */
public final class Glass {
	private Glass() {
	}

	public static final int SCRIM = 0x24101318;
	public static final int PANEL = 0xFAFFFFFF;
	public static final int HEADER = 0xFFF1F2F4;
	public static final int EDGE = 0x18000000;
	public static final int DIVIDER = 0x12000000;
	public static final int HOVER = 0x0E000000;
	public static final int SETTINGS_BG = 0x09000000;
	public static final int TRACK = 0x1E000000;
	public static final int KNOB = 0xFFFFFFFF;

	public static final int TITLE = 0xFF8A8F98;
	public static final int TEXT = 0xFF24272D;
	public static final int TEXT_OFF = 0xFF666B74;
	public static final int CARD_TITLE = 0xFF17191D;
	public static final int TEXT_FAINT = 0xFF9EA2AA;

	// Style colors deep enough to read on white.
	public static final int GHOST = 0xFF3B8BCB;
	public static final int BLATANT = 0xFFDD513C;

	/** The one accent of the click GUI: enabled bars, switches and sliders, whatever the style. */
	public static final int ACCENT = GHOST;

	public static int style(Style style) {
		return style == Style.Ghost ? GHOST : BLATANT;
	}
}
