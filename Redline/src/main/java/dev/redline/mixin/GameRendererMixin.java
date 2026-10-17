package dev.redline.mixin;

import dev.redline.Redline;
import dev.redline.event.events.HurtCamEvent;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public abstract class GameRendererMixin {
	@Inject(method = "bobHurt", at = @At("HEAD"), cancellable = true)
	private void redline$hurtCam(CallbackInfo ci) {
		if (Redline.EVENTS.post(new HurtCamEvent()).isCancelled()) {
			ci.cancel();
		}
	}
}
