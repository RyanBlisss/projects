package dev.redline.ui.menu;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.Redline;
import dev.redline.packet.PacketCapture;
import dev.redline.ui.Fonts;
import dev.redline.ui.Icons;
import dev.redline.ui.Text;
import dev.redline.ui.Theme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

/**
 * Live packet list. Follows the newest packet until you move up; Space pauses capture,
 * {@code /} filters by id, D cycles direction, C clears, Enter inspects.
 */
final class PacketStreamWindow extends MenuWindow {
	private enum Direction { Both, Sent, Received }

	private final MenuScreen screen;
	private final PacketCapture capture;

	private Direction direction = Direction.Both;
	private final StringBuilder filter = new StringBuilder();
	private boolean typing;
	private boolean follow = true;

	private List<PacketCapture.Entry> rows = List.of();
	/** Rows as of the start of this frame (packets keep arriving on the network thread). */
	private List<PacketCapture.Entry> frameRows = List.of();
	private long rowsVersion = -1;
	private String rowsKey = "";

	PacketStreamWindow(MenuScreen screen) {
		this.screen = screen;
		this.capture = Redline.packets();
	}

	@Override
	protected void beginFrame() {
		frameRows = rows();
	}

	/** The entry under the selection, for the inspect window. */
	PacketCapture.Entry selectedEntry() {
		List<PacketCapture.Entry> list = frameRows;
		return list.isEmpty() ? null : list.get(Math.clamp(selected, 0, list.size() - 1));
	}

	private List<PacketCapture.Entry> rows() {
		String key = direction + "|" + filter;
		if (capture.version() != rowsVersion || !key.equals(rowsKey)) {
			String needle = filter.toString().toLowerCase(Locale.ROOT);
			rows = capture.snapshot().stream()
				.filter(e -> direction == Direction.Both || e.outgoing() == (direction == Direction.Sent))
				.filter(e -> needle.isEmpty() || e.id().contains(needle))
				.toList();
			rowsVersion = capture.version();
			rowsKey = key;
			if (follow) {
				selected = Math.max(0, rows.size() - 1);
			}
		}
		return rows;
	}

	@Override
	public String icon() {
		return Icons.SWAP;
	}

	@Override
	public String title() {
		return "packets";
	}

	@Override
	public int color() {
		return Theme.PACKET;
	}

	@Override
	public String badge() {
		String rate = "↑" + capture.sentPerSecond() + " ↓" + capture.receivedPerSecond() + "/s";
		return capture.isPaused() ? "paused · " + rate : rate;
	}

	@Override
	public int rowCount() {
		return frameRows.size();
	}

	@Override
	protected void renderRow(GuiGraphicsExtractor g, Font font, int index, int x, int y, int width, boolean selected, boolean focused) {
		PacketCapture.Entry entry = frameRows.get(index);
		Component tick = Text.plain(String.format(Locale.ROOT, "%6d ", entry.tick()), Fonts.mono());
		Component arrow = Text.plain(entry.outgoing() ? "→ " : "← ", Fonts.mono());
		Component id = Text.plain(entry.id(), Fonts.mono());
		int cx = x;
		g.text(font, tick, cx, y + 1, Theme.TEXT_FAINT, false);
		cx += font.width(tick);
		g.text(font, arrow, cx, y + 1, entry.outgoing() ? Theme.ACCENT : Theme.CLIENT, false);
		cx += font.width(arrow);
		g.text(font, id, cx, y + 1, selected ? Theme.TEXT : Theme.TEXT_DIM, false);
		if (entry.note() != null) {
			textRight(g, font, Text.plain(entry.note(), Fonts.mono()), x + width, y + 1, Theme.OFF);
		}
	}

	@Override
	protected Component footer() {
		if (typing) {
			boolean caret = (System.currentTimeMillis() / 500) % 2 == 0;
			return Text.mono("/" + filter + (caret ? "▏" : ""), Theme.ACCENT);
		}
		String dir = direction == Direction.Both ? "both ways" : direction.name().toLowerCase(Locale.ROOT);
		String text = (filter.isEmpty() ? "no filter" : "/" + filter) + " · " + dir + " · " + rows().size() + "/" + PacketCapture.CAPACITY
			+ (follow ? " · following" : "");
		return Text.of(text, Theme.TEXT_FAINT);
	}

	@Override
	public boolean isTyping() {
		return typing;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		int key = event.input();
		if (typing) {
			if (event.isEscape() || event.isConfirmation()) {
				typing = false;
				screen.setTextInput(false);
			} else if (key == InputConstants.KEY_BACKSPACE && !filter.isEmpty()) {
				filter.deleteCharAt(filter.length() - 1);
			}
			return true;
		}

		if (key == InputConstants.KEY_SPACE) {
			capture.setPaused(!capture.isPaused());
		} else if (key == InputConstants.KEY_SLASH) {
			typing = true;
			screen.setTextInput(true);
		} else if (key == InputConstants.KEY_D) {
			direction = Direction.values()[(direction.ordinal() + 1) % Direction.values().length];
		} else if (key == InputConstants.KEY_C) {
			capture.clear();
			follow = true;
		} else if (key == InputConstants.KEY_F || key == InputConstants.KEY_END) {
			follow = true;
			selected = Math.max(0, rows().size() - 1);
		} else if (event.isConfirmation()) {
			follow = false; // hold this packet still while you read it
			screen.focusInspector();
		} else if (super.keyPressed(event)) {
			// Moving up stops following; reaching the bottom resumes it.
			follow = selected >= rows().size() - 1;
		} else {
			return false;
		}
		return true;
	}

	@Override
	public boolean charTyped(int codepoint) {
		if (!typing) {
			return false;
		}
		if (codepoint == '/' && filter.isEmpty()) {
			return true; // the keystroke that opened the filter
		}
		filter.appendCodePoint(Character.toLowerCase(codepoint));
		return true;
	}

	@Override
	public List<Hint> hints() {
		if (typing) {
			return List.of(new Hint("type", "filter by id"), new Hint("enter", "done"), new Hint("esc", "done"));
		}
		return List.of(new Hint("↑↓", "select"), new Hint("enter", "inspect"), new Hint("space", capture.isPaused() ? "resume" : "pause"),
			new Hint("/", "filter"), new Hint("d", "direction"), new Hint("c", "clear"), new Hint("f", "follow"), new Hint("←→", "workspace"));
	}
}
