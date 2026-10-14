package dev.redline.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.redline.Redline;
import dev.redline.event.events.AttackEvent;
import dev.redline.event.events.BreakProgressEvent;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMixin {
	@Inject(method = "attack", at = @At("HEAD"), cancellable = true)
	private void redline$beforeAttack(Player player, Entity target, CallbackInfo ci) {
		if (Redline.EVENTS.post(new AttackEvent.Pre(target)).isCancelled()) {
			ci.cancel();
		}
	}

	@Inject(method = "attack", at = @At("TAIL"))
	private void redline$afterAttack(Player player, Entity target, CallbackInfo ci) {
		Redline.EVENTS.post(new AttackEvent.Post(target));
	}

	/** Both mining paths: the instant-break check in startDestroyBlock and per-tick progress in continueDestroyBlock. */
	@WrapOperation(
		method = {"startDestroyBlock", "continueDestroyBlock"},
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;getDestroyProgress(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F")
	)
	private float redline$breakProgress(BlockState state, Player player, BlockGetter level, BlockPos pos, Operation<Float> original) {
		float progress = original.call(state, player, level, pos);
		return Redline.EVENTS.post(new BreakProgressEvent(pos, state, progress)).progress();
	}
}
