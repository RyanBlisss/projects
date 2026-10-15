package dev.redline.ui.menu;

import dev.redline.packet.PacketCapture;
import dev.redline.packet.PacketInspector;
import dev.redline.ui.Fonts;
import dev.redline.ui.Icons;
import dev.redline.ui.Text;
import dev.redline.ui.Theme;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** Every field of the packet selected in the stream window. */
final class PacketInspectWindow extends MenuWindow {
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault());

	private final PacketStreamWindow stream;
	private PacketCapture.Entry shown;
	private List<PacketInspector.Line> lines = List.of();
	private List<PacketInspector.Line> frameLines = List.of();

	@Override
	protected void beginFrame() {
		frameLines = lines();
	}

	PacketInspectWindow(PacketStreamWindow stream) {
		this.stream = stream;
	}

	private List<PacketInspector.Line> lines() {
		PacketCapture.Entry entry = stream.selectedEntry();
		if (entry != shown) {
			shown = entry;
			selected = 0;
			if (entry == null) {
				lines = List.of();
			} else {
				List<PacketInspector.Line> all = new ArrayList<>();
				all.add(new PacketInspector.Line("direction", entry.outgoing() ? "→ sent" : "← received"));
				all.add(new PacketInspector.Line("tick", String.valueOf(entry.tick())));
				all.add(new PacketInspector.Line("time", TIME.format(Instant.ofEpochMilli(entry.time()))));
				if (entry.note() != null) {
					all.add(new PacketInspector.Line("note", entry.note()));
				}
				all.addAll(PacketInspector.fields(entry.packet()));
				lines = all;
			}
		}
		return lines;
	}

	@Override
	public String icon() {
		return Icons.CHEVRON;
	}

	@Override
	public String title() {
		PacketCapture.Entry entry = stream.selectedEntry();
		return entry == null ? "inspect" : entry.id();
	}

	@Override
	public int color() {
		return Theme.PACKET;
	}

	@Override
	public int rowCount() {
		return frameLines.size();
	}

	@Override
	protected void renderRow(GuiGraphicsExtractor g, Font font, int index, int x, int y, int width, boolean selected, boolean focused) {
		PacketInspector.Line line = frameLines.get(index);
		Component name = Text.plain(line.name(), Fonts.ui());
		g.text(font, name, x, y + 1, Theme.TEXT_DIM, false);
		int valueX = x + Math.max(font.width(name) + 10, width / 3);
		int room = x + width - valueX;
		String value = line.value();
		if (font.width(Text.plain(value, Fonts.mono())) > room) {
			while (value.length() > 1 && font.width(Text.plain(value + "…", Fonts.mono())) > room) {
				value = value.substring(0, value.length() - 1);
			}
			value += "…";
		}
		g.text(font, Text.plain(value, Fonts.mono()), valueX, y + 1, Theme.TEXT, false);
	}

	@Override
	protected Component footer() {
		PacketCapture.Entry entry = stream.selectedEntry();
		if (entry == null) {
			return Text.of("select a packet in the stream", Theme.TEXT_FAINT);
		}
		return Text.of(entry.packet() == null ? entry.id() : entry.packet().getClass().getSimpleName(), Theme.TEXT_FAINT);
	}

	@Override
	public List<Hint> hints() {
		return List.of(new Hint("↑↓", "scroll"), new Hint("tab", "back to stream"), new Hint("←→", "workspace"), new Hint("esc", "close"));
	}
}
