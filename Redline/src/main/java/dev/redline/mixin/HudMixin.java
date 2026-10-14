package dev.redline.mixin;

import dev.redline.Redline;
import dev.redline.event.events.RenderHudEvent;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 26.3 replaced {@code Gui.render(GuiGraphics, ...)} with {@code Hud.extractRenderState(GuiGraphicsExtractor, ...)}. */
@Mixin(Hud.class)
public abstract class HudMixin {
	@Shadow
	public abstract boolean isHidden();

	@Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V", at = @At("TAIL"))
	private void redline$renderHud(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
		if (!isHidden()) {
			Redline.EVENTS.post(new RenderHudEvent(graphics, deltaTracker));
		}
	}
}
