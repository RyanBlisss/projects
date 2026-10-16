package dev.redline.mixin;

import dev.redline.Redline;
import dev.redline.rotation.Rotation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Draws your own model with the silent (server-side) rotation, the way other players see you. */
@Mixin(LivingEntityRenderer.class)
public abstract class LivingEntityRendererMixin {
	/** Vanilla lets the head turn this far from the body before the body follows. */
	private static final float MAX_HEAD_TURN = 50f;

	@Inject(method = "extractRenderState(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;F)V", at = @At("TAIL"))
	private void redline$silentRotation(LivingEntity entity, LivingEntityRenderState state, float partialTicks, CallbackInfo ci) {
		if (entity != Minecraft.getInstance().player || state.isUpsideDown) {
			return;
		}
		Rotation rotation = Redline.rotations().modelRotation(partialTicks);
		if (rotation == null) {
			return;
		}
		float head = Mth.wrapDegrees(rotation.yaw() - state.bodyRot);
		if (Math.abs(head) > MAX_HEAD_TURN) {
			state.bodyRot = rotation.yaw() - Math.copySign(MAX_HEAD_TURN, head);
			head = Math.copySign(MAX_HEAD_TURN, head);
		}
		state.yRot = head;
		state.xRot = rotation.pitch();
	}
}
