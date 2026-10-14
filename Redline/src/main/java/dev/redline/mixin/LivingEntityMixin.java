package dev.redline.mixin;

import dev.redline.Redline;
import dev.redline.event.events.FluidStandEvent;
import dev.redline.event.events.StepHeightEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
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
}
