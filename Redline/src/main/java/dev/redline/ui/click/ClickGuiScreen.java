package dev.redline.ui.click;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.Redline;
import dev.redline.config.BuiltInConfigs;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.client.MenuModule;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.KeySetting;
import dev.redline.setting.NumberSetting;
import dev.redline.setting.Setting;
import dev.redline.setting.StringSetting;
import dev.redline.ui.Anim;
import dev.redline.ui.Draw;
import dev.redline.ui.Fonts;
import dev.redline.ui.Notifications;
import dev.redline.ui.Text;
import dev.redline.ui.Theme;
import dev.redline.ui.menu.MenuScreen;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * The mouse-driven click GUI: one frosted panel per category over the blurred game.
 * <ul>
 *   <li>Left-click a module: toggle. Right-click: open its settings inline.</li>
 *   <li>Drag a panel by its title; scroll inside a long panel.</li>
 *   <li>Settings: switches, sliders (drag; scroll for single steps), choices (left/right-click cycles),
 *   text fields and key binds (click, then type / press a key; Esc or Delete unbinds).</li>
 * </ul>
 * Drawn immediate-mode: every frame records clickable regions ({@link Hit}), the next click tests them.
 */
public final class ClickGuiScreen extends Screen {
	static final int PANEL_W = 116;
	static final int HEADER_H = 26;
	static final int ROW_H = 16;
	static final int SETTING_H = 15;
	static final int SLIDER_H = 20;
	static final int RADIUS = 2;
	private static final int MARGIN = 10;
	private static final int GAP = 8;

	/** Panel positions, remembered for the session. */
	private static final Map<Category, int[]> positions = new EnumMap<>(Category.class);

	private final MenuModule owner;
	private final List<Panel> panels = new ArrayList<>();
	private final List<Hit> hits = new ArrayList<>();
	private final Anim.Clock clock = new Anim.Clock();
	/** Per-module and per-switch animation state (0..1). */
	private final Map<Object, Float> anim = new IdentityHashMap<>();

	/** A soft circle spreading from a click on a module row. */
	private record Ripple(Module module, double x, double y, long start) {
	}

	private static final float RIPPLE_TIME = 0.55f;
	private final List<Ripple> ripples = new ArrayList<>();

	private float open;
	private float dt;
	private Panel dragging;
	private int dragDx;
	private Hit sliding;
	private KeySetting capturing;
	private StringSetting editing;
	private final StringBuilder buffer = new StringBuilder();
	private boolean closeKeyArmed;
	private String hint;

	/** Where closing goes: the title screen or server list it was opened from, or null in game. */
	private final Screen parent;

	public ClickGuiScreen(MenuModule owner, Screen parent) {
		super(Component.literal("Redline"));
		this.owner = owner;
		this.parent = parent;
		for (Category category : Category.values()) {
			panels.add(new Panel(category));
		}
	}

	@Override
	protected void init() {
		// Default layout: as many columns as fit; extra panels go under the column that ends highest.
		int columns = Math.max(1, (width - MARGIN * 2 + GAP) / (PANEL_W + GAP));
		int[] bottoms = new int[columns];
		java.util.Arrays.fill(bottoms, MARGIN + 12);
		for (Panel panel : panels) {
			int[] saved = positions.get(panel.category);
			if (saved != null) {
				panel.x = saved[0];
				panel.y = saved[1];
				continue;
			}
			int column = 0;
			for (int c = 1; c < columns; c++) {
				if (bottoms[c] < bottoms[column]) {
					column = c;
				}
			}
			panel.x = MARGIN + column * (PANEL_W + GAP);
			panel.y = bottoms[column];
			bottoms[column] += HEADER_H + panel.modules().size() * ROW_H + 6 + GAP;
		}
	}

	/** One rectangle that reacts to the mouse. Recorded while drawing; later ones are on top. */
	record Hit(int x, int y, int w, int h, Click click, Drag drag, Scroll scroll, String hint) {
		boolean contains(double mx, double my) {
			return mx >= x && mx < x + w && my >= y && my < y + h;
		}
	}

	interface Click {
		void click(int button, double mx, double my);
	}

	interface Drag {
		void drag(double mx);
	}

	interface Scroll {
		void scroll(double amount);
	}

	private final class Panel {
		final Category category;
		int x;
		int y;
		float scroll;
		int contentHeight;

		Panel(Category category) {
			this.category = category;
		}

		List<Module> modules() {
			return Redline.modules().inCategory(category);
		}
	}

	// ---- drawing ------------------------------------------------------------

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		extractBlurredBackground(g);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
		dt = clock.tick();
		open = Anim.approach(open, 1f, 6f, dt);
		float alpha = Anim.easeOutCubic(open);
		hits.clear();
		hint = null;

		g.fill(0, 0, width, height, Theme.withAlpha(Glass.SCRIM, alpha));
		for (int i = 0; i < panels.size(); i++) {
			// Panels pop in one after another: a small overshoot, then settle ("jelly").
			float t = Math.clamp(open * 1.6f - i * 0.12f, 0f, 1f);
			drawPanel(g, panels.get(i), mouseX, mouseY, Anim.easeOutCubic(t) * alpha, 0.86f + 0.14f * Anim.easeOutBack(t));
		}
		drawDock(g, mouseX, mouseY, alpha);

		for (int i = hits.size() - 1; i >= 0; i--) {
			Hit hit = hits.get(i);
			if (hit.contains(mouseX, mouseY)) {
				hint = hit.hint();
				break;
			}
		}
		if (hint != null && !hint.isEmpty()) {
			Font font = minecraft.font;
			Component text = Text.plain(hint, Fonts.ui());
			int w = font.width(text) + 12;
			int hx = (width - w) / 2;
			int hy = height - 22;
			Draw.softShadow(g, hx, hy, w, 14, RADIUS, alpha);
			Draw.roundRect(g, hx, hy, w, 14, RADIUS, Theme.withAlpha(Glass.PANEL, alpha));
			g.text(font, text, hx + 6, hy + 3, Theme.withAlpha(Glass.TEXT_OFF, alpha), false);
		}
	}

	private void drawPanel(GuiGraphicsExtractor g, Panel panel, int mouseX, int mouseY, float alpha, float scale) {
		Font font = minecraft.font;
		int x = panel.x;
		int y = panel.y;
		int maxBody = Math.max(ROW_H * 3, height - y - HEADER_H - MARGIN);
		int body = Math.min(panel.contentHeight, maxBody);
		int h = HEADER_H + body + 4;

		g.pose().pushMatrix();
		g.pose().translate(x + PANEL_W / 2f, y + h / 2f);
		g.pose().scale(scale, scale);
		g.pose().translate(-(x + PANEL_W / 2f), -(y + h / 2f));

		Draw.softShadow(g, x, y, PANEL_W, h, RADIUS, alpha);
		Draw.roundRect(g, x, y, PANEL_W, h, RADIUS, Theme.withAlpha(Glass.PANEL, alpha));
		Draw.roundRect(g, x, y, PANEL_W, HEADER_H, RADIUS, Theme.withAlpha(Glass.HEADER, alpha), true, false);

		// Title: large and light, with the category's color as a small dot; the header is the drag handle.
		Draw.roundRect(g, x + 8, y + 12, 4, 4, 2, Theme.withAlpha(Theme.color(panel.category), alpha));
		g.text(font, Text.plain(panel.category.name(), Fonts.title()), x + 16, y + 10, Theme.withAlpha(Glass.TITLE, alpha), false);
		String count = String.valueOf(panel.modules().stream().filter(Module::isEnabled).count());
		Component countText = Text.plain(count, Fonts.light());
		g.text(font, countText, x + PANEL_W - 9 - font.width(countText), y + 10, Theme.withAlpha(Glass.TEXT_FAINT, alpha), false); // same baseline as the title
		hits.add(new Hit(x, y, PANEL_W, HEADER_H, (button, mx, my) -> {
			dragging = panel;
			dragDx = (int) mx - panel.x;
		}, null, null, ""));

		// Body, clipped and scrollable.
		int top = y + HEADER_H;
		panel.scroll = Math.clamp(panel.scroll, 0f, Math.max(0, panel.contentHeight - body));
		g.enableScissor(x, top, x + PANEL_W, top + body + 2);
		int cy = top + 2 - Math.round(panel.scroll);
		int startY = cy;
		hits.add(new Hit(x, top, PANEL_W, body + 4, null, null, amount -> panel.scroll -= (float) amount * ROW_H, ""));
		for (Module module : panel.modules()) {
			cy = drawModule(g, module, x, cy, top, top + body, mouseX, mouseY, alpha);
		}
		panel.contentHeight = cy - startY + 2;
		g.disableScissor();

		if (panel.contentHeight > body) {
			// Thin scroll indicator.
			int barH = Math.max(10, body * body / panel.contentHeight);
			int barY = top + Math.round((body - barH) * (panel.scroll / (panel.contentHeight - body)));
			Draw.roundRect(g, x + PANEL_W - 4, barY, 2, barH, 1, Theme.withAlpha(Glass.TRACK, alpha));
		}
		g.pose().popMatrix();
	}

	private int drawModule(GuiGraphicsExtractor g, Module module, int x, int y, int clipTop, int clipBottom,
	                       int mouseX, int mouseY, float alpha) {
		Font font = minecraft.font;
		int styleColor = Glass.style(module.style());
		float on = animate(module, module.isEnabled() ? 1f : 0f, 8f);
		boolean visible = y + ROW_H > clipTop && y < clipBottom;
		boolean hovered = visible && mouseX >= x && mouseX < x + PANEL_W && mouseY >= y && mouseY < y + ROW_H
			&& mouseY >= clipTop && mouseY < clipBottom;

		if (hovered && on < 1f) {
			g.fill(x, y, x + PANEL_W, y + ROW_H, Theme.withAlpha(Glass.HOVER, alpha));
		}
		// Enabled: a solid accent bar sweeps across the row, the name turns white.
		if (on > 0) {
			float sweep = Anim.easeOutCubic(on);
			Draw.roundRect(g, x, y, PANEL_W * sweep, ROW_H, 0, Theme.withAlpha(Glass.ACCENT, alpha));
			if (hovered) {
				Draw.roundRect(g, x, y, PANEL_W * sweep, ROW_H, 0, Theme.withAlpha(0x14FFFFFF, alpha));
			}
		}
		drawRipples(g, module, x, y, clipTop, clipBottom, on, alpha);
		int textColor = lerpColor(Glass.TEXT, 0xFFFFFFFF, on);
		g.text(font, Text.plain(module.name(), Fonts.ui()), x + 10, y + 5, Theme.withAlpha(textColor, alpha), false);

		// Style tag: a small dot in the module's style color (dual-style modules show it strongly).
		int dotColor = on > 0.5f ? 0xFFFFFFFF : styleColor;
		Draw.roundRect(g, x + PANEL_W - 13, y + 7, 3, 3, 1.5f, Theme.withAlpha(dotColor, (module.isDualStyle() ? 0.9f : 0.4f) * alpha));

		Object expandKey = module.settings();
		float expanded = animate(expandKey, isExpanded(module) ? 1f : 0f, 9f);
		if (visible) {
			hits.add(new Hit(x, Math.max(y, clipTop), PANEL_W, Math.min(y + ROW_H, clipBottom) - Math.max(y, clipTop), (button, mx, my) -> {
				ripples.add(new Ripple(module, mx, my, System.nanoTime()));
				if (button == InputConstants.MOUSE_BUTTON_LEFT) {
					module.toggle();
				} else if (button == InputConstants.MOUSE_BUTTON_RIGHT) {
					setExpanded(module, !isExpanded(module));
				}
			}, null, null, module.description() + (module.isDualStyle() ? "  ·  " + module.style().name() : "")));
		}
		int next = y + ROW_H;
		if (expanded <= 0f) {
			return next;
		}

		// Settings, sliding open.
		int settingsTop = next;
		int full = settingsHeight(module);
		int shown = Math.round(full * Anim.easeOutCubic(expanded));
		g.enableScissor(x, Math.max(settingsTop, clipTop), x + PANEL_W, Math.min(settingsTop + shown, clipBottom));
		g.fill(x + 4, settingsTop, x + PANEL_W - 4, settingsTop + shown, Theme.withAlpha(Glass.SETTINGS_BG, alpha));
		int sy = settingsTop + 1;
		int index = 0;
		int clip = Math.min(settingsTop + shown, clipBottom);
		for (Setting<?> setting : module.settings()) {
			if (setting.isVisible()) {
				sy = drawSetting(g, module, setting, x, sy, clipTop, clip, mouseX, mouseY, alpha, reveal(expanded, index++));
			}
		}
		drawSetting(g, module, module.bind(), x, sy, clipTop, clip, mouseX, mouseY, alpha, reveal(expanded, index));
		g.disableScissor(); // back to the panel's clip
		return settingsTop + shown;
	}

	/** Ripples on this module's row: they grow from the click point and fade, clipped to the row. */
	private void drawRipples(GuiGraphicsExtractor g, Module module, int x, int y, int clipTop, int clipBottom, float on, float alpha) {
		long now = System.nanoTime();
		ripples.removeIf(r -> (now - r.start()) / 1e9f > RIPPLE_TIME);
		int top = Math.max(y, clipTop);
		int bottom = Math.min(y + ROW_H, clipBottom);
		if (bottom <= top) {
			return;
		}
		for (Ripple ripple : ripples) {
			if (ripple.module() != module) {
				continue;
			}
			float t = (now - ripple.start()) / 1e9f / RIPPLE_TIME;
			float radius = Anim.easeOutCubic(t) * PANEL_W;
			int color = on > 0.5f ? 0xFFFFFFFF : 0xFF000000;
			float strength = (on > 0.5f ? 0.30f : 0.10f) * (1f - t) * alpha;
			g.enableScissor(x, top, x + PANEL_W, bottom);
			Draw.roundRect(g, (float) ripple.x() - radius, (float) ripple.y() - radius, radius * 2, radius * 2, radius,
				Theme.withAlpha(color, strength));
			g.disableScissor();
		}
	}

	private int settingsHeight(Module module) {
		int h = 2;
		for (Setting<?> setting : module.settings()) {
			if (setting.isVisible()) {
				h += setting instanceof NumberSetting ? SLIDER_H : SETTING_H;
			}
		}
		return h + SETTING_H; // + bind
	}

	/** Each setting row arrives a moment after the one above it. */
	private static float reveal(float expanded, int index) {
		return Anim.easeOutCubic(Math.clamp(expanded * 1.8f - index * 0.07f, 0f, 1f));
	}

	private int drawSetting(GuiGraphicsExtractor g, Module module, Setting<?> setting, int x, int y, int clipTop, int clipBottom,
	                        int mouseX, int mouseY, float alpha, float reveal) {
		Font font = minecraft.font;
		alpha *= reveal;
		g.pose().pushMatrix();
		g.pose().translate(0, (1f - reveal) * -5f); // slide down into place
		int accent = Glass.ACCENT;
		int h = setting instanceof NumberSetting ? SLIDER_H : SETTING_H;
		int left = x + 12;
		int right = x + PANEL_W - 10;
		boolean visible = y + h > clipTop && y < clipBottom;
		boolean hovered = visible && mouseX >= x + 4 && mouseX < x + PANEL_W - 4 && mouseY >= y && mouseY < y + h
			&& mouseY >= clipTop && mouseY < clipBottom;
		if (hovered) {
			g.fill(x + 4, y, x + PANEL_W - 4, y + h, Theme.withAlpha(Glass.HOVER, alpha));
		}
		int labelColor = Theme.withAlpha(Glass.TEXT_OFF, alpha);
		g.text(font, Text.plain(setting.name(), Fonts.ui()), left, y + 3, labelColor, false);

		Click click = null;
		Drag drag = null;
		Scroll scroll = null;
		switch (setting) {
			case BoolSetting bool -> {
				float t = animate(bool, bool.isOn() ? 1f : 0f, 10f);
				int sw = 14;
				int sx = right - sw;
				Draw.roundRect(g, sx, y + 3, sw, 8, 4, Theme.withAlpha(lerpColor(0xFFC9CCD2, accent, t), alpha));
				int knob = sx + 1 + Math.round(t * (sw - 8));
				Draw.roundRect(g, knob, y + 4, 6, 6, 3, Theme.withAlpha(Glass.KNOB, alpha));
				click = (button, mx, my) -> bool.set(!bool.isOn());
			}
			case NumberSetting number -> {
				Component value = Text.plain(number.display(), Fonts.mono());
				g.text(font, value, right - font.width(value), y + 3, Theme.withAlpha(Glass.TEXT, alpha), false);
				int trackY = y + 13;
				double f = (number.getDouble() - number.min()) / Math.max(1e-9, number.max() - number.min());
				float shown = animate(number, (float) f, 14f);
				g.fill(left, trackY, right, trackY + 2, Theme.withAlpha(Glass.TRACK, alpha));
				g.fill(left, trackY, left + Math.round((right - left) * shown), trackY + 2, Theme.withAlpha(accent, alpha));
				int kx = left + Math.round((right - left) * shown);
				Draw.roundRect(g, kx - 3, trackY - 2, 6, 6, 3, Theme.withAlpha(Glass.KNOB, alpha));
				Draw.roundRect(g, kx - 2, trackY - 1, 4, 4, 2, Theme.withAlpha(accent, alpha));
				drag = mx -> number.set(number.min() + Math.clamp((mx - left) / (right - left), 0, 1) * (number.max() - number.min()));
				Drag d = drag;
				click = (button, mx, my) -> d.drag(mx);
				scroll = amount -> number.set(number.getDouble() + Math.signum(amount) * number.step());
			}
			case EnumSetting<?> choice -> {
				Component value = Text.plain(choice.display(), Fonts.ui());
				int color = Glass.TEXT;
				g.text(font, value, right - font.width(value), y + 3, Theme.withAlpha(color, alpha), false);
				click = (button, mx, my) -> choice.cycle(button == InputConstants.MOUSE_BUTTON_RIGHT ? -1 : 1);
				scroll = amount -> choice.cycle(amount > 0 ? -1 : 1);
			}
			case KeySetting key -> {
				String text = key == capturing ? "press a key or mouse button…" : key.isBound() ? key.display() : "none";
				Component value = Text.plain(text, Fonts.mono());
				g.text(font, value, right - font.width(value), y + 3,
					Theme.withAlpha(key == capturing ? accent : Glass.TEXT, alpha), false);
				click = (button, mx, my) -> {
					stopEditing();
					capturing = key;
				};
			}
			case StringSetting string -> {
				boolean typing = string == editing;
				String text = typing ? buffer + ((System.currentTimeMillis() / 500) % 2 == 0 ? "|" : " ") : string.get();
				Component value = Text.plain(text.isEmpty() ? "—" : text, Fonts.ui());
				int vw = font.width(value);
				int vx = Math.max(left + font.width(Text.plain(setting.name(), Fonts.ui())) + 6, right - vw);
				g.text(font, value, vx, y + 3, Theme.withAlpha(typing ? accent : Glass.TEXT, alpha), false);
				click = (button, mx, my) -> startEditing(string);
			}
			default -> {
				Component value = Text.plain(setting.display(), Fonts.ui());
				g.text(font, value, right - font.width(value), y + 3, Theme.withAlpha(Glass.TEXT, alpha), false);
			}
		}
		g.pose().popMatrix();
		if (visible) {
			int hy = Math.max(y, clipTop);
			hits.add(new Hit(x + 4, hy, PANEL_W - 8, Math.min(y + h, clipBottom) - hy, click, drag, scroll, setting.description()));
		}
		return y + h;
	}

	private void drawDock(GuiGraphicsExtractor g, int mouseX, int mouseY, float alpha) {
		int right = width - MARGIN;
		right = dockButton(g, "Packets", right, mouseX, mouseY, alpha,
			button -> minecraft.gui.setScreen(new MenuScreen(owner).showPackets()), "Live packet stream and inspector (keyboard)");
		right = dockButton(g, "Ghost config", right - 6, mouseX, mouseY, alpha, button -> {
			BuiltInConfigs.Result result = BuiltInConfigs.applyGhost();
			Notifications.info("Ghost config loaded", result.switchedToGhost() + " to Ghost · " + result.turnedOff() + " blatant off · "
				+ result.settingsChanged() + " settings");
		}, "Everything to Ghost with human-like settings; blatant-only modules off");
		right = dockButton(g, "AC: " + (Redline.antiCheats().activeName().isEmpty() ? "none" : Redline.antiCheats().activeName()), right - 6, mouseX, mouseY, alpha, button -> {
			java.util.List<String> names = new java.util.ArrayList<>(Redline.antiCheats().names());
			if (names.isEmpty()) {
				Notifications.info("No anti-cheat targets", "Make one with .ac new <name>");
				return;
			}
			names.addFirst(""); // none
			int at = Math.max(0, names.indexOf(Redline.antiCheats().activeName()));
			int step = button == InputConstants.MOUSE_BUTTON_RIGHT ? -1 : 1;
			String next = names.get(Math.floorMod(at + step, names.size()));
			Redline.antiCheats().select(next);
			Redline.config().persist();
			Notifications.info("Anti-cheat target", next.isEmpty() ? "none: your own values" : next);
		}, "Which anti-cheat you're testing: its config and limits. Left: next · right: previous · .ac to edit");
		dockButton(g, "Config: " + Redline.config().activeProfile(), right - 6, mouseX, mouseY, alpha, button -> {
			java.util.List<String> names = Redline.config().profiles();
			if (names.size() < 2) {
				Notifications.info("Only one config", "Make more with .config save <name>");
				return;
			}
			int at = Math.max(0, names.indexOf(Redline.config().activeProfile()));
			int step = button == InputConstants.MOUSE_BUTTON_RIGHT ? -1 : 1;
			String next = names.get(Math.floorMod(at + step, names.size()));
			Redline.config().switchProfile(next);
			Notifications.info("Config loaded", next);
		}, "Left-click: next config · right-click: previous · new ones with .config save <name>");
	}

	/** A button in the bottom-right dock ending at {@code right}; returns its left edge. */
	private int dockButton(GuiGraphicsExtractor g, String text, int right, int mouseX, int mouseY, float alpha,
	                       java.util.function.IntConsumer action, String hint) {
		Font font = minecraft.font;
		Component label = Text.plain(text, Fonts.ui());
		int w = font.width(label) + 16;
		int x = right - w;
		int y = height - MARGIN - 16;
		boolean hovered = mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + 16;
		Draw.softShadow(g, x, y, w, 16, RADIUS, alpha);
		Draw.roundRect(g, x, y, w, 16, RADIUS, Theme.withAlpha(Glass.PANEL, alpha));
		if (hovered) {
			Draw.roundRect(g, x, y, w, 16, RADIUS, Theme.withAlpha(Glass.HOVER, alpha));
		}
		g.text(font, label, x + 8, y + 4, Theme.withAlpha(Glass.TEXT, alpha), false);
		hits.add(new Hit(x, y, w, 16, (button, mx, my) -> action.accept(button), null, null, hint));
		return x;
	}

	// ---- state helpers --------------------------------------------------------

	private final Map<Module, Boolean> expandedModules = new IdentityHashMap<>();

	/** Whether a text field or key bind is waiting for keyboard input (movement keys must not walk then). */
	public boolean isTyping() {
		return editing != null || capturing != null;
	}

	/** Opens a module's settings, as a right-click would. */
	public void expand(Module module) {
		setExpanded(module, true);
	}

	private boolean isExpanded(Module module) {
		return expandedModules.getOrDefault(module, false);
	}

	private void setExpanded(Module module, boolean expanded) {
		expandedModules.put(module, expanded);
		anim.putIfAbsent(module.settings(), 0f);
	}

	private float animate(Object key, float target, float speed) {
		float value = Anim.approach(anim.getOrDefault(key, target), target, speed, dt);
		anim.put(key, value);
		return value;
	}

	private static int lerpColor(int from, int to, float t) {
		int a = Math.round(((from >>> 24) & 0xFF) + (((to >>> 24) & 0xFF) - ((from >>> 24) & 0xFF)) * t);
		int r = Math.round(((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * t);
		int gr = Math.round(((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * t);
		int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
		return (a << 24) | (r << 16) | (gr << 8) | b;
	}

	private void startEditing(StringSetting setting) {
		capturing = null;
		editing = setting;
		buffer.setLength(0);
		buffer.append(setting.get());
		minecraft.onTextInputFocusChange(this, true);
	}

	private void stopEditing() {
		if (editing != null) {
			editing.set(buffer.toString());
			editing = null;
			minecraft.onTextInputFocusChange(this, false);
		}
	}

	// ---- input --------------------------------------------------------------

	private Hit hitAt(double mx, double my) {
		for (int i = hits.size() - 1; i >= 0; i--) {
			if (hits.get(i).contains(mx, my)) {
				return hits.get(i);
			}
		}
		return null;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		Hit hit = hitAt(event.x(), event.y());
		if (editing != null && (hit == null || hit.click() == null)) {
			stopEditing();
		}
		if (capturing != null && event.button() != InputConstants.MOUSE_BUTTON_LEFT && event.button() != InputConstants.MOUSE_BUTTON_RIGHT) {
			// Middle and side buttons bind (left and right click cancel, as before).
			capturing.set(InputConstants.Type.MOUSE.getOrCreate(event.button()));
			capturing = null;
			closeKeyArmed = false;
			return true;
		}
		capturing = null;
		if (hit != null && hit.click() != null) {
			hit.click().click(event.button(), event.x(), event.y());
			sliding = hit.drag() != null ? hit : null;
		}
		return true;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (dragging != null) {
			dragging.x = (int) Math.clamp(event.x() - dragDx, -PANEL_W + 20, width - 20);
			dragging.y = (int) Math.clamp(event.y() - HEADER_H / 2.0, 0, height - HEADER_H);
			positions.put(dragging.category, new int[] {dragging.x, dragging.y});
		} else if (sliding != null) {
			sliding.drag().drag(event.x());
		}
		return true;
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		dragging = null;
		sliding = null;
		return true;
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
		for (int i = hits.size() - 1; i >= 0; i--) {
			Hit hit = hits.get(i);
			if (hit.contains(mx, my) && hit.scroll() != null) {
				hit.scroll().scroll(scrollY);
				return true;
			}
		}
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (capturing != null) {
			if (event.isEscape() || event.input() == InputConstants.KEY_BACKSPACE || event.input() == InputConstants.KEY_DELETE) {
				// Esc unbinds, same as Delete — it used to cancel and keep the old key.
				capturing.set(InputConstants.UNKNOWN);
			} else {
				capturing.set(InputConstants.getKey(event));
			}
			capturing = null;
			closeKeyArmed = false; // a freshly bound menu key must be released before it can close
			return true;
		}
		if (editing != null) {
			if (event.isEscape()) {
				editing.set(editing.get()); // discard
				editing = null;
				minecraft.onTextInputFocusChange(this, false);
			} else if (event.input() == InputConstants.KEY_RETURN || event.input() == InputConstants.KEY_NUMPADENTER) {
				stopEditing();
			} else if (event.input() == InputConstants.KEY_BACKSPACE && !buffer.isEmpty()) {
				buffer.deleteCharAt(buffer.length() - 1);
			}
			return true;
		}
		if (event.isEscape() || closeKeyArmed && owner.bind().matches(InputConstants.getKey(event))) {
			onClose();
			return true;
		}
		return true;
	}

	@Override
	public boolean keyReleased(KeyEvent event) {
		// The press that opened the GUI also arrives here; only a fresh press may close it.
		if (owner.bind().matches(InputConstants.getKey(event))) {
			closeKeyArmed = true;
		}
		return true;
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (editing != null && event.isAllowedChatCharacter()) {
			buffer.append(event.codepointAsString());
			return true;
		}
		return false;
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void removed() {
		stopEditing();
		owner.onMenuClosed();
		Redline.config().save();
		super.removed();
	}
}
