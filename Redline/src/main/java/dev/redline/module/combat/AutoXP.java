package dev.redline.module.combat;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.rotation.RotationUtil;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.InventoryUtil;
import dev.redline.util.Targets;
import dev.redline.util.Trajectory;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;

import java.util.List;

/**
 * Mends your armor on its own when your Mending armor drops below {@code Threshold}:
 * <ol>
 *   <li>With an enemy within {@code EnemyRange} (Blatant, {@code PearlAway}): pearls away first — directions
 *   away from the enemy are simulated and the throw that lands on solid ground the farthest from it
 *   (at least {@code MinDistance}) is used.</li>
 *   <li>Once you've landed (or nobody is near): throws only as many XP bottles as your Mending gear still
 *   needs ({@link CombatUtil#xpBottlesNeeded}) — more only if their random rolls fall short.</li>
 * </ol>
 * <b>Ghost</b> never pearls: it only mends while no enemy is within {@code EnemyRange}, one bottle every
 * {@code Interval} ticks. All throws look down / away server-side only; your camera doesn't move.
 */
public final class AutoXP extends Module {
	private enum Stage { Idle, Pearling, Mending }

	private final NumberSetting threshold = number("Threshold", "Start mending below this armor durability, %", 40, 1, 99, 1);
	private final NumberSetting enemyRange = number("EnemyRange", "Enemies within this distance count as a threat, blocks", 12, 2, 40, 1);
	private final BoolSetting pearlAway = blatantOnly(bool("PearlAway", "Pearl away from enemies before mending", true));
	private final NumberSetting minDistance = blatantOnly(when(pearlAway::isOn,
		number("MinDistance", "Pearl landing at least this far from the enemy, blocks", 18, 4, 60, 1)));
	private final NumberSetting interval = ghostOnly(number("Interval", "Ticks between bottles", 2, 1, 10, 1));
	private final NumberSetting perTick = blatantOnly(number("PerTick", "Bottles per tick", 3, 1, 10, 1));
	private final NumberSetting settle = number("Settle",
		"Ticks to wait after a batch until its bottles are visible before predicting again (raise with high ping)", 3, 0, 20, 1);
	private final NumberSetting bottleXp = number("BottleXp", "XP assumed per bottle (vanilla 3–11, average 7; higher = less waste, more top-ups)", 7, 3, 11, 0.5);
	private final NumberSetting mendPitch = number("MendPitch", "Look this far down when throwing bottles (server-side), degrees", 90, 30, 90, 1);
	private final NumberSetting cooldown = number("Cooldown", "Wait after a mending run before checking again, ticks", 20, 0, 200, 1);
	private final NumberSetting searchYaw = blatantOnly(when(pearlAway::isOn,
		number("SearchYaw", "Pearl-away: try throws up to this far left/right of straight away from the enemy, degrees", 60, 0, 180, 5)));
	private final NumberSetting pearlTimeout = blatantOnly(when(pearlAway::isOn,
		number("PearlTimeout", "Pearl-away: start mending after this long even if the pearl hasn't landed, ticks", 80, 10, 200, 5)));
	private final Targets targets = targets(true, false, false);

	private Stage stage = Stage.Idle;
	private int timer;

	public AutoXP() {
		super("AutoXP", "Pearls away and mends your armor with XP", Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	@Override
	protected void onEnable() {
		stage = Stage.Idle;
		timer = 0;
	}

	private void tick(LocalPlayer player) {
		if (mc.gui.screen() != null) {
			return;
		}
		double lowest = CombatUtil.lowestMendingArmor(player);
		int bottles = InventoryUtil.findHotbar(stack -> stack.is(Items.EXPERIENCE_BOTTLE));
		LivingEntity enemy = nearestEnemy(player);
		switch (stage) {
			case Idle -> {
				if (timer-- > 0 || lowest * 100 >= threshold.getDouble() || bottles < 0) {
					return;
				}
				if (enemy == null) {
					stage = Stage.Mending;
				} else if (style() == Style.Blatant && pearlAway.isOn()) {
					pearlAway(player, enemy);
				}
			}
			case Pearling -> {
				// Teleported (our pearl is gone) and standing again — or give up waiting.
				if (timer-- <= 0 || (!pearlInFlight(player) && player.onGround())) {
					stage = Stage.Mending;
				}
			}
			case Mending -> {
				boolean threatened = enemy != null && style() == Style.Ghost;
				if (lowest >= 1.0 || bottles < 0 || threatened) {
					stage = Stage.Idle;
					timer = cooldown.getInt();
					return;
				}
				if (timer-- > 0) {
					return;
				}
				int count = Math.min(style() == Style.Blatant ? perTick.getInt() : 1, CombatUtil.xpBottlesNeeded(player, bottleXp.getDouble()));
				if (count == 0) {
					return; // enough XP is already on its way
				}
				for (int i = 0; i < count; i++) {
					int slot = InventoryUtil.findHotbar(stack -> stack.is(Items.EXPERIENCE_BOTTLE));
					if (slot < 0) {
						break;
					}
					CombatUtil.throwFromSlot(slot, new Rotation(player.getYRot(), mendPitch.getFloat()));
				}
				// Thrown bottles show up a tick or two later: don't count them as missing in the meantime.
				timer = Math.max(style() == Style.Ghost ? interval.getInt() - 1 : 0, settle.getInt());
			}
		}
	}

	private LivingEntity nearestEnemy(LocalPlayer player) {
		List<LivingEntity> found = targets.inRange(player, enemyRange.getDouble());
		return found.isEmpty() ? null : found.getFirst();
	}

	private boolean pearlInFlight(LocalPlayer player) {
		for (Entity entity : mc.level.entitiesForRendering()) {
			if (entity instanceof ThrownEnderpearl pearl && pearl.getOwner() == player) {
				return true;
			}
		}
		return false;
	}

	/** Throw a pearl along the safest escape: on solid ground, as far from the enemy as possible. */
	private void pearlAway(LocalPlayer player, LivingEntity enemy) {
		int pearl = InventoryUtil.findHotbar(stack -> stack.is(Items.ENDER_PEARL));
		if (pearl < 0 || CombatUtil.onCooldown(pearl)) {
			return;
		}
		float away = RotationUtil.toward(enemy.getEyePosition(), player.getEyePosition()).yaw();
		Rotation best = null;
		double bestDistance = minDistance.getDouble();
		for (float dYaw = 0; dYaw <= searchYaw.getFloat(); dYaw = dYaw <= 0 ? -dYaw + 20 : -dYaw) {
			for (float pitch : new float[] {-40, -30, -20, -10, 0}) {
				Rotation rotation = new Rotation(away + dYaw, pitch);
				Trajectory.Path path = Trajectory.simulate(Trajectory.launchPoint(player, Trajectory.Spec.PEARL),
					Trajectory.launchVelocity(player, rotation, Trajectory.Spec.PEARL), Trajectory.Spec.PEARL, 160, player, Trajectory::hittable);
				if (!(path.hit() instanceof BlockHitResult landing) || landing.getDirection() != Direction.UP || !standable(landing.getBlockPos())) {
					continue;
				}
				double distance = path.end().distanceTo(enemy.position());
				if (distance > bestDistance) {
					bestDistance = distance;
					best = rotation;
				}
			}
		}
		if (best != null) {
			CombatUtil.throwFromSlot(pearl, best);
			stage = Stage.Pearling;
			timer = pearlTimeout.getInt();
		}
	}

	/** Solid ground with two free, dry blocks above it. */
	private boolean standable(BlockPos ground) {
		for (int dy = 1; dy <= 2; dy++) {
			BlockPos pos = ground.above(dy);
			if (!mc.level.getBlockState(pos).getCollisionShape(mc.level, pos).isEmpty() || !mc.level.getFluidState(pos).isEmpty()) {
				return false;
			}
		}
		return mc.level.getFluidState(ground).isEmpty();
	}

	@Override
	public String hudInfo() {
		return stage == Stage.Idle ? threshold.getInt() + "%" : stage.name();
	}
}
