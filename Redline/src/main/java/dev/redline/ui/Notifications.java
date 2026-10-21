package dev.redline.ui;

import dev.redline.module.Module;
import dev.redline.ui.click.Glass;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Toggle cards that slide in at the bottom right, stack upward and slide out after a moment. Every
 * notification is its own card with its own timer: switching a module on and off quickly shows both
 * "Enabled" and "Disabled", each leaving when its own time is up (at most {@link #MAX} at once; the oldest
 * goes first).
 */
public final class Notifications {
	private static final float LIFETIME = 2.2f;
	private static final int MIN_WIDTH = 120;
	private static final int HEIGHT = 26;
	private static final int GAP = 4;
	private static final int MARGIN = 6;
	private static final int MAX = 5;

	private static final List<Card> cards = new ArrayList<>();

	private Notifications() {
	}

	private static final class Card {
		/** Who it's about (a module, an alert's title). */
		final Object key;
		final String title;
		final String text;
		/** Accent bar and text color; 0 = faint gray. */
		final int accent;
		float age;
		float slot; // animated stack position

		Card(Object key, String title, String text, int accent) {
			this.key = key;
			this.title = title;
			this.text = text;
			this.accent = accent;
		}
	}

	public static void toggled(Module module) {
		push(new Card(module, module.name(), module.isEnabled() ? "Enabled" : "Disabled", module.isEnabled() ? Glass.style(module.style()) : 0));
	}

	/** A general alert card, e.g. "Armor at 34% — hold V to mend". */
	public static void info(String title, String text) {
		push(new Card(title, title, text, Glass.ACCENT));
	}

	/** How many cards with this title are showing (tests). */
	public static int toastCount(String title) {
		return (int) cards.stream().filter(c -> c.title.equals(title)).count();
	}

	private static void push(Card card) {
		cards.add(card);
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
			int width = width(font, card);
			int x = g.guiWidth() - MARGIN - width + Math.round((1f - shown) * (width + MARGIN));
			int y = g.guiHeight() - MARGIN - HEIGHT - Math.round(card.slot * (HEIGHT + GAP));
			draw(g, font, card, x, y, width, shown);
		}
	}

	/** Wide enough for the longer of the two lines. */
	private static int width(Font font, Card card) {
		int text = Math.max(font.width(Text.plain(card.title, Fonts.uiBold())), font.width(Text.plain(card.text, Fonts.ui())));
		return Math.max(MIN_WIDTH, text + 24);
	}

	private static void draw(GuiGraphicsExtractor g, Font font, Card card, int x, int y, int width, float alpha) {
		int accent = card.accent != 0 ? card.accent : Glass.TEXT_FAINT;
		Draw.softShadow(g, x, y, width, HEIGHT, 2, alpha);
		Draw.roundRect(g, x, y, width, HEIGHT, 2, Theme.withAlpha(Glass.PANEL, alpha));
		Draw.roundRect(g, x + 6, y + 7, 3, HEIGHT - 14, 1, Theme.withAlpha(accent, alpha));
		Component title = Text.plain(card.title, Fonts.uiBold());
		Component state = Text.plain(card.text, Fonts.ui());
		g.text(font, title, x + 14, y + 4, Theme.withAlpha(Glass.CARD_TITLE, alpha), false);
		g.text(font, state, x + 14, y + 14, Theme.withAlpha(card.accent != 0 ? accent : Glass.TEXT_OFF, alpha), false);
		// Time left.
		float left = Math.max(0f, 1f - card.age / LIFETIME);
		g.fill(x + 4, y + HEIGHT - 2, x + 4 + Math.round((width - 8) * left), y + HEIGHT - 1, Theme.withAlpha(accent, 0.5f * alpha));
	}
}
