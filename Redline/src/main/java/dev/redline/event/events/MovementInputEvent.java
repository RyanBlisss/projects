package dev.redline.event.events;

import net.minecraft.client.player.ClientInput;

/**
 * Your keys were just turned into this tick's movement input ({@code ClientInput.tick} in
 * {@code LocalPlayer.aiStep}). Changes to {@code keyPresses}/the move vector here are what you move by, what
 * sprinting checks, and what the input packet tells the server.
 */
public record MovementInputEvent(ClientInput input) {
}
