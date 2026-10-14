package dev.redline.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.Redline;
import dev.redline.event.events.KeyInputEvent;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Inject(method = "keyPress", at = @At("HEAD"))
	private void redline$keyPress(long handle, int action, KeyEvent event, CallbackInfo ci) {
		if (handle == 0L || handle != minecraft.getWindow().handle()) {
			return;
		}
		boolean screenOpen = minecraft.gui.screen() != null;
		Redline.EVENTS.post(new KeyInputEvent(InputConstants.getKey(event), action, screenOpen));
	}
}
