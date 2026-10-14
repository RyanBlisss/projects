package dev.redline.rotation;

/** Yaw/pitch in degrees, Minecraft convention (yaw unbounded, pitch -90 = up, 90 = down). */
public record Rotation(float yaw, float pitch) {
}
