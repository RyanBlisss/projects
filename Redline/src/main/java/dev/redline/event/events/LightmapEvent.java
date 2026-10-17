package dev.redline.event.events;

import net.minecraft.client.renderer.state.LightmapRenderState;

/** The lightmap's inputs were just computed for this frame; change them to change how bright the world is. */
public record LightmapEvent(LightmapRenderState state) {
}
