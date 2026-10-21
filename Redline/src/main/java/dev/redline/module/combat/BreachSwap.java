package dev.redline.module.combat;

import dev.redline.event.Priority;
import dev.redline.event.events.AttackEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.EnumSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.CombatUtil;
import dev.redline.util.PacketOrder;
import dev.redline.util.SlotSwitch;
import dev.redline.util.Targets;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;

/**
 * Hits armored targets with your Breach mace: when you attack someone wearing armor, the hit is made with the
 * hotbar mace that has the highest Breach level.
 * <ul>
 *   <li>{@code Swap} Visible (default): the mace really comes out for the hit, like a number key, and your
 *   item returns {@code MinSwitchBack}–{@code MaxSwitchBack} ticks later — 1 tick by default, the shortest it
 *   can be (a switch back in the hit's own tick is what PacketOrderE flags).</li>
 *   <li>{@code Swap} Attribute: an attribute swap. You keep holding your sword on screen; the server is told
 *   "mace" just before the attack packet and "sword" again first thing next tick, so the hit gets the mace's
 *   damage and Breach while nobody sees a switch. (If a click already went out this tick, that hit stays a
 *   sword hit.)</li>
 * </ul>
 * <p>
 * Breach cuts the target's armor effectiveness by 15% per level, so against bare targets it adds nothing —
 * {@code MinArmor} skips those. Against shields, hits go through unchanged. Built from the description of the
 * module this mirrors ("swaps to a breach mace when hitting someone"), not from its code.
 * <p>
 * Works with KillAura, TriggerBot and your own clicks alike (it hooks the hit itself). With AutoMace on, this
 * module decides which mace is used on armored targets.
 */
public final class BreachSwap extends Module {
	public enum Swap { Attribute, Visible }

	private final EnumSetting<Swap> swap = choice("Swap", "Visible: the mace shows in your hand for a moment. Attribute: only the server sees it, your hand stays", Swap.Visible);
	private final NumberSetting minArmor = number("MinArmor", "Only against targets with at least this much armor (a full diamond set is 20)", 6, 0, 30, 1);
	private final BoolSetting requireBreach = bool("RequireBreach", "Only maces that actually have Breach (off: any mace beats other items against armor)", true);
	private final BoolSetting onlyFalling = bool("OnlyFalling", "Only while falling far enough for a smash (the Breach hit then deals the big damage)", false);
	private final NumberSetting minFall = when(onlyFalling::isOn, number("MinFall", "OnlyFalling: fallen at least this far, blocks", 1.6, 1.6, 20.0, 0.1));
	private final NumberSetting minSwitchBack = when(() -> swap.is(Swap.Visible), number("MinSwitchBack", "Visible: shortest time the mace stays out, ticks (1 = the shortest possible)", 1, 1, 40, 1));
	private final NumberSetting maxSwitchBack = when(() -> swap.is(Swap.Visible), number("MaxSwitchBack", "Visible: longest time the mace stays out, ticks", 1, 1, 40, 1));
	private final Targets targets = targets(true, true, false);

	private final SlotSwitch slots = new SlotSwitch();

	public BreachSwap() {
		super("BreachSwap", "Swaps to your Breach mace when you hit armored targets", Category.Combat, Style.Ghost);
		// Lowest: after AutoMace's own hit hook, so on an armored target the Breach mace is the one that stays.
		on(AttackEvent.Pre.class, e -> beforeAttack(mc.player, e.target()), Priority.LOWEST);
		on(TickEvent.Pre.class, e -> slots.tick());
	}

	@Override
	protected void onEnable() {
		slots.reset();
	}

	@Override
	protected void onDisable() {
		slots.backNow();
	}

	private void beforeAttack(LocalPlayer player, Entity target) {
		if (!(target instanceof LivingEntity living) || !targets.accepts(player, living) || living.getArmorValue() < minArmor.getInt()) {
			return;
		}
		if (onlyFalling.isOn() && (player.fallDistance < minFall.getDouble() || player.isFallFlying())) {
			return;
		}
		int slot = bestMace(player);
		if (slot < 0) {
			return;
		}
		if (swap.is(Swap.Attribute)) {
			PacketOrder.beginAttributeSwap(slot); // the attack in progress becomes the Breach hit, on the server
			return;
		}
		if (player.getInventory().getSelectedSlot() != slot) {
			slots.hold(slot); // the attack in progress becomes the Breach hit
		}
		slots.releaseAfter(minSwitchBack.getInt(), maxSwitchBack.getInt());
	}

	/** The hotbar mace with the highest Breach level (maces without Breach only when allowed), or -1. */
	private int bestMace(LocalPlayer player) {
		int best = -1;
		int bestLevel = -1;
		for (int slot = 0; slot < 9; slot++) {
			ItemStack stack = player.getInventory().getItem(slot);
			if (!stack.is(Items.MACE)) {
				continue;
			}
			int level = CombatUtil.enchantmentLevel(Enchantments.BREACH, stack);
			if (level == 0 && requireBreach.isOn()) {
				continue;
			}
			if (level > bestLevel) {
				best = slot;
				bestLevel = level;
			}
		}
		return best;
	}

	@Override
	public String hudInfo() {
		return "armor ≥ " + minArmor.getInt();
	}
}
