package dev.redline.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Minecraft.class)
public interface MinecraftAccessor {
	/** Ticks until the next right-click (use/place) is allowed; vanilla sets 4. */
	@Accessor("rightClickDelay")
	int redline$getRightClickDelay();

	@Accessor("rightClickDelay")
	void redline$setRightClickDelay(int delay);

	/** Vanilla left click: attack the crosshair entity, start mining, or miss (with all packets). */
	@Invoker("startAttack")
	boolean redline$startAttack();

	/** Vanilla right click: interact with entity/block or use the held item. */
	@Invoker("startUseItem")
	void redline$startUseItem();
}
