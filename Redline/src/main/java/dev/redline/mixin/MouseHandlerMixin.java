package dev.redline.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.Redline;
import dev.redline.event.events.KeyInputEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	/**
	 * Mouse buttons are binds too: each press/release is posted as a {@link KeyInputEvent} with a mouse
	 * {@link InputConstants.Key}, exactly like a keyboard key, so every module that reads binds works with them.
	 */
	@Inject(method = "onButton", at = @At("HEAD"))
	private void redline$button(long handle, MouseButtonInfo info, int action, CallbackInfo ci) {
		if (handle != minecraft.getWindow().handle()) {
			return;
		}
		boolean screenOpen = minecraft.gui.screen() != null;
		Redline.EVENTS.post(new KeyInputEvent(InputConstants.Type.MOUSE.getOrCreate(info.button()), action, screenOpen));
	}
}
