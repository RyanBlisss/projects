package dev.redline.event.events;

import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;

/**
 * Posted every frame while the world is being extracted for rendering.
 * <p>
 * Draw with the vanilla gizmo API ({@code net.minecraft.gizmos.Gizmos.cuboid / line / point / billboardText}):
 * gizmo collection for this frame is active while this event runs, and vanilla renders the result.
 * This keeps world drawing independent of Sodium/Iris, which replace the terrain renderer but not gizmos.
 */
public record RenderWorldEvent(Camera camera, DeltaTracker deltaTracker, float partialTick) {
}
