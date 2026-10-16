package dev.redline.ui;

import dev.redline.module.Module;
import dev.redline.ui.click.Glass;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Toggle cards that slide in at the bottom right, stack upward and slide out after a moment. */
public final class Notifications {
	private static final float LIFETIME = 2.2f;
	private static final int WIDTH = 120;
	private static final int HEIGHT = 26;
	private static final int GAP = 4;
	private static final int MARGIN = 6;
	private static final int MAX = 5;

	private static final List<Card> cards = new ArrayList<>();

	private Notifications() {
	}

	private static final class Card {
		final Module module;
		final boolean enabled;
		float age;
		float slot; // animated stack position

		Card(Module module, boolean enabled) {
			this.module = module;
			this.enabled = enabled;
		}
	}

	public static void toggled(Module module) {
		cards.removeIf(card -> card.module == module); // newest state replaces the old card
		cards.add(new Card(module, module.isEnabled()));
		while (cards.size() > MAX) {
			cards.removeFirst();
		}
	}

	public static void render(GuiGraphicsExtractor g, Font font, float dt) {
		int index = 0;
		for (Iterator<Card> it = cards.iterator(); it.hasNext(); ) {
			if ((it.next().age += dt) > LIFETIME + 0.4f) {
				it.remove();
			}
		}
		for (int i = cards.size() - 1; i >= 0; i--, index++) {
			Card card = cards.get(i);
			card.slot = Anim.approach(card.slot, index, 12f, dt);
			// In for 0.25 s, out over the last 0.4 s.
			float in = Anim.easeOutCubic(Math.min(1f, card.age / 0.25f));
			float out = card.age > LIFETIME ? Anim.easeOutCubic(Math.min(1f, (card.age - LIFETIME) / 0.4f)) : 0f;
			float shown = in * (1f - out);
			int x = g.guiWidth() - MARGIN - WIDTH + Math.round((1f - shown) * (WIDTH + MARGIN));
			int y = g.guiHeight() - MARGIN - HEIGHT - Math.round(card.slot * (HEIGHT + GAP));
			draw(g, font, card, x, y, shown);
		}
	}

	private static void draw(GuiGraphicsExtractor g, Font font, Card card, int x, int y, float alpha) {
		int accent = card.enabled ? Glass.style(card.module.style()) : Glass.TEXT_FAINT;
		Draw.softShadow(g, x, y, WIDTH, HEIGHT, 2, alpha);
		Draw.roundRect(g, x, y, WIDTH, HEIGHT, 2, Theme.withAlpha(Glass.PANEL, alpha));
		Draw.roundRect(g, x + 6, y + 7, 3, HEIGHT - 14, 1, Theme.withAlpha(accent, alpha));
		Component title = Text.plain(card.module.name(), Fonts.uiBold());
		Component state = Text.plain(card.enabled ? "Enabled" : "Disabled", Fonts.ui());
		g.text(font, title, x + 14, y + 4, Theme.withAlpha(Glass.CARD_TITLE, alpha), false);
		g.text(font, state, x + 14, y + 14, Theme.withAlpha(card.enabled ? accent : Glass.TEXT_OFF, alpha), false);
		// Time left.
		float left = Math.max(0f, 1f - card.age / LIFETIME);
		g.fill(x + 4, y + HEIGHT - 2, x + 4 + Math.round((WIDTH - 8) * left), y + HEIGHT - 1, Theme.withAlpha(accent, 0.5f * alpha));
	}
}
