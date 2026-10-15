package dev.redline.module.packet;

import dev.redline.Redline;
import dev.redline.event.Priority;
import dev.redline.event.events.PacketEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.setting.StringSetting;
import dev.redline.ui.Text;
import dev.redline.ui.Theme;
import dev.redline.util.ChatUtil;
import dev.redline.util.PacketUtil;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Logs packets to chat and/or a file, to study exactly what an anti-cheat receives.
 * <ul>
 *   <li>Outgoing packets are logged as they hit the wire ({@link PacketEvent.Sent}) — after every
 *   module changed them, including Blink/PingSpoof releases.</li>
 *   <li>Incoming packets are logged on arrival, before vanilla (or Velocity etc.) handles them.</li>
 *   <li>Packets held or dropped by other modules are marked {@code held}/{@code dropped}.</li>
 * </ul>
 * Filters match substrings of the protocol id ({@code move_player_pos}, {@code attack}, ...).
 * Files go to {@code config/redline/logs/}.
 */
public final class PacketLogger extends Module {
	public enum Direction { Both, Sent, Received }

	private static final String NOISY = "keep_alive,ping,pong,bundle,chunk,light,move_entity,entity_position_sync,rotate_head,"
		+ "set_entity_data,set_entity_motion,set_time,teleport_entity,update_attributes,set_equipment,sound,particles,"
		+ "block_update,section_blocks_update,client_tick_end,set_ticking_state,tick_end";
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
	private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

	private final EnumSetting<Direction> direction = choice("Direction", "Which packets to log", Direction.Both);
	private final StringSetting include = text("Include", "Only ids containing one of these (comma-separated; empty = all)", "");
	private final StringSetting exclude = text("Exclude", "Skip ids containing one of these (comma-separated)", NOISY);
	private final BoolSetting details = bool("Details", "Show packet contents (positions, rotations, ids, ...)", true);
	private final BoolSetting showDropped = bool("ShowDropped", "Also log packets other modules held or cancelled", true);
	private final BoolSetting chat = bool("Chat", "Print to chat", true);
	private final NumberSetting chatLimit = when(chat::isOn, number("ChatLimit", "Max chat lines per second (the file is never limited)", 20, 1, 200, 1));
	private final BoolSetting file = bool("File", "Write to config/redline/logs/packets-<time>.log", false);

	private List<String> includes = List.of();
	private List<String> excludes = List.of();
	private volatile int tick;

	// Chat rate limit (per second) and HUD counters.
	private long windowStart;
	private final AtomicInteger chatLines = new AtomicInteger();
	private final AtomicInteger suppressed = new AtomicInteger();
	private final AtomicInteger sentThisSecond = new AtomicInteger();
	private final AtomicInteger receivedThisSecond = new AtomicInteger();
	private volatile int sentPerSecond;
	private volatile int receivedPerSecond;

	private final BlockingQueue<String> fileQueue = new LinkedBlockingQueue<>();
	private Thread fileThread;

	public PacketLogger() {
		super("PacketLogger", "Logs sent/received packets to chat or a file", Category.Packet, Style.Ghost);
		include.onChange(v -> includes = split(v));
		exclude.onChange(v -> excludes = split(v));
		excludes = split(exclude.get());

		on(TickEvent.Pre.class, e -> tick++);
		// Lowest of all: observe the final outcome after every other listener.
		on(PacketEvent.Sent.class, e -> log(true, e.packet(), null), Priority.LOWEST - 10);
		on(PacketEvent.Send.class, e -> {
			if (e.isCancelled() && showDropped.isOn()) {
				log(true, e.packet(), "held");
			}
		}, Priority.LOWEST - 10);
		on(PacketEvent.Receive.class, e -> log(false, e.packet(), e.isCancelled() ? "dropped" : null), Priority.LOWEST - 10);
	}

	@Override
	protected void onEnable() {
		tick = 0;
		windowStart = System.currentTimeMillis();
		includes = split(include.get());
		excludes = split(exclude.get());
		startFileWriter();
	}

	@Override
	protected void onDisable() {
		if (fileThread != null) {
			fileThread.interrupt();
			fileThread = null;
		}
	}

	private static List<String> split(String value) {
		return Arrays.stream(value.toLowerCase(Locale.ROOT).split(","))
			.map(String::trim).filter(s -> !s.isEmpty()).toList();
	}

	private boolean matches(String id) {
		if (!includes.isEmpty() && includes.stream().noneMatch(id::contains)) {
			return false;
		}
		return excludes.stream().noneMatch(id::contains);
	}

	private void log(boolean outgoing, Packet<?> packet, String note) {
		if (note != null && !showDropped.isOn()) {
			return;
		}
		if (note == null) {
			(outgoing ? sentThisSecond : receivedThisSecond).incrementAndGet();
		}
		rollWindow();
		if (outgoing ? direction.is(Direction.Received) : direction.is(Direction.Sent)) {
			return;
		}
		String id = PacketUtil.id(packet);
		if (!matches(id)) {
			return;
		}

		String body = details.isOn() ? describe(packet) : "";
		if (file.isOn()) {
			fileQueue.offer(LocalTime.now().format(TIME) + " t=" + tick + (outgoing ? " -> " : " <- ") + id
				+ (note != null ? " [" + note + "]" : "") + (body.isEmpty() ? "" : "  " + body));
		}
		if (chat.isOn()) {
			if (chatLines.incrementAndGet() > chatLimit.getInt()) {
				suppressed.incrementAndGet();
				return;
			}
			var line = Text.line()
				.append(Text.mono(String.format(Locale.ROOT, "%5d ", tick), Theme.TEXT_FAINT))
				.append(Text.mono(outgoing ? "→ " : "← ", outgoing ? Theme.ACCENT : Theme.CLIENT))
				.append(Text.mono(id, Theme.TEXT));
			if (note != null) {
				line.append(Text.mono(" " + note, Theme.OFF));
			}
			if (!body.isEmpty()) {
				line.append(Text.mono("  " + body, Theme.TEXT_DIM));
			}
			ChatUtil.raw(line);
		}
	}

	/** Once per second: publish rates, reset the chat budget, report what the limit swallowed. */
	private synchronized void rollWindow() {
		long now = System.currentTimeMillis();
		if (now - windowStart < 1000) {
			return;
		}
		windowStart = now;
		sentPerSecond = sentThisSecond.getAndSet(0);
		receivedPerSecond = receivedThisSecond.getAndSet(0);
		chatLines.set(0);
		int skipped = suppressed.getAndSet(0);
		if (skipped > 0 && chat.isOn()) {
			ChatUtil.raw(Text.mono("      … " + skipped + " more (ChatLimit)", Theme.TEXT_FAINT));
		}
	}

	/** Human-readable contents. Movement packets get exact fields; records print their own components. */
	private static String describe(Packet<?> packet) {
		if (packet instanceof ServerboundMovePlayerPacket move) {
			StringBuilder out = new StringBuilder();
			if (move.hasPosition()) {
				out.append(String.format(Locale.ROOT, "x=%.5f y=%.5f z=%.5f ", move.getX(0), move.getY(0), move.getZ(0)));
			}
			if (move.hasRotation()) {
				out.append(String.format(Locale.ROOT, "yaw=%.4f pitch=%.4f ", move.getYRot(0), move.getXRot(0)));
			}
			out.append(move.isOnGround() ? "ground" : "air");
			if (move.horizontalCollision()) {
				out.append(" hcoll");
			}
			return out.toString();
		}
		if (packet.getClass().isRecord()) {
			String text = packet.toString();
			int open = text.indexOf('[');
			return open >= 0 && text.endsWith("]") ? text.substring(open + 1, text.length() - 1) : text;
		}
		return "";
	}

	private void startFileWriter() {
		fileQueue.clear();
		fileThread = new Thread(() -> {
			BufferedWriter writer = null;
			try {
				while (!Thread.currentThread().isInterrupted()) {
					String line = fileQueue.take();
					if (writer == null) {
						Path dir = FabricLoader.getInstance().getConfigDir().resolve("redline").resolve("logs");
						Files.createDirectories(dir);
						Path path = dir.resolve("packets-" + LocalDateTime.now().format(FILE_TIME) + ".log");
						writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8);
						ChatUtil.info("Logging packets to " + path.getFileName());
					}
					writer.write(line);
					writer.newLine();
					if (fileQueue.isEmpty()) {
						writer.flush();
					}
				}
			} catch (InterruptedException ignored) {
				// disabled
			} catch (IOException e) {
				Redline.LOGGER.error("PacketLogger file write failed", e);
			} finally {
				if (writer != null) {
					try {
						String rest;
						while ((rest = fileQueue.poll()) != null) {
							writer.write(rest);
							writer.newLine();
						}
						writer.close();
					} catch (IOException ignored) {
					}
				}
			}
		}, "Redline PacketLogger");
		fileThread.setDaemon(true);
		fileThread.start();
	}

	@Override
	public String hudInfo() {
		return "↑" + sentPerSecond + " ↓" + receivedPerSecond + "/s";
	}
}
