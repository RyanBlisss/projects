package dev.redline.mixin;

import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ClientboundMoveEntityPacket.class)
public interface ClientboundMoveEntityPacketAccessor {
	/** The moved entity's id (vanilla only exposes it through a level lookup). */
	@Accessor("entityId")
	int redline$getEntityId();
}
