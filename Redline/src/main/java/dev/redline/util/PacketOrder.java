package dev.redline.util;

import dev.redline.Redline;
import dev.redline.event.Listener;
import dev.redline.event.Priority;
import dev.redline.event.events.PacketEvent;
import dev.redline.event.events.TickEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromEntityPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;

/**
 * Keeps hotbar switches in an order vanilla can produce. Vanilla handles number keys before clicks, so within
 * one "packet window" (everything between two movement packets — or tick-end packets, when no movement was
 * sent) a slot change never comes <em>after</em> an attack, item use, release, dig, sprint/sneak command or
 * inventory click. Anti-cheats check exactly that (Flatline's PacketOrderE). So a switch asked for after such
 * an action this window waits — locally too, so client and server agree — and goes out at the start of the
 * next tick, before that tick's clicks and its movement packet.
 */
public final class PacketOrder {
	private static volatile boolean actionThisWindow;
	/** A movement packet went out since the last tick-end (then tick-end doesn't start a new window). */
	private static volatile boolean movedSinceTickEnd;
	/** A deferred hotbar slot (-1 = none). */
	private static int pendingSlot = -1;

	private PacketOrder() {
	}

	public static void init() {
		// Send, not Sent: in game-thread order, as the game hands packets over (Sent can lag on the network
		// thread). Lowest priority, so packets another module cancels (Blink...) don't count.
		Redline.EVENTS.subscribe(new Listener<>(PacketEvent.Send.class, e -> {
			if (!e.isCancelled()) {
				track(e.packet());
			}
		}, Priority.LOWEST, "PacketOrder"));
		// At the start of the next tick: a new window, and before that tick's clicks. Not right after the movement
		// packet — anything sent between it and the tick's end is what "Post" checks flag.
		Redline.EVENTS.subscribe(new Listener<>(TickEvent.Pre.class, e -> flush(), Priority.HIGHEST + 1, "PacketOrder"));
	}

	/**
	 * Attribute swap, step one: tells the server you hold hotbar {@code slot} while your own selection stays put
	 * (the client keeps showing, and acting with, the item you really hold). Do the attack right after: the
	 * server works out damage, enchantments and reach from the item in hand when the packet arrives. Step two
	 * happens by itself — the "back to your slot" packet goes out first thing next tick, since a slot change
	 * after an attack in the same tick is what PacketOrderE flags.
	 * <p>
	 * Returns false (nothing sent) if a click already went out this window (a swap now would flag), or a
	 * different swap is already under way; hit with what you hold, or try next tick. True also when the
	 * server already thinks {@code slot} is in hand from a swap earlier this tick.
	 */
	public static boolean beginAttributeSwap(int slot) {
		var player = Minecraft.getInstance().player;
		int own = player.getInventory().getSelectedSlot();
		if (slot == own) {
			return true; // already in hand
		}
		if (serverSlotOverride == slot) {
			return true;
		}
		if (serverSlotOverride >= 0 || slotChangeWouldConflict()) {
			return false;
		}
		PacketUtil.send(new ServerboundSetCarriedItemPacket(slot));
		serverSlotOverride = slot;
		return true;
	}

	/** The slot the server was told you hold for an attribute swap (-1 = it matches your selection). */
	private static int serverSlotOverride = -1;

	/** Whether a slot change sent now would come after a conflicting action in this window. */
	public static boolean slotChangeWouldConflict() {
		return actionThisWindow && !DISABLED;
	}

	/** Dev control runs only ({@code -Predline.noPacketOrder}): switch slots whenever asked, like before. */
	private static final boolean DISABLED = Boolean.getBoolean("redline.noPacketOrder");

	/** A slot switch is waiting for the next window. */
	public static boolean hasPending() {
		return pendingSlot >= 0;
	}

	/** Called by {@link InventoryUtil#selectSlot} when it has to wait. */
	static void defer(int slot) {
		pendingSlot = slot;
	}

	/** Called when a slot is selected now: a later deferred one would undo it. */
	static void clearPending() {
		pendingSlot = -1;
	}

	private static void flush() {
		if (serverSlotOverride >= 0 && !actionThisWindow && Minecraft.getInstance().player != null) {
			serverSlotOverride = -1;
			// Back to what you hold. (If you changed slots yourself meanwhile, the game already sent that.)
			var player = Minecraft.getInstance().player;
			PacketUtil.send(new ServerboundSetCarriedItemPacket(player.getInventory().getSelectedSlot()));
		}
		if (pendingSlot >= 0 && !actionThisWindow && Minecraft.getInstance().player != null) {
			int slot = pendingSlot;
			pendingSlot = -1;
			InventoryUtil.selectSlot(slot);
		}
	}

	private static void track(Packet<?> packet) {
		if (packet instanceof ServerboundMovePlayerPacket) {
			actionThisWindow = false;
			movedSinceTickEnd = true;
		} else if (packet instanceof ServerboundClientTickEndPacket) {
			if (!movedSinceTickEnd) {
				actionThisWindow = false; // no movement this tick: tick-end closes the window instead
			}
			movedSinceTickEnd = false;
		} else if (packet instanceof ServerboundAttackPacket || packet instanceof ServerboundInteractPacket
			|| packet instanceof ServerboundUseItemPacket || packet instanceof ServerboundUseItemOnPacket
			|| packet instanceof ServerboundPlayerActionPacket || packet instanceof ServerboundPlayerCommandPacket
			|| packet instanceof ServerboundContainerClickPacket || packet instanceof ServerboundContainerClosePacket
			|| packet instanceof ServerboundPickItemFromBlockPacket || packet instanceof ServerboundPickItemFromEntityPacket) {
			actionThisWindow = true;
		}
	}
}
