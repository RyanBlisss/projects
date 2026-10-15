package dev.redline.mixin;

import dev.redline.Redline;
import dev.redline.event.events.BlockSlowdownEvent;
import dev.redline.event.events.EdgeSafetyEvent;
import dev.redline.event.events.InteractionRangeEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Player.class)
public abstract class PlayerMixin {
	@Inject(method = "entityInteractionRange", at = @At("RETURN"), cancellable = true)
	private void redline$entityRange(CallbackInfoReturnable<Double> cir) {
		if ((Object) this == Minecraft.getInstance().player) {
			cir.setReturnValue(Redline.EVENTS.post(new InteractionRangeEvent(InteractionRangeEvent.Type.Entity, cir.getReturnValueD())).range());
		}
	}

	@Inject(method = "isStayingOnGroundSurface", at = @At("RETURN"), cancellable = true)
	private void redline$edgeSafety(CallbackInfoReturnable<Boolean> cir) {
		if ((Object) this == Minecraft.getInstance().player) {
			cir.setReturnValue(Redline.EVENTS.post(new EdgeSafetyEvent(cir.getReturnValueZ())).safe());
		}
	}

	/** Ground speed factor (soul sand, honey). Player's override is the last in the chain. */
	@Inject(method = "getBlockSpeedFactor", at = @At("RETURN"), cancellable = true)
	private void redline$blockSpeed(CallbackInfoReturnable<Float> cir) {
		if ((Object) this == Minecraft.getInstance().player) {
			cir.setReturnValue(Redline.EVENTS.post(new BlockSlowdownEvent.Speed(cir.getReturnValueF())).factor());
		}
	}

	@Inject(method = "blockInteractionRange", at = @At("RETURN"), cancellable = true)
	private void redline$blockRange(CallbackInfoReturnable<Double> cir) {
		if ((Object) this == Minecraft.getInstance().player) {
			cir.setReturnValue(Redline.EVENTS.post(new InteractionRangeEvent(InteractionRangeEvent.Type.Block, cir.getReturnValueD())).range());
		}
	}
}
