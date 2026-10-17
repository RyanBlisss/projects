package dev.redline.module.client;

import dev.redline.Redline;
import dev.redline.event.Priority;
import dev.redline.event.events.RenderHudEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.ui.Anim;
import dev.redline.ui.Fonts;
import dev.redline.ui.Notifications;
import dev.redline.ui.Theme;
import dev.redline.ui.click.Glass;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * The in-game overlay, in the same light style as the click GUI:
 * <ul>
 *   <li>a large "Redline" watermark,</li>
 *   <li>the enabled modules, right-aligned in a corner with their key value — rows slide in from the
 *   screen edge and fade, a thin edge shows Ghost/Blatant,</li>
 *   <li>toggle notifications sliding in at the bottom right ({@link Notifications}).</li>
 * </ul>
 */
public final class HudModule extends Module {
	public enum Corner { TopLeft, TopRight, BottomLeft, BottomRight }

	public enum Sort { Length, Alphabetical, Category }

	private final BoolSetting watermark = bool("Watermark", "Show the Redline logo", true);
	private final EnumSetting<Corner> corner = choice("Position", "Screen corner for the module list", Corner.TopRight);
	private final EnumSetting<Sort> sort = choice("Sort", "Row order", Sort.Length);
	private final BoolSetting showInfo = bool("Info", "Show each module's key value after its name", true);
	private final NumberSetting backdrop = number("Backdrop", "Darkening behind each row, for bright scenes", 0.0, 0.0, 1.0, 0.05);
	private final BoolSetting animate = bool("Animate", "Slide and fade rows in and out", true);
	private final BoolSetting notifications = bool("Notifications", "Slide-in card when a keybind toggles a module", true);
	private final BoolSetting toggleMessages = bool("ToggleMessages", "Chat message when a keybind toggles a module", false);

	// Layout, in GUI pixels.
	private static final int MARGIN = 4;
	private static final int ROW_H = 11;
	private static final int PAD_X = 4;
	private static final int EDGE_W = 1;
	private static final int INFO_GAP = 4;
	private static final float ANIM_SPEED = 14f;

	private static final String VERSION = FabricLoader.getInstance().getModContainer(Redline.MOD_ID)
		.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("");

	/** Per-module row visibility, 0..1. Kept while fading out. */
	private final Map<Module, Float> visibility = new IdentityHashMap<>();
	private final Anim.Clock clock = new Anim.Clock();

	public HudModule() {
		super("HUD", "Watermark, module list and notifications", Category.Client, Style.Ghost);
		on(RenderHudEvent.class, this::render, Priority.LOWEST);
		setEnabled(true);
	}

	public boolean toggleMessages() {
		return toggleMessages.isOn();
	}

	public boolean notifications() {
		return notifications.isOn();
	}

	private record Row(Module module, Component name, Component info, int width, float visibility) {
	}

	private void render(RenderHudEvent event) {
		GuiGraphicsExtractor g = event.graphics();
		Font font = mc.font;
		float dt = clock.tick();

		if (watermark.isOn()) {
			drawWatermark(g, font);
		}
		drawModuleList(g, font, buildRows(font, dt));
		Notifications.render(g, font, dt);
	}

	private void drawWatermark(GuiGraphicsExtractor g, Font font) {
		Component logo = Component.literal("Redline").withStyle(s -> s.withFont(Fonts.logo()));
		Component version = Component.literal(VERSION).withStyle(s -> s.withFont(Fonts.light()));
		boolean listOnLeft = corner.is(Corner.TopLeft);
		// Every face has its baseline 7 px below the draw y, so the 24 px logo reaches ~10 px above it;
		// drawing the version at the same y puts both on one baseline.
		int x = MARGIN + 2;
		int y = MARGIN + 12;
		if (listOnLeft) {
			y = g.guiHeight() - 14; // keep the logo out of the list's way
		}
		// Real 24 px glyphs — scaling 9 px text up would look pixelated.
		g.text(font, logo, x, y, 0xF2FFFFFF, true);
		g.text(font, version, x + font.width(logo) + 3, y, 0xB3FFFFFF, true);
	}

	private void drawModuleList(GuiGraphicsExtractor g, Font font, List<Row> rows) {
		boolean right = corner.is(Corner.TopRight) || corner.is(Corner.BottomRight);
		boolean bottom = corner.is(Corner.BottomLeft) || corner.is(Corner.BottomRight);
		float total = 0;
		for (Row row : rows) {
			total += ROW_H * Anim.easeOutCubic(row.visibility());
		}
		float cy = bottom ? g.guiHeight() - MARGIN - total : MARGIN;
		int screenEdge = right ? g.guiWidth() - MARGIN : MARGIN;

		for (Row row : rows) {
			float shown = Anim.easeOutCubic(row.visibility());
			int h = Math.round(ROW_H * shown);
			if (h <= 0) {
				continue;
			}
			int w = row.width() + PAD_X * 2 + EDGE_W;
			// Slide in from the screen edge as it appears.
			int slide = Math.round((1f - shown) * (w + MARGIN));
			int x = right ? screenEdge - w + slide : screenEdge - slide;
			int y = Math.round(cy);
			float alpha = row.visibility();

			if (backdrop.getDouble() > 0) {
				g.fill(x, y, x + w, y + h, Theme.withAlpha(0xFF000000, backdrop.getFloat() * alpha));
			}
			int edgeX = right ? x + w - EDGE_W : x;
			g.fill(edgeX, y, edgeX + EDGE_W, y + h, Theme.withAlpha(Glass.style(row.module().style()), alpha));

			g.enableScissor(x, y, x + w, y + h);
			int tx = x + PAD_X + (right ? 0 : EDGE_W);
			g.text(font, row.name(), tx, y + 2, Theme.withAlpha(0xFFFFFFFF, alpha), true);
			if (row.info() != null) {
				g.text(font, row.info(), tx + font.width(row.name()) + INFO_GAP, y + 2, Theme.withAlpha(0xFFB9BEC7, alpha), true);
			}
			g.disableScissor();
			cy += ROW_H * shown;
		}
	}

	private List<Row> buildRows(Font font, float dt) {
		for (Module module : Redline.modules().all()) {
			if (module.category() == Category.Client) {
				continue; // HUD, menu: UI, not cheats
			}
			float target = module.isEnabled() && !module.isSuspended() ? 1f : 0f;
			Float current = visibility.get(module);
			if (current == null) {
				if (target == 0f) {
					continue;
				}
				current = animate.isOn() ? 0f : 1f;
			}
			float next = animate.isOn() ? Anim.approach(current, target, ANIM_SPEED, dt) : target;
			if (target == 0f && next < 0.02f) {
				visibility.remove(module);
			} else {
				visibility.put(module, next);
			}
		}

		FontDescription regular = Fonts.ui();
		List<Row> rows = new ArrayList<>(visibility.size());
		for (Map.Entry<Module, Float> entry : visibility.entrySet()) {
			Module module = entry.getKey();
			String info = showInfo.isOn() ? module.hudInfo() : null;
			Component name = Component.literal(module.name()).withStyle(s -> s.withFont(regular));
			Component value = info == null ? null : Component.literal(info).withStyle(s -> s.withFont(regular));
			int width = font.width(name) + (value == null ? 0 : INFO_GAP + font.width(value));
			rows.add(new Row(module, name, value, width, entry.getValue()));
		}

		rows.sort(switch (sort.get()) {
			case Length -> Comparator.comparingInt(Row::width).reversed();
			case Alphabetical -> Comparator.comparing((Row r) -> r.module().name(), String.CASE_INSENSITIVE_ORDER);
			case Category -> Comparator.comparing((Row r) -> r.module().category())
				.thenComparing(r -> r.module().name(), String.CASE_INSENSITIVE_ORDER);
		});
		if (corner.is(Corner.BottomLeft) || corner.is(Corner.BottomRight)) {
			rows = rows.reversed(); // longest row nearest the corner
		}
		return rows;
	}
}
