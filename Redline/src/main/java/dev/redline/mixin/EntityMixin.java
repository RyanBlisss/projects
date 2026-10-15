package dev.redline.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.redline.Redline;
import dev.redline.event.events.BlockSlowdownEvent;
import dev.redline.event.events.VelocityEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(Entity.class)
public abstract class EntityMixin {
	/** Cobweb, sweet berry bush, powder snow. */
	@Inject(method = "makeStuckInBlock", at = @At("HEAD"), cancellable = true)
	private void redline$stuckInBlock(BlockState state, Vec3 speedMultiplier, CallbackInfo ci) {
		if ((Object) this == Minecraft.getInstance().player && Redline.EVENTS.post(new BlockSlowdownEvent.Stuck(state)).isCancelled()) {
			ci.cancel();
		}
	}

	/**
	 * Explosion knockback. The client calls this from {@code handleExplosion} through a method
	 * reference, so the method itself is wrapped (local player only).
	 */
	@WrapMethod(method = "pushFromExplosion")
	private void redline$pushFromExplosion(Vec3 impulse, Operation<Void> original) {
		if ((Object) this != Minecraft.getInstance().player) {
			original.call(impulse);
			return;
		}
		VelocityEvent event = Redline.EVENTS.post(new VelocityEvent(VelocityEvent.Source.Explosion, impulse));
		if (!event.isCancelled()) {
			original.call(event.velocity());
		}
	}
}
