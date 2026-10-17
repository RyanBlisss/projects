package dev.redline.util;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * Item lists written as text, for layouts and junk lists: {@code "pearl, wind_charge"} is a priority list
 * (the first entry you have wins), {@code "sword|spear"} is one priority level with several options (the
 * best of them wins). An entry is an item id ({@code ender_pearl}, {@code minecraft:cobweb}) or a group:
 * sword, axe, pickaxe, shovel, hoe, spear, mace, bow, crossbow, trident, blocks, food, pearl, wind, totem,
 * gapple, potion, xp, water, cobweb, arrows, any.
 */
public final class ItemFilter {
	private final List<List<Predicate<ItemStack>>> levels;

	private ItemFilter(List<List<Predicate<ItemStack>>> levels) {
		this.levels = levels;
	}

	public static ItemFilter parse(String text) {
		List<List<Predicate<ItemStack>>> levels = new ArrayList<>();
		for (String level : text.split(",")) {
			List<Predicate<ItemStack>> options = new ArrayList<>();
			for (String option : level.split("\\|")) {
				Predicate<ItemStack> predicate = entry(option.trim().toLowerCase(Locale.ROOT));
				if (predicate != null) {
					options.add(predicate);
				}
			}
			if (!options.isEmpty()) {
				levels.add(options);
			}
		}
		return new ItemFilter(levels);
	}

	public boolean isEmpty() {
		return levels.isEmpty();
	}

	/** Priority level {@code stack} matches (0 = most wanted), or -1 if none. */
	public int level(ItemStack stack) {
		if (stack.isEmpty()) {
			return -1;
		}
		for (int i = 0; i < levels.size(); i++) {
			for (Predicate<ItemStack> option : levels.get(i)) {
				if (option.test(stack)) {
					return i;
				}
			}
		}
		return -1;
	}

	public boolean matches(ItemStack stack) {
		return level(stack) >= 0;
	}

	private static Predicate<ItemStack> entry(String name) {
		return switch (name) {
			case "" -> null;
			case "any", "*" -> stack -> !stack.isEmpty();
			case "sword", "swords" -> stack -> stack.is(ItemTags.SWORDS);
			case "axe", "axes" -> stack -> stack.is(ItemTags.AXES);
			case "pickaxe", "pickaxes" -> stack -> stack.is(ItemTags.PICKAXES);
			case "shovel", "shovels" -> stack -> stack.is(ItemTags.SHOVELS);
			case "hoe", "hoes" -> stack -> stack.is(ItemTags.HOES);
			case "spear", "spears" -> stack -> stack.is(ItemTags.SPEARS);
			case "arrows" -> stack -> stack.is(ItemTags.ARROWS);
			case "mace" -> stack -> stack.is(Items.MACE);
			case "bow" -> stack -> stack.is(Items.BOW);
			case "crossbow" -> stack -> stack.is(Items.CROSSBOW);
			case "trident" -> stack -> stack.is(Items.TRIDENT);
			case "blocks" -> stack -> stack.getItem() instanceof BlockItem;
			case "food" -> stack -> stack.get(DataComponents.FOOD) != null;
			case "pearl", "pearls" -> stack -> stack.is(Items.ENDER_PEARL);
			case "wind" -> stack -> stack.is(Items.WIND_CHARGE);
			case "totem" -> stack -> stack.is(Items.TOTEM_OF_UNDYING);
			case "gapple" -> stack -> stack.is(Items.GOLDEN_APPLE) || stack.is(Items.ENCHANTED_GOLDEN_APPLE);
			case "potion" -> stack -> stack.is(Items.SPLASH_POTION) || stack.is(Items.POTION) || stack.is(Items.LINGERING_POTION);
			case "xp" -> stack -> stack.is(Items.EXPERIENCE_BOTTLE);
			case "water" -> stack -> stack.is(Items.WATER_BUCKET);
			case "cobweb", "web" -> stack -> stack.is(Items.COBWEB);
			default -> {
				Identifier id = Identifier.tryParse(name.contains(":") ? name : "minecraft:" + name);
				yield id == null ? null : stack -> BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(id);
			}
		};
	}

	/** How good a stack is among matches of the same level: weapons by damage, food by nutrition, else by count. */
	public static double quality(ItemStack stack) {
		ItemAttributeModifiers modifiers = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
		double damage = modifiers.compute(Attributes.ATTACK_DAMAGE, 0, EquipmentSlot.MAINHAND);
		if (damage > 0) {
			return damage * 100 + (stack.isDamageableItem() ? stack.getMaxDamage() - stack.getDamageValue() : 0) / 10000.0;
		}
		FoodProperties food = stack.get(DataComponents.FOOD);
		if (food != null) {
			return food.nutrition() + food.saturation();
		}
		return stack.getCount();
	}
}
