package dev.redline.event.events;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Posted every frame after vanilla extracted the HUD, unless the HUD is hidden (F1).
 * In 26.3 HUD drawing goes through {@link GuiGraphicsExtractor} ({@code text}, {@code fill}, ...).
 * Colors are ARGB: always include alpha (e.g. {@code 0xFFFFFFFF}), or nothing is drawn.
 */
public record RenderHudEvent(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
}
