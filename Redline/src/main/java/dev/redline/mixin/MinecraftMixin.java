package dev.redline.mixin;

import dev.redline.Redline;
import dev.redline.event.events.EntityGlowEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.event.events.TickRateEvent;
import dev.redline.event.events.UseItemEvent;
import dev.redline.resource.RedlinePackSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.server.packs.repository.RepositorySource;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
public abstract class MinecraftMixin {
	@Shadow
	public @Nullable LocalPlayer player;

	@Shadow
	public @Nullable ClientLevel level;

	/** Adds Redline's own assets (fonts) to the client resource packs; see {@link RedlinePackSource}. */
	@ModifyArg(method = "<init>", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/packs/repository/PackRepository;<init>([Lnet/minecraft/server/packs/repository/RepositorySource;)V"))
	private RepositorySource[] redline$addPackSource(RepositorySource[] sources) {
		RepositorySource[] all = java.util.Arrays.copyOf(sources, sources.length + 1);
		all[sources.length] = new RedlinePackSource();
		return all;
	}

	/** ESP's glow: whether an entity gets the glowing outline this frame. */
	@Inject(method = "shouldEntityAppearGlowing", at = @At("RETURN"), cancellable = true)
	private void redline$glow(Entity entity, CallbackInfoReturnable<Boolean> cir) {
		cir.setReturnValue(Redline.EVENTS.post(new EntityGlowEvent(entity, cir.getReturnValueZ())).glowing());
	}

	/** Your own right click (not modules' item use). */
	@Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
	private void redline$useItem(CallbackInfo ci) {
		if (Redline.EVENTS.post(new UseItemEvent()).isCancelled()) {
			ci.cancel();
		}
	}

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
		Redline.EVENTS.post(TickEvent.Any.INSTANCE);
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
