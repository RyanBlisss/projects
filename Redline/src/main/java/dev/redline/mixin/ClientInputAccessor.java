package dev.redline.mixin;

import net.minecraft.client.player.ClientInput;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ClientInput.class)
public interface ClientInputAccessor {
	/** (left − right, forward − back), normalized — what the keys turned into this tick. */
	@Accessor("moveVector")
	void redline$setMoveVector(Vec2 moveVector);
}
