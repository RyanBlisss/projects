package dev.redline.packet;

import dev.redline.Redline;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Last check before a packet hits the wire, enforcing two 26.3 server rules that otherwise kick you
 * with "invalid player movement":
 * <ol>
 *   <li><b>One position per client tick.</b> The server allows a single position-carrying move packet
 *   between two {@code client_tick_end} packets. When a module sends more (crit hops, mace smash, TP
 *   aura, Blink bursts), a {@code client_tick_end} is inserted first, so each extra position counts as an
 *   extra client tick — exactly what a timer/balance check sees. It shows up in PacketLogger.</li>
 *   <li><b>No NaN/infinite values.</b> Such move packets are dropped and the culprit is logged once.</li>
 * </ol>
 */
public final class PacketSafety {
	public enum Verdict { Send, SplitThenSend, Drop }

	private static volatile boolean positionSinceTickEnd;
	private static final Set<String> reportedSources = ConcurrentHashMap.newKeySet();

	private PacketSafety() {
	}

	public static Verdict check(Packet<?> packet) {
		if (packet instanceof ServerboundClientTickEndPacket) {
			positionSinceTickEnd = false;
			return Verdict.Send;
		}
		if (!(packet instanceof ServerboundMovePlayerPacket move)) {
			return Verdict.Send;
		}
		if (invalid(move)) {
			reportInvalid(move);
			return Verdict.Drop;
		}
		if (!move.hasPosition()) {
			return Verdict.Send;
		}
		if (positionSinceTickEnd) {
			return Verdict.SplitThenSend; // caller sends a tick end first, which resets the flag
		}
		positionSinceTickEnd = true;
		return Verdict.Send;
	}

	/** After a split, the position that follows the injected tick end. */
	public static void markPositionSent() {
		positionSinceTickEnd = true;
	}

	public static void reset() {
		positionSinceTickEnd = false;
	}

	private static boolean invalid(ServerboundMovePlayerPacket move) {
		return Double.isNaN(move.getX(0)) || Double.isNaN(move.getY(0)) || Double.isNaN(move.getZ(0))
			|| !Float.isFinite(move.getYRot(0)) || !Float.isFinite(move.getXRot(0));
	}

	/** Logs the first frame outside Minecraft/Redline plumbing — i.e. the module that built the packet. */
	private static void reportInvalid(ServerboundMovePlayerPacket move) {
		String source = StackWalker.getInstance().walk(frames -> frames
			.map(f -> f.getClassName() + "." + f.getMethodName() + ":" + f.getLineNumber())
			.filter(s -> s.startsWith("dev.redline.module") || s.startsWith("dev.redline.rotation"))
			.findFirst().orElse("vanilla/unknown"));
		if (reportedSources.add(source)) {
			Redline.LOGGER.error("Dropped a move packet with NaN/infinite values (server would kick): {} from {}", move, source);
		}
	}
}
