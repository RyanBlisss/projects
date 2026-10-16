package dev.redline.mixin;

import dev.redline.Redline;
import dev.redline.event.events.ClientBrandEvent;
import net.minecraft.client.multiplayer.ClientHandshakePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(ClientHandshakePacketListenerImpl.class)
public abstract class ClientHandshakePacketListenerImplMixin {
	/** The brand sent right after login (Fabric's own patch makes it "fabric"). */
	@ModifyArg(method = "handleLoginFinished", at = @At(value = "INVOKE", target = "Lnet/minecraft/network/protocol/common/custom/BrandPayload;<init>(Ljava/lang/String;)V"))
	private String redline$brand(String brand) {
		return Redline.EVENTS.post(new ClientBrandEvent(brand)).brand();
	}
}
