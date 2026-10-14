package dev.redline.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.redline.Redline;
import dev.redline.event.events.VelocityEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
	/** Server-set velocity (knockback etc.). Runs on the main thread, after the packet was handed over. */
	@WrapOperation(
		method = "handleSetEntityMotion",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;lerpMotion(Lnet/minecraft/world/phys/Vec3;)V")
	)
	private void redline$onSetMotion(Entity entity, Vec3 movement, Operation<Void> original) {
		if (entity != Minecraft.getInstance().player) {
			original.call(entity, movement);
			return;
		}
		VelocityEvent event = Redline.EVENTS.post(new VelocityEvent(VelocityEvent.Source.Motion, movement));
		if (!event.isCancelled()) {
			original.call(entity, event.velocity());
		}
	}
}
