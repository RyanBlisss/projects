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
import dev.redline.ui.Draw;
import dev.redline.ui.Fonts;
import dev.redline.ui.Icons;
import dev.redline.ui.Theme;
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
 * Panel listing enabled modules with their key value, e.g. {@code Speed      1.40}.
 * Values sit in a right-aligned column (the font is monospaced), rows ease in and out.
 */
public final class HudModule extends Module {
	public enum Corner { TopLeft, TopRight, BottomLeft, BottomRight }

	public enum Sort { Length, Alphabetical, Category }

	private final EnumSetting<Corner> corner = choice("Corner", "Screen corner for the panel", Corner.TopLeft);
	private final EnumSetting<Sort> sort = choice("Sort", "Row order", Sort.Category);
	private final BoolSetting showInfo = bool("Info", "Show each module's key value in the right column", true);
	private final BoolSetting header = bool("Header", "Show the title bar", true);
	private final NumberSetting opacity = number("Opacity", "Panel background opacity", 0.9, 0.0, 1.0, 0.05);
	private final BoolSetting animate = bool("Animate", "Ease rows in and out", true);
	private final BoolSetting toggleMessages = bool("ToggleMessages", "Chat message when a keybind toggles a module", true);

	// Layout, in GUI pixels.
	private static final int MARGIN = 4;
	private static final int PAD_X = 6;
	private static final int HEADER_H = 12;
	private static final int ROW_H = 11;
	private static final int BAR_W = 2;
	private static final int COLUMN_GAP = 14;
	// TTF glyphs sit on a baseline 7px below the draw y; these offsets center the x-height (rows) and caps (header).
	private static final int TEXT_Y = 1;
	private static final int HEADER_TEXT_Y = 2;
	private static final float ANIM_SPEED = 18f; // 1/s, ~120 ms to settle

	private static final String VERSION = FabricLoader.getInstance().getModContainer(Redline.MOD_ID)
		.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("");

	/** Per-module row visibility, 0..1. Kept while fading out. */
	private final Map<Module, Float> visibility = new IdentityHashMap<>();
	private float animatedWidth = -1;
	private long lastFrameNanos;

	public HudModule() {
		super("HUD", "Panel listing enabled modules and their key values", Category.Client, Style.Ghost);
		on(RenderHudEvent.class, this::render, Priority.LOWEST);
		setEnabled(true);
	}

	public boolean toggleMessages() {
		return toggleMessages.isOn();
	}

	private record Row(Module module, Component name, Component value, int nameWidth, int valueWidth, float visibility) {
	}

	private void render(RenderHudEvent event) {
		GuiGraphicsExtractor g = event.graphics();
		Font font = mc.font;
		FontDescription regular = Fonts.ui();
		float dt = frameDelta();

		List<Row> rows = buildRows(font, regular, dt);

		// Measure.
		Component title = Component.literal("REDLINE").withStyle(s -> s.withFont(Fonts.uiBold()));
		Component icon = Component.literal(Icons.DOT).withStyle(s -> s.withFont(regular));
		Component version = Component.literal(VERSION).withStyle(s -> s.withFont(regular));
		long active = rows.stream().filter(r -> r.module().isEnabled()).count();
		Component count = Component.literal(active + " active").withStyle(s -> s.withFont(regular));

		int contentWidth = 0;
		if (header.isOn()) {
			contentWidth = font.width(icon) + 4 + font.width(title) + 5 + font.width(version) + COLUMN_GAP + font.width(count);
		}
		for (Row row : rows) {
			contentWidth = Math.max(contentWidth, row.nameWidth() + (row.valueWidth() > 0 ? COLUMN_GAP + row.valueWidth() : 0));
		}

		int targetWidth = contentWidth + PAD_X * 2 + BAR_W;
		animatedWidth = animatedWidth < 0 || !animate.isOn() ? targetWidth : approach(animatedWidth, targetWidth, dt);
		int width = Math.round(animatedWidth);

		float rowsHeight = 0;
		for (Row row : rows) {
			rowsHeight += ROW_H * ease(row.visibility());
		}
		// Vertical bands: border | header | divider | pad, rows, pad | border
		boolean hasRows = !rows.isEmpty();
		int headerHeight = header.isOn() ? HEADER_H : 0;
		int dividerHeight = header.isOn() && hasRows ? 1 : 0;
		int bodyHeight = hasRows ? 1 + Math.round(rowsHeight) + 1 : 0;
		if (headerHeight + bodyHeight == 0) {
			return;
		}
		int height = 1 + headerHeight + dividerHeight + bodyHeight + 1;

		// Place.
		boolean right = corner.is(Corner.TopRight) || corner.is(Corner.BottomRight);
		boolean bottom = corner.is(Corner.BottomLeft) || corner.is(Corner.BottomRight);
		int x = right ? g.guiWidth() - width - MARGIN : MARGIN;
		int y = bottom ? g.guiHeight() - height - MARGIN : MARGIN;

		// Panel.
		float alpha = opacity.getFloat();
		Draw.roundedPanel(g, x, y, width, height, Theme.withAlpha(Theme.PANEL, alpha), Theme.withAlpha(Theme.BORDER, Math.max(alpha, 0.35f)));

		int cy = y + 1;
		if (header.isOn()) {
			g.fill(x + 1, cy, x + width - 1, cy + HEADER_H, Theme.withAlpha(Theme.PANEL_HEADER, alpha));
			int tx = x + PAD_X + BAR_W;
			int ty = cy + HEADER_TEXT_Y;
			g.text(font, icon, tx, ty, Theme.ACCENT, false);
			tx += font.width(icon) + 4;
			g.text(font, title, tx, ty, Theme.TEXT, false);
			tx += font.width(title) + 5;
			g.text(font, version, tx, ty, Theme.TEXT_FAINT, false);
			g.text(font, count, x + width - PAD_X - font.width(count), ty, Theme.TEXT_DIM, false);
			cy += HEADER_H;
			if (dividerHeight > 0) {
				g.fill(x + 1, cy, x + width - 1, cy + 1, Theme.DIVIDER);
				cy += 1;
			}
		}
		cy += 1; // body top padding

		// Rows. Each is clipped to its animated height, so rows slide rather than overlap.
		for (Row row : rows) {
			float shown = ease(row.visibility());
			int rowHeight = Math.round(ROW_H * shown);
			if (rowHeight <= 0) {
				continue;
			}

			g.enableScissor(x + 1, cy, x + width - 1, cy + rowHeight);
			// Bar shows ghost/blatant at a glance.
			int barColor = Theme.withAlpha(Theme.style(row.module().style()), row.visibility());
			g.fill(x + 3, cy + 2, x + 3 + BAR_W, cy + ROW_H - 2, barColor);

			int tx = x + PAD_X + BAR_W;
			int ty = cy + TEXT_Y;
			g.text(font, row.name(), tx, ty, Theme.withAlpha(Theme.TEXT, row.visibility()), false);
			if (row.valueWidth() > 0) {
				g.text(font, row.value(), x + width - PAD_X - row.valueWidth(), ty, Theme.withAlpha(Theme.TEXT_DIM, row.visibility()), false);
			}
			g.disableScissor();
			cy += rowHeight;
		}
	}

	private List<Row> buildRows(Font font, FontDescription regular, float dt) {
		for (Module module : Redline.modules().all()) {
			if (module.category() == Category.Client) {
				continue; // HUD, menu: UI, not cheats
			}
			float target = module.isEnabled() ? 1f : 0f;
			Float current = visibility.get(module);
			if (current == null) {
				if (target == 0f) {
					continue;
				}
				current = animate.isOn() ? 0f : 1f;
			}
			float next = animate.isOn() ? approach(current, target, dt) : target;
			if (target == 0f && next < 0.02f) {
				visibility.remove(module);
			} else {
				visibility.put(module, next);
			}
		}

		List<Row> rows = new ArrayList<>(visibility.size());
		for (Map.Entry<Module, Float> entry : visibility.entrySet()) {
			Module module = entry.getKey();
			String info = showInfo.isOn() ? module.hudInfo() : null;
			Component name = Component.literal(module.name()).withStyle(s -> s.withFont(regular));
			Component value = Component.literal(info == null ? "" : info).withStyle(s -> s.withFont(Fonts.mono()));
			rows.add(new Row(module, name, value, font.width(name), info == null ? 0 : font.width(value), entry.getValue()));
		}

		rows.sort(switch (sort.get()) {
			case Length -> Comparator.comparingInt((Row r) -> r.nameWidth() + r.valueWidth()).reversed();
			case Alphabetical -> Comparator.comparing((Row r) -> r.module().name(), String.CASE_INSENSITIVE_ORDER);
			case Category -> Comparator.comparing((Row r) -> r.module().category())
				.thenComparing(r -> r.module().name(), String.CASE_INSENSITIVE_ORDER);
		});
		return rows;
	}

	private float frameDelta() {
		long now = System.nanoTime();
		float dt = lastFrameNanos == 0 ? 0f : (now - lastFrameNanos) / 1_000_000_000f;
		lastFrameNanos = now;
		return Math.min(dt, 0.1f);
	}

	/** Frame-rate independent exponential approach. */
	private static float approach(float current, float target, float dt) {
		float next = current + (target - current) * (1f - (float) Math.exp(-ANIM_SPEED * dt));
		return Math.abs(target - next) < 0.01f ? target : next;
	}

	private static float ease(float t) {
		// easeOutCubic
		float inv = 1f - t;
		return 1f - inv * inv * inv;
	}
}
