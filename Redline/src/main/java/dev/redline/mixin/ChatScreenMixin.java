package dev.redline.mixin;

import dev.redline.Redline;
import dev.redline.event.events.ChatSendEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Intercepts submitted chat lines at the earliest point, before chat signing or any other mod
 * (e.g. No Chat Reports) processes them, so {@code .commands} never leave the client.
 */
@Mixin(ChatScreen.class)
public abstract class ChatScreenMixin {
	@Inject(method = "handleChatInput", at = @At("HEAD"), cancellable = true)
	private void redline$onChatInput(String msg, boolean addToRecent, CallbackInfo ci) {
		String trimmed = msg.trim();
		if (trimmed.isEmpty()) {
			return;
		}

		ChatSendEvent event = Redline.EVENTS.post(new ChatSendEvent(trimmed));
		if (event.isCancelled()) {
			if (addToRecent) {
				// Keep up-arrow history working for commands too.
				Minecraft.getInstance().gui.hud.getChat().addRecentChat(trimmed);
			}
			ci.cancel();
		}
	}
}
