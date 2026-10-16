package dev.redline.mixin;

import dev.redline.Redline;
import dev.redline.event.events.FluidStandEvent;
import dev.redline.event.events.JumpEvent;
import dev.redline.event.events.LevitationEvent;
import dev.redline.event.events.StepHeightEvent;
import net.minecraft.client.Minecraft;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.Holder;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Value queries for the local player only; every other entity (incl. the integrated server's) is untouched. */
@Mixin(LivingEntity.class)
public abstract class LivingEntityMixin {
	@Inject(method = "maxUpStep", at = @At("RETURN"), cancellable = true)
	private void redline$stepHeight(CallbackInfoReturnable<Float> cir) {
		if ((Object) this == Minecraft.getInstance().player) {
			cir.setReturnValue(Redline.EVENTS.post(new StepHeightEvent(cir.getReturnValueF())).height());
		}
	}

	@Inject(method = "canStandOnFluid", at = @At("RETURN"), cancellable = true)
	private void redline$canStandOnFluid(FluidState fluid, CallbackInfoReturnable<Boolean> cir) {
		if ((Object) this == Minecraft.getInstance().player) {
			cir.setReturnValue(Redline.EVENTS.post(new FluidStandEvent(fluid, cir.getReturnValueZ())).canStand());
		}
	}

	@Inject(method = "jumpFromGround", at = @At("TAIL"))
	private void redline$jumped(CallbackInfo ci) {
		if ((Object) this == Minecraft.getInstance().player) {
			Redline.EVENTS.post(JumpEvent.INSTANCE);
		}
	}

	/** Air movement asks for the levitation effect; a cancelled event hides it from that one query. */
	@WrapOperation(method = "travelInAir", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/entity/LivingEntity;getEffect(Lnet/minecraft/core/Holder;)Lnet/minecraft/world/effect/MobEffectInstance;"))
	private MobEffectInstance redline$levitation(LivingEntity self, Holder<MobEffect> effect, Operation<MobEffectInstance> original) {
		MobEffectInstance instance = original.call(self, effect);
		if (instance != null && self == Minecraft.getInstance().player && Redline.EVENTS.post(new LevitationEvent()).isCancelled()) {
			return null;
		}
		return instance;
	}
}
