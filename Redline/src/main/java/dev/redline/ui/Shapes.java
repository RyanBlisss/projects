package dev.redline.ui;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import dev.redline.Redline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

/**
 * Pre-rendered shape textures for {@link Draw}: an anti-aliased quarter circle (rounded corners) and a
 * soft shadow corner. Made once, then stamped and stretched with linear filtering — far cheaper than
 * drawing curves pixel by pixel every frame. Coordinates here are real screen pixels.
 */
final class Shapes {
	private static final int SIZE = 64;
	private static final Identifier CORNER = Identifier.fromNamespaceAndPath(Redline.MOD_ID, "dynamic/corner");
	private static final Identifier SHADOW = Identifier.fromNamespaceAndPath(Redline.MOD_ID, "dynamic/shadow");
	private static boolean ready;

	private Shapes() {
	}

	/** A texture sampled smoothly when scaled (vanilla's dynamic textures use nearest-neighbor). */
	private static final class SmoothTexture extends DynamicTexture {
		SmoothTexture(String label, NativeImage image) {
			super(() -> label, image);
			this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		}
	}

	private static void init() {
		if (ready) {
			return;
		}
		ready = true;
		// Quarter disc whose center is the texture's bottom-right corner: alpha = pixel coverage.
		NativeImage corner = new NativeImage(SIZE, SIZE, false);
		// Shadow corner: full at the bottom-right (the panel's corner), fading out over the texture.
		NativeImage shadow = new NativeImage(SIZE, SIZE, false);
		for (int py = 0; py < SIZE; py++) {
			for (int px = 0; px < SIZE; px++) {
				double dx = SIZE - (px + 0.5);
				double dy = SIZE - (py + 0.5);
				double dist = Math.sqrt(dx * dx + dy * dy);
				double coverage = Math.clamp(SIZE - dist + 0.5, 0.0, 1.0);
				corner.setPixel(px, py, ((int) Math.round(coverage * 255) << 24) | 0xFFFFFF);
				double t = Math.clamp(dist / SIZE, 0.0, 1.0);
				double falloff = (1 - t) * (1 - t) * (1 - t);
				shadow.setPixel(px, py, ((int) Math.round(falloff * 255) << 24) | 0xFFFFFF);
			}
		}
		Minecraft mc = Minecraft.getInstance();
		mc.getTextureManager().register(CORNER, new SmoothTexture("redline corner", corner));
		mc.getTextureManager().register(SHADOW, new SmoothTexture("redline shadow", shadow));
	}

	/** One rounded corner of size {@code r}; flips choose which corner (default: top-left). */
	static void corner(GuiGraphicsExtractor g, int x, int y, int r, boolean flipX, boolean flipY, int color) {
		init();
		stamp(g, CORNER, x, y, r, r, 0, 0, SIZE, SIZE, flipX, flipY, color);
	}

	/** Shadow around the rectangle (x0,y0)-(x1,y1), extending {@code spread} pixels outward. */
	static void shadowFrame(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int spread, int color) {
		init();
		int w = x1 - x0;
		int h = y1 - y0;
		// Corners.
		stamp(g, SHADOW, x0 - spread, y0 - spread, spread, spread, 0, 0, SIZE, SIZE, false, false, color);
		stamp(g, SHADOW, x1, y0 - spread, spread, spread, 0, 0, SIZE, SIZE, true, false, color);
		stamp(g, SHADOW, x0 - spread, y1, spread, spread, 0, 0, SIZE, SIZE, false, true, color);
		stamp(g, SHADOW, x1, y1, spread, spread, 0, 0, SIZE, SIZE, true, true, color);
		// Edges: the texture's last column/row (pure vertical/horizontal falloff), stretched.
		stamp(g, SHADOW, x0, y0 - spread, w, spread, SIZE - 1, 0, 1, SIZE, false, false, color);
		stamp(g, SHADOW, x0, y1, w, spread, SIZE - 1, 0, 1, SIZE, false, true, color);
		stamp(g, SHADOW, x0 - spread, y0, spread, h, 0, SIZE - 1, SIZE, 1, false, false, color);
		stamp(g, SHADOW, x1, y0, spread, h, 0, SIZE - 1, SIZE, 1, true, false, color);
		// Center (mostly hidden by the panel; keeps translucent panels from showing a hole).
		g.fill(x0, y0, x1, y1, color);
	}

	private static void stamp(GuiGraphicsExtractor g, Identifier texture, int x, int y, int w, int h,
	                          int u, int v, int srcW, int srcH, boolean flipX, boolean flipY, int color) {
		if (w <= 0 || h <= 0) {
			return;
		}
		// A negative source size samples the texture backwards: that's how one corner serves all four.
		g.blit(RenderPipelines.GUI_TEXTURED, texture, x, y,
			flipX ? u + srcW : u, flipY ? v + srcH : v, w, h,
			flipX ? -srcW : srcW, flipY ? -srcH : srcH, SIZE, SIZE, color);
	}
}
