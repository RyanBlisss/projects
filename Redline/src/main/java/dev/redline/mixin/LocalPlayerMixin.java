package dev.redline.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.redline.Redline;
import dev.redline.event.events.ItemSlowdownEvent;
import dev.redline.event.events.MovementInputEvent;
import dev.redline.event.events.PhysicsEvent;
import dev.redline.event.events.MovementPacketEvent;
import dev.redline.event.events.PlayerMoveEvent;
import dev.redline.event.events.PlayerUpdateEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LocalPlayer.class)
public abstract class LocalPlayerMixin {
	/** Right before {@code super.aiStep()}, which runs travel/move physics. */
	@Inject(
		method = "aiStep",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/AbstractClientPlayer;aiStep()V")
	)
	private void redline$beforePhysics(CallbackInfo ci) {
		Redline.EVENTS.post(PlayerUpdateEvent.INSTANCE);
		Redline.EVENTS.post(PhysicsEvent.Pre.INSTANCE);
	}

	@Inject(
		method = "aiStep",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/AbstractClientPlayer;aiStep()V", shift = At.Shift.AFTER)
	)
	private void redline$afterPhysics(CallbackInfo ci) {
		Redline.EVENTS.post(PhysicsEvent.Post.INSTANCE);
	}

	/** Keys → this tick's movement input; before sprint logic, physics and the input packet use it. */
	@Inject(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/ClientInput;tick()V", shift = At.Shift.AFTER))
	private void redline$afterInput(CallbackInfo ci) {
		Redline.EVENTS.post(new MovementInputEvent(((LocalPlayer) (Object) this).input));
	}

	/** {@code sendChanges} builds the tick's movement packet; it runs from {@code Minecraft.tick} after all entities ticked. */
	@Inject(method = "sendChanges", at = @At("HEAD"))
	private void redline$beforeMovementPacket(CallbackInfo ci) {
		Redline.EVENTS.post(MovementPacketEvent.Pre.INSTANCE);
	}

	@Inject(method = "sendChanges", at = @At("TAIL"))
	private void redline$afterMovementPacket(CallbackInfo ci) {
		Redline.EVENTS.post(MovementPacketEvent.Post.INSTANCE);
	}

	@Inject(method = "itemUseSpeedMultiplier", at = @At("RETURN"), cancellable = true)
	private void redline$itemUseSpeed(CallbackInfoReturnable<Float> cir) {
		cir.setReturnValue(Redline.EVENTS.post(new ItemSlowdownEvent(cir.getReturnValueF(), true)).speed());
	}

	@Inject(method = "isSlowDueToUsingItem", at = @At("RETURN"), cancellable = true)
	private void redline$itemUseStopsSprint(CallbackInfoReturnable<Boolean> cir) {
		if (cir.getReturnValueZ()) {
			cir.setReturnValue(Redline.EVENTS.post(new ItemSlowdownEvent(1f, true)).stopsSprint());
		}
	}

	@WrapMethod(method = "move")
	private void redline$move(MoverType moverType, Vec3 delta, Operation<Void> original) {
		if (moverType != MoverType.SELF) {
			original.call(moverType, delta);
			return;
		}
		PlayerMoveEvent event = Redline.EVENTS.post(new PlayerMoveEvent(delta));
		original.call(moverType, event.movement());
	}
}
