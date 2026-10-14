package dev.redline.ui;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

/** Builders for text in Redline's fonts. Colors are ARGB {@link Theme} tokens (alpha is ignored in chat). */
public final class Text {
	private Text() {
	}

	public static MutableComponent of(String text, int color) {
		return styled(text, Fonts.ui(), color);
	}

	public static MutableComponent bold(String text, int color) {
		return styled(text, Fonts.uiBold(), color);
	}

	/** Monospaced — use for numbers and anything padded into columns. */
	public static MutableComponent mono(String text, int color) {
		return styled(text, Fonts.mono(), color);
	}

	/** Uncolored text in a font, for drawing with an explicit (possibly fading) color. */
	public static MutableComponent plain(String text, FontDescription font) {
		return Component.literal(text).withStyle(style -> style.withFont(font));
	}

	private static MutableComponent styled(String text, FontDescription font, int color) {
		return Component.literal(text).withStyle(style -> style.withFont(font).withColor(color & 0xFFFFFF));
	}

	/** Empty root to append parts to. */
	public static MutableComponent line() {
		return Component.empty();
	}

	public static MutableComponent hover(MutableComponent component, Component tooltip) {
		return component.withStyle(style -> style.withHoverEvent(new HoverEvent.ShowText(tooltip)));
	}

	/** Pads with spaces to {@code width} characters; only aligns in {@link #mono}. */
	public static String pad(String text, int width) {
		return text.length() >= width ? text : text + " ".repeat(width - text.length());
	}
}
