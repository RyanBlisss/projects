package dev.redline.mixin;

import dev.redline.Redline;
import dev.redline.event.events.RenderWorldEvent;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.extract.LevelExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fires {@link RenderWorldEvent} right before vanilla drains this frame's gizmos into the level
 * renderer, so gizmos added by listeners are drawn in the same frame.
 */
@Mixin(LevelExtractor.class)
public abstract class LevelExtractorMixin {
	@Inject(
		method = "extract",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/extract/LevelExtractor;extractGizmos()V")
	)
	private void redline$renderWorld(DeltaTracker deltaTracker, Camera camera, float worldPartialTicks, CallbackInfo ci) {
		Redline.EVENTS.post(new RenderWorldEvent(camera, deltaTracker, worldPartialTicks));
	}
}
