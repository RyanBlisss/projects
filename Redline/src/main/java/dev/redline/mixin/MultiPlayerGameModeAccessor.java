package dev.redline.mixin;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(MultiPlayerGameMode.class)
public interface MultiPlayerGameModeAccessor {
	/** Ticks to wait after breaking a block before mining the next; vanilla sets 5. */
	@Accessor("destroyDelay")
	int redline$getDestroyDelay();

	@Accessor("destroyDelay")
	void redline$setDestroyDelay(int delay);

	/** Sends {@code ServerboundSetCarriedItemPacket} if the selected hotbar slot changed. */
	@Invoker("ensureHasSentCarriedItem")
	void redline$syncSelectedSlot();
}
