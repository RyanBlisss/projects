package dev.redline.event.events;

import dev.redline.event.Cancellable;

/**
 * You pressed use (right click): posted at the start of vanilla's {@code Minecraft.startUseItem}, before
 * anything is used or sent. Cancel to keep this press from doing anything. Modules using items themselves
 * (through {@code MultiPlayerGameMode}) don't trigger it.
 */
public final class UseItemEvent extends Cancellable {
}
