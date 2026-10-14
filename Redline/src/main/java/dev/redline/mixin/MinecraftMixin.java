package dev.redline.mixin;

import dev.redline.Redline;
import dev.redline.event.events.TickEvent;
import dev.redline.event.events.TickRateEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
	@Shadow
	public @Nullable LocalPlayer player;

	@Shadow
	public @Nullable ClientLevel level;

	@Inject(method = "tick", at = @At("HEAD"))
	private void redline$tickPre(CallbackInfo ci) {
		if (player != null && level != null) {
			Redline.EVENTS.post(TickEvent.Pre.INSTANCE);
		}
	}

	@Inject(method = "tick", at = @At("TAIL"))
	private void redline$tickPost(CallbackInfo ci) {
		if (player != null && level != null) {
			Redline.EVENTS.post(TickEvent.Post.INSTANCE);
		}
	}

	/** Feeds the DeltaTracker that decides how many ticks run per frame. */
	@Inject(method = "getTickTargetMillis", at = @At("RETURN"), cancellable = true)
	private void redline$tickRate(float defaultTickTargetMillis, CallbackInfoReturnable<Float> cir) {
		if (player != null) {
			cir.setReturnValue(Redline.EVENTS.post(new TickRateEvent(cir.getReturnValueF())).millisPerTick());
		}
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void redline$saveOnClose(CallbackInfo ci) {
		if (Redline.config() != null) {
			Redline.config().save();
		}
	}
}
