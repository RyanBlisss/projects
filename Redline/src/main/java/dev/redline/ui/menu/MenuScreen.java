package dev.redline.ui.menu;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.Redline;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.client.MenuModule;
import dev.redline.ui.Anim;
import dev.redline.ui.Draw;
import dev.redline.ui.Fonts;
import dev.redline.ui.Text;
import dev.redline.ui.Theme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Keyboard-driven menu laid out like a tiling window manager: numbered workspaces, each tiling a
 * couple of category windows; Enter on a module splits a settings window out of its category window.
 * <pre>
 *  ┌ 1 2 3  movement · combat ─────────────────────── 14:32 ┐   top bar
 *  │┌ movement ───────┐ ┌ combat ────────┐                    │
 *  ││ ● Fly    Motion │ │ ● KillAura 3.0 │                    │   tiled windows
 *  │└─────────────────┘ └────────────────┘                    │
 *  └ ↑↓ select  space toggle  enter settings  ←→ workspace ───┘   hint bar
 * </pre>
 */
public final class MenuScreen extends Screen {
	// Layout, GUI pixels.
	private static final int GAP_OUT = 8;
	private static final int GAP_IN = 5;
	private static final int BAR_H = 14;
	private static final int HINT_H = 13;
	private static final float SETTINGS_SHARE = 0.42f;

	private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");

	private final MenuModule owner;
	private final List<Workspace> workspaces = new ArrayList<>();
	private final Anim.Clock clock = new Anim.Clock();

	private int current;
	private int previous = -1;
	private int slideDirection;
	private float slide = 1f;
	private float fade;
	private boolean closeKeyArmed;
	private boolean loggedFailure;

	public MenuScreen(MenuModule owner) {
		super(Component.literal("Redline"));
		this.owner = owner;
		workspaces.add(new Workspace("movement · combat", new ModuleWindow(this, Category.Movement), new ModuleWindow(this, Category.Combat)));
		workspaces.add(new Workspace("packet · world", new ModuleWindow(this, Category.Packet), new ModuleWindow(this, Category.World)));
		workspaces.add(new Workspace("client · keys", new ModuleWindow(this, Category.Client), new HelpWindow()));
		PacketStreamWindow stream = new PacketStreamWindow(this);
		workspaces.add(new Workspace("packets · inspect", stream, new PacketInspectWindow(stream)));
	}

	/** Opens on the packet stream / inspector workspace (from the click GUI's dock). */
	public MenuScreen showPackets() {
		current = workspaces.size() - 1;
		return this;
	}

	// ---- workspace model ----------------------------------------------------

	private static final class Workspace {
		final String name;
		final List<MenuWindow> base;
		SettingsWindow settings;
		int focus;

		Workspace(String name, MenuWindow... windows) {
			this.name = name;
			this.base = List.of(windows);
		}

		/** Tiling order: settings window sits right after the window it split from. */
		List<MenuWindow> tiles() {
			if (settings == null) {
				return base;
			}
			List<MenuWindow> tiles = new ArrayList<>(base);
			tiles.add(tiles.indexOf(settings.parent) + 1, settings);
			return tiles;
		}

		MenuWindow focused() {
			List<MenuWindow> tiles = tiles();
			focus = Math.clamp(focus, 0, tiles.size() - 1);
			return tiles.get(focus);
		}
	}

	private Workspace workspace() {
		return workspaces.get(current);
	}

	void openSettings(MenuWindow parent, Module module) {
		Workspace ws = workspace();
		if (ws.settings == null || ws.settings.module != module) {
			if (ws.settings != null) {
				ws.settings.cancelTyping();
			}
			ws.settings = new SettingsWindow(this, parent, module);
			ws.settings.spawnFrom(parent);
		}
		ws.focus = ws.tiles().indexOf(ws.settings);
	}

	void closeSettings() {
		Workspace ws = workspace();
		if (ws.settings != null) {
			ws.settings.cancelTyping();
			MenuWindow parent = ws.settings.parent;
			ws.settings = null;
			ws.focus = ws.tiles().indexOf(parent);
		}
	}

	private void switchWorkspace(int index) {
		if (index < 0 || index >= workspaces.size() || index == current) {
			return;
		}
		slideDirection = index > current ? 1 : -1;
		previous = current;
		current = index;
		slide = 0f;
	}

	/** Moves focus to the inspect window next to the packet stream. */
	void focusInspector() {
		Workspace ws = workspace();
		for (int i = 0; i < ws.tiles().size(); i++) {
			if (ws.tiles().get(i) instanceof PacketInspectWindow) {
				ws.focus = i;
			}
		}
	}

	void setTextInput(boolean active) {
		minecraft.onTextInputFocusChange(this, active);
	}

	void armCloseKey(boolean armed) {
		closeKeyArmed = armed;
	}

	// ---- input --------------------------------------------------------------

	@Override
	public boolean keyPressed(KeyEvent event) {
		Workspace ws = workspace();
		MenuWindow focused = ws.focused();
		int key = event.input();

		// While a window is typing (value, bind capture, filter), it gets everything.
		if (focused.isTyping()) {
			return focused.keyPressed(event);
		}

		if (closeKeyArmed && owner.bind().matches(InputConstants.getKey(event))) {
			onClose();
			return true;
		}
		if (event.isEscape()) {
			if (focused instanceof SettingsWindow) {
				closeSettings();
			} else {
				onClose();
			}
			return true;
		}
		if (key >= InputConstants.KEY_1 && key <= InputConstants.KEY_9) {
			switchWorkspace(key - InputConstants.KEY_1);
			return true;
		}
		if ((event.isLeft() || event.isRight()) && (event.hasControlDown() || !focused.wantsHorizontalKeys())) {
			switchWorkspace(current + (event.isRight() ? 1 : -1));
			return true;
		}
		if (event.isCycleFocus() || key == InputConstants.KEY_H || key == InputConstants.KEY_L) {
			boolean back = event.isCycleFocus() ? event.hasShiftDown() : key == InputConstants.KEY_H;
			ws.focus = Math.floorMod(ws.focus + (back ? -1 : 1), ws.tiles().size());
			return true;
		}
		focused.keyPressed(event);
		return true;
	}

	@Override
	public boolean keyReleased(KeyEvent event) {
		// The press that opened the menu also arrives here; only a fresh press may close it.
		if (owner.bind().matches(InputConstants.getKey(event))) {
			closeKeyArmed = true;
		}
		return true;
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		return workspace().focused().charTyped(event.codepoint());
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void removed() {
		for (Workspace ws : workspaces) {
			if (ws.settings != null) {
				ws.settings.cancelTyping();
			}
		}
		owner.onMenuClosed();
		Redline.config().save();
		super.removed();
	}

	// ---- rendering ----------------------------------------------------------

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		extractBlurredBackground(g);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float a) {
		float dt = clock.tick();
		fade = Anim.approach(fade, 1f, 14f, dt);
		slide = Anim.approach(slide, 1f, 9f, dt);
		float alpha = Anim.easeOutCubic(fade);
		Font font = minecraft.font;

		g.fill(0, 0, width, height, Theme.withAlpha(Theme.SCRIM, alpha));

		int areaX = GAP_OUT;
		int areaY = GAP_OUT + BAR_H + GAP_IN;
		int areaW = width - GAP_OUT * 2;
		int areaH = height - areaY - GAP_IN - HINT_H - GAP_OUT;
		// Windows rise slightly as the menu opens.
		int rise = Math.round((1f - alpha) * 6);

		// Workspaces slide horizontally, like Hyprland's default workspace animation.
		float eased = Anim.easeOutCubic(slide);
		g.enableScissor(0, areaY - 4, width, areaY + areaH + 4);
		if (previous >= 0 && slide < 1f) {
			int out = Math.round(-slideDirection * eased * (areaW + GAP_OUT));
			renderWorkspace(g, workspaces.get(previous), areaX, areaY + rise, areaW, areaH, out, false, dt, alpha);
		}
		int in = slide < 1f ? Math.round(slideDirection * (1f - eased) * (areaW + GAP_OUT)) : 0;
		renderWorkspace(g, workspace(), areaX, areaY + rise, areaW, areaH, in, true, dt, alpha);
		g.disableScissor();

		renderTopBar(g, font, alpha);
		renderHintBar(g, font, alpha);
	}

	private void renderWorkspace(GuiGraphicsExtractor g, Workspace ws, int x, int y, int w, int h, int offsetX, boolean active, float dt, float alpha) {
		List<MenuWindow> tiles = ws.tiles();
		int count = tiles.size();
		float otherShare = ws.settings == null ? 1f / count : (1f - SETTINGS_SHARE) / (count - 1);
		float usable = w - GAP_IN * (count - 1);

		float cx = x;
		MenuWindow focused = ws.focused();
		for (MenuWindow window : tiles) {
			float share = window == ws.settings ? SETTINGS_SHARE : otherShare;
			float tw = usable * share;
			window.setTarget(cx, y, tw, h, dt);
			try {
				window.render(g, offsetX, active && window == focused, dt, alpha);
			} catch (RuntimeException e) {
				// A broken window must never take the game down; show it and keep going.
				g.disableScissor();
				if (!loggedFailure) {
					Redline.LOGGER.error("Menu window '{}' failed to render", window.title(), e);
					loggedFailure = true;
				}
			}
			cx += tw + GAP_IN;
		}
	}

	private void renderTopBar(GuiGraphicsExtractor g, Font font, float alpha) {
		int x = GAP_OUT;
		int y = GAP_OUT;
		int w = width - GAP_OUT * 2;
		Draw.shadow(g, x, y, w, BAR_H, alpha);
		Draw.roundedPanel(g, x, y, w, BAR_H, Theme.withAlpha(Theme.WINDOW, alpha), Theme.withAlpha(Theme.BORDER, alpha));

		// Workspace pills.
		int px = x + 4;
		for (int i = 0; i < workspaces.size(); i++) {
			Component label = Text.plain(String.valueOf(i + 1), Fonts.mono());
			int pillW = font.width(label) + 8;
			boolean active = i == current;
			if (active) {
				g.fill(px, y + 3, px + pillW, y + BAR_H - 3, Theme.withAlpha(Theme.ACCENT, alpha));
			}
			g.text(font, label, px + 4, y + 3, Theme.withAlpha(active ? Theme.PANEL : Theme.TEXT_DIM, alpha), false);
			px += pillW + 2;
		}
		g.text(font, Text.plain(workspace().name, Fonts.ui()), px + 6, y + 3, Theme.withAlpha(Theme.TEXT_DIM, alpha), false);

		// Right side: active count, clock.
		long active = Redline.modules().all().stream().filter(m -> m.isEnabled() && m.category() != Category.Client).count();
		Component clock = Text.plain(LocalTime.now().format(CLOCK), Fonts.mono());
		Component count = Text.plain(active + " active", Fonts.ui());
		Component brand = Text.plain("redline", Fonts.uiBold());
		int rx = x + w - 6 - font.width(clock);
		g.text(font, clock, rx, y + 3, Theme.withAlpha(Theme.TEXT, alpha), false);
		rx -= font.width(count) + 10;
		g.text(font, count, rx, y + 3, Theme.withAlpha(Theme.TEXT_DIM, alpha), false);
		rx -= font.width(brand) + 10;
		g.text(font, brand, rx, y + 3, Theme.withAlpha(Theme.ACCENT, alpha), false);
	}

	private void renderHintBar(GuiGraphicsExtractor g, Font font, float alpha) {
		int y = height - GAP_OUT - HINT_H;
		List<MenuWindow.Hint> hints = workspace().focused().hints();

		// Panel sized to its content, like a status bar module.
		int contentW = 0;
		for (MenuWindow.Hint hint : hints) {
			contentW += font.width(Text.plain(hint.key(), Fonts.mono())) + 9 + font.width(Text.plain(hint.action(), Fonts.ui())) + 12;
		}
		int panelW = Math.min(width - GAP_OUT * 2, contentW + 6);
		Draw.shadow(g, GAP_OUT, y, panelW, HINT_H, alpha);
		Draw.roundedPanel(g, GAP_OUT, y, panelW, HINT_H, Theme.withAlpha(Theme.WINDOW, alpha), Theme.withAlpha(Theme.BORDER, alpha));

		int x = GAP_OUT + 3;
		for (MenuWindow.Hint hint : hints) {
			Component key = Text.plain(hint.key(), Fonts.mono());
			Component action = Text.plain(hint.action(), Fonts.ui());
			int keyW = font.width(key);
			g.fill(x, y + 2, x + keyW + 6, y + HINT_H - 2, Theme.withAlpha(Theme.KEYCAP, alpha));
			g.text(font, key, x + 3, y + 2, Theme.withAlpha(Theme.TEXT, alpha), false);
			x += keyW + 9;
			g.text(font, action, x, y + 2, Theme.withAlpha(Theme.TEXT_DIM, alpha), false);
			x += font.width(action) + 12;
		}
	}
}
