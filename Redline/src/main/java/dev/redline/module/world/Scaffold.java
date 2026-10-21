package dev.redline.module.world;

import dev.redline.Redline;
import dev.redline.event.Priority;
import dev.redline.event.events.EdgeSafetyEvent;
import dev.redline.event.events.PlayerUpdateEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.BlockUtil;
import dev.redline.util.CombatUtil;
import dev.redline.util.KeyUtil;
import dev.redline.util.MoveUtil;
import dev.redline.util.Placer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Places blocks under you as you walk.
 * <ul>
 *   <li><b>Ghost</b> — legit-looking bridging: auto-sneak at block edges ("eagle"); the head turns to the
 *   face under your feet at a human pace ({@code AimSpeed}, on the mouse grid), and it clicks only once
 *   that rotation is on the block, with line of sight and normal reach, after a random pause.</li>
 *   <li><b>Blatant</b> — aims instantly (or at {@code TurnSpeed}) through anything, places, optionally
 *   expands ahead, towers straight up while jump is held, and keeps you from walking off edges.</li>
 * </ul>
 * Both aim silently: the server and your player model look at the face, your camera stays yours.
 * Placement reproduces a vanilla right-click: {@code ServerboundUseItemOnPacket}, swing client-side.
 */
public final class Scaffold extends Module {
	public enum Rotations { Silent, None }

	public enum Switch { Silent, Normal, None }

	public enum Pick { First, Largest }

	// Ghost
	private final BoolSetting eagle = ghostOnly(bool("Eagle", "Sneak automatically at block edges", true));
	private final NumberSetting aimSpeed = ghostOnly(number("AimSpeed", "Head turn per tick per axis toward the face (server-side), degrees", 30, 5, 180, 1));
	private final NumberSetting minDelay = ghostOnly(number("MinDelay", "Shortest wait between clicks, ticks", 1, 0, 10, 1));
	private final NumberSetting maxDelay = ghostOnly(number("MaxDelay", "Longest wait between clicks, ticks", 3, 0, 10, 1));

	// Blatant
	private final NumberSetting delay = blatantOnly(number("Delay", "Ticks between placements", 0, 0, 10, 1));
	private final NumberSetting expand = blatantOnly(number("Expand", "Place this many blocks ahead in your walking direction", 0, 0, 5, 1));
	private final EnumSetting<Rotations> rotations = blatantOnly(choice("Rotations", "Silent: server sees you aim at the face. None: place without aiming", Rotations.Silent));
	private final NumberSetting turnSpeed = blatantOnly(number("TurnSpeed", "Max degrees per tick per axis (0 = instant)", 0, 0, 180, 1));
	private final BoolSetting tower = blatantOnly(bool("Tower", "Go straight up while holding jump without moving", true));
	private final BoolSetting towerMoving = blatantOnly(when(tower::isOn, bool("TowerMoving", "Also tower while walking (keeps your horizontal speed)", false)));
	private final NumberSetting towerSpeed = blatantOnly(number("TowerSpeed", "Upward speed when towering, blocks/tick (vanilla jump 0.42)", 0.42, 0.10, 1.00, 0.01));
	private final BoolSetting safeWalk = blatantOnly(bool("SafeWalk", "Never walk off edges", true));
	private final BoolSetting keepSprint = blatantOnly(bool("KeepSprint", "Allow sprinting while scaffolding", false));

	// Shared
	private final EnumSetting<Switch> switchMode = choice("Switch",
		"Silent: swap to blocks only for the placement. Normal: select the block slot. None: use the held item", Switch.Silent);
	private final EnumSetting<Pick> pick = choice("Pick", "Which block stack to use: the held/first one, or the biggest in the hotbar", Pick.First);
	private final BoolSetting swing = bool("Swing", "Play the swing animation (client-side only)", true);

	private int cooldown;
	private BlockUtil.Placement pending;
	/** Ghost Eagle is holding the sneak key for you. */
	private boolean sneaking;

	public Scaffold() {
		super("Scaffold", "Places blocks under you", Category.World, Style.Ghost, Style.Blatant);
		on(PlayerUpdateEvent.class, e -> beforePhysics(mc.player));
		// Click first, with the rotation last tick's movement packet already carried (a click on the next
		// frame, before this tick's movement packet — vanilla order; clicking after it is what Post checks
		// catch), then plan and turn toward the next placement.
		on(TickEvent.Pre.class, e -> {
			eagle(mc.player);
			place(mc.player);
			plan(mc.player);
		});
		on(EdgeSafetyEvent.class, e -> {
			if (style() == Style.Blatant && safeWalk.isOn()) {
				e.setSafe(true);
			}
		});
	}

	@Override
	protected void onEnable() {
		cooldown = 0;
		pending = null;
		sneaking = false;
	}

	@Override
	protected void onDisable() {
		if (sneaking) {
			sneaking = false;
			KeyUtil.restore(mc.options.keyShift);
		}
	}

	/**
	 * Ghost Eagle: the real sneak key goes down at an edge and up when there's a block under you again —
	 * before the tick reads your input, so the movement is a true sneak (slowed, and what the server's
	 * movement prediction expects), not just the sneak flag.
	 */
	private void eagle(LocalPlayer player) {
		boolean want = style() == Style.Ghost && eagle.isOn() && player.onGround() && overEdge(player);
		if (want && !sneaking) {
			mc.options.keyShift.setDown(true);
			sneaking = true;
		} else if (!want && sneaking) {
			KeyUtil.restore(mc.options.keyShift);
			sneaking = false;
		}
	}

	// ---- ghost --------------------------------------------------------------

	private void beforePhysics(LocalPlayer player) {
		if (style() == Style.Ghost) {
			return; // Eagle presses the sneak key at tick start instead
		}

		if (!keepSprint.isOn() && pending != null) {
			player.setSprinting(false);
		}
		// Tower: jump held, a block to stand on just got placed; standing still unless TowerMoving.
		boolean moving = MoveUtil.hasMovementInput(player);
		if (tower.isOn() && player.input.keyPresses.jump() && player.onGround() && (!moving || towerMoving.isOn())) {
			Vec3 v = player.getDeltaMovement();
			player.setDeltaMovement(moving ? v.x : 0, towerSpeed.getDouble(), moving ? v.z : 0);
		}
	}

	/** Standing on ground but the block right under the player's center is air. */
	private boolean overEdge(LocalPlayer player) {
		BlockPos under = BlockPos.containing(player.getX(), player.getY() - 0.5, player.getZ());
		return BlockUtil.isReplaceable(mc.level, under);
	}

	// ---- aiming -------------------------------------------------------------

	/** Picks the face to click this tick and turns the server-side head toward it. */
	private void plan(LocalPlayer player) {
		pending = null;
		BlockPos target = findTarget(player);
		if (target == null) {
			return;
		}
		pending = BlockUtil.findPlacement(mc.level, target);
		if (pending == null) {
			return;
		}
		Vec3 eye = player.getEyePosition();
		Rotation goal = RotationUtil.toward(eye, pending.hitVec());
		if (style() == Style.Ghost) {
			if (pending.hitVec().distanceTo(eye) > player.blockInteractionRange() || !Placer.canSee(pending.hitResult())) {
				pending = null;
				return;
			}
			CombatUtil.silentTurn(goal, aimSpeed.getFloat());
		} else if (rotations.is(Rotations.Silent)) {
			Rotation from = Redline.rotations().serverRotation();
			Redline.rotations().request(RotationUtil.step(from, goal, turnSpeed.getFloat()), Priority.HIGH);
		}
	}

	/** The first free spot below the feet, walking up to {@code Expand} blocks ahead (Blatant). */
	private BlockPos findTarget(LocalPlayer player) {
		BlockPos feet = BlockPos.containing(player.getX(), player.getY() - 1, player.getZ());
		Vec3 dir = MoveUtil.inputDirection(player);
		int ahead = style() == Style.Blatant ? expand.getInt() : 0;
		for (int i = 0; i <= ahead; i++) {
			BlockPos pos = BlockPos.containing(player.getX() + dir.x * i, feet.getY(), player.getZ() + dir.z * i);
			if (BlockUtil.isReplaceable(mc.level, pos)) {
				return pos;
			}
		}
		return null;
	}

	// ---- placing ------------------------------------------------------------

	private void place(LocalPlayer player) {
		if (cooldown > 0) {
			cooldown--;
			return;
		}

		if (pending == null || !BlockUtil.isReplaceable(mc.level, pending.hitResult().getBlockPos().relative(pending.hitResult().getDirection()))
			|| pending.hitVec().distanceTo(player.getEyePosition()) > player.blockInteractionRange()) {
			return; // planned last tick: already filled, or out of reach since
		}
		// Last tick's movement packet carried the rotation: click only if it's on the block.
		boolean aims = style() == Style.Ghost || rotations.is(Rotations.Silent);
		if (aims && !RotationUtil.hits(player.getEyePosition(), Redline.rotations().serverRotation(), new AABB(pending.neighbor()), 6)) {
			return; // still turning toward the face
		}
		BlockHitResult hit = pending.hitResult();

		int slot = pick.is(Pick.Largest) ? largestBlockSlot(player) : BlockUtil.findBlockSlot(player);
		if (slot < 0 && !switchMode.is(Switch.None)) {
			return;
		}
		int previous = player.getInventory().getSelectedSlot();
		if (!switchMode.is(Switch.None)) {
			player.getInventory().setSelectedSlot(slot);
		}

		InteractionResult result = mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
		if (result instanceof InteractionResult.Success success && success.swingSource() == InteractionResult.SwingSource.PREDICTED && swing.isOn()) {
			player.swing(InteractionHand.MAIN_HAND, player.getMainHandItem().getInteractAnimation(), false);
		}

		if (switchMode.is(Switch.Silent)) {
			player.getInventory().setSelectedSlot(previous);
		}
		cooldown = style() == Style.Ghost ? randomDelay() : delay.getInt();
	}

	private int randomDelay() {
		int lo = Math.min(minDelay.getInt(), maxDelay.getInt());
		int hi = Math.max(minDelay.getInt(), maxDelay.getInt());
		return ThreadLocalRandom.current().nextInt(lo, hi + 1);
	}

	/** Hotbar slot holding the biggest stack of placeable blocks, or -1. */
	private static int largestBlockSlot(LocalPlayer player) {
		Inventory inventory = player.getInventory();
		int best = -1;
		for (int slot = 0; slot < Inventory.SELECTION_SIZE; slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (stack.getItem() instanceof BlockItem && (best < 0 || stack.getCount() > inventory.getItem(best).getCount())) {
				best = slot;
			}
		}
		return best;
	}

	/** Blocks left to place: every placeable block stack in the hotbar. */
	private static int blocksLeft(LocalPlayer player) {
		Inventory inventory = player.getInventory();
		int total = 0;
		for (int slot = 0; slot < Inventory.SELECTION_SIZE; slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (stack.getItem() instanceof BlockItem) {
				total += stack.getCount();
			}
		}
		return total;
	}

	@Override
	public String hudInfo() {
		String mode = style() == Style.Ghost ? "Eagle" : (tower.isOn() ? "Tower" : "Bridge");
		return mc.player == null ? mode : mode + " " + blocksLeft(mc.player);
	}
}
