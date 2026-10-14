package dev.redline.module.combat;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.InventoryUtil;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.equipment.Equippable;

import java.util.concurrent.ThreadLocalRandom;

/**
 * Equips your best armor (by armor + toughness), one shift-click at a time.
 * <ul>
 *   <li><b>Ghost</b>: only while your inventory screen is open, with a random pause between clicks.</li>
 *   <li><b>Blatant</b>: any time, inventory closed, every {@code Delay} ticks.</li>
 * </ul>
 */
public final class AutoArmor extends Module {
	private static final EquipmentSlot[] SLOTS = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

	private final NumberSetting minDelay = ghostOnly(number("MinDelay", "Shortest pause between clicks, ticks", 2, 0, 20, 1));
	private final NumberSetting maxDelay = ghostOnly(number("MaxDelay", "Longest pause between clicks, ticks", 5, 0, 20, 1));
	private final NumberSetting delay = blatantOnly(number("Delay", "Ticks between clicks", 0, 0, 20, 1));
	private final BoolSetting keepElytra = bool("KeepElytra", "Don't replace a worn elytra with a chestplate", true);

	private int cooldown;

	public AutoArmor() {
		super("AutoArmor", "Equips your best armor", Category.Combat, Style.Ghost, Style.Blatant);
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	private void tick(LocalPlayer player) {
		if (cooldown-- > 0) {
			return;
		}
		if (style() == Style.Ghost ? !(mc.gui.screen() instanceof InventoryScreen) : !InventoryUtil.canClickInventory()) {
			return;
		}

		for (int i = 0; i < SLOTS.length; i++) {
			EquipmentSlot slot = SLOTS[i];
			ItemStack worn = player.getItemBySlot(slot);
			if (slot == EquipmentSlot.CHEST && keepElytra.isOn() && worn.is(Items.ELYTRA)) {
				continue;
			}
			int bestIndex = -1;
			double bestScore = score(worn, slot);
			for (int inv = 0; inv < 36; inv++) {
				double score = score(player.getInventory().getItem(inv), slot);
				if (score > bestScore) {
					bestScore = score;
					bestIndex = inv;
				}
			}
			if (bestIndex < 0) {
				continue;
			}
			// Shift-click the worn piece off first, then the better one on.
			int armorMenuSlot = 5 + i;
			InventoryUtil.click(worn.isEmpty() ? InventoryUtil.menuSlot(bestIndex) : armorMenuSlot, 0, ContainerInput.QUICK_MOVE);
			cooldown = nextDelay();
			return;
		}
	}

	/** Armor value for {@code slot}; -1 when the stack doesn't go there. */
	private static double score(ItemStack stack, EquipmentSlot slot) {
		Equippable equippable = stack.get(DataComponents.EQUIPPABLE);
		if (stack.isEmpty() || equippable == null || equippable.slot() != slot) {
			return stack.isEmpty() ? 0 : -1;
		}
		ItemAttributeModifiers modifiers = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
		return 1 + modifiers.compute(Attributes.ARMOR, 0, slot) * 10 + modifiers.compute(Attributes.ARMOR_TOUGHNESS, 0, slot) * 4;
	}

	private int nextDelay() {
		if (style() == Style.Blatant) {
			return delay.getInt();
		}
		int lo = Math.min(minDelay.getInt(), maxDelay.getInt());
		int hi = Math.max(minDelay.getInt(), maxDelay.getInt());
		return ThreadLocalRandom.current().nextInt(lo, hi + 1);
	}
}
