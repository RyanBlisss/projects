package dev.redline.module.combat;

import com.mojang.blaze3d.platform.InputConstants;
import dev.redline.event.events.KeyInputEvent;
import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.rotation.Rotation;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.KeySetting;
import dev.redline.setting.NumberSetting;
import dev.redline.ui.Notifications;
import dev.redline.util.CombatUtil;
import dev.redline.util.InventoryUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.Items;

/**
 * Manual mending: alerts you when your Mending armor drops below {@code Threshold}; while you hold
 * {@code MendKey}, XP bottles are thrown at your feet — much faster than right-click spamming (vanilla
 * waits 4 ticks between clicks). Only as many as your Mending gear still needs are thrown
 * ({@link CombatUtil#xpBottlesNeeded}): XP already in the air or on the ground counts, and more follow
 * only if the bottles' random rolls fall short.
 * <ul>
 *   <li><b>Ghost</b>: one bottle every {@code Interval} ticks.</li>
 *   <li><b>Blatant</b>: {@code PerTick} bottles every tick.</li>
 * </ul>
 * Throws look straight down server-side (your camera doesn't move) and never visibly change your hotbar.
 */
public final class ManXP extends Module {
	private final NumberSetting threshold = number("Threshold", "Alert when Mending armor is below this durability, %", 50, 1, 99, 1);
	private final BoolSetting alert = bool("Alert", "Show a notification when armor gets low", true);
	private final KeySetting mendKey = add(new KeySetting("MendKey", "Hold to throw XP bottles", InputConstants.UNKNOWN));
	private final NumberSetting interval = ghostOnly(number("Interval", "Ticks between bottles (right-click spam is 4)", 2, 1, 10, 1));
	private final NumberSetting perTick = blatantOnly(number("PerTick", "Bottles per tick", 3, 1, 10, 1));
	private final NumberSetting settle = number("Settle",
		"Ticks to wait after a batch until its bottles are visible before predicting again (raise with high ping)", 3, 0, 20, 1);
	private final NumberSetting mendPitch = number("MendPitch", "Look this far down when throwing bottles (server-side), degrees", 90, 30, 90, 1);
	private final NumberSetting alertReset = when(alert::isOn, number("AlertReset", "Alert again only after armor recovers this far above Threshold, %", 5, 0, 50, 1));
	private final NumberSetting bottleXp = number("BottleXp", "XP assumed per bottle (vanilla 3–11, average 7; higher = less waste, more top-ups)", 7, 3, 11, 0.5);

	private boolean keyHeld;
	private boolean alerted;
	private int wait;

	public ManXP() {
		super("ManXP", "Hold a key to mend your armor with XP", Category.Combat, Style.Ghost, Style.Blatant);
		on(KeyInputEvent.class, e -> {
			if (mendKey.isBound() && mendKey.matches(e.key()) && e.action() != InputConstants.REPEAT) {
				keyHeld = e.isPress() && !e.screenOpen();
			}
		});
		on(TickEvent.Pre.class, e -> tick(mc.player));
	}

	@Override
	protected void onEnable() {
		keyHeld = false;
		alerted = false;
	}

	private void tick(LocalPlayer player) {
		double lowest = CombatUtil.lowestMendingArmor(player);
		if (alert.isOn() && !alerted && lowest * 100 < threshold.getDouble()) {
			String key = mendKey.isBound() ? mendKey.display() : "your MendKey";
			Notifications.info("Armor at " + Math.round(lowest * 100) + "%", "Hold " + key + " to mend");
			alerted = true;
		} else if (lowest * 100 >= threshold.getDouble() + alertReset.getDouble()) {
			alerted = false;
		}
		if (!keyHeld || lowest >= 1.0 || mc.gui.screen() != null || wait-- > 0) {
			return;
		}
		int count = Math.min(style() == Style.Blatant ? perTick.getInt() : 1, CombatUtil.xpBottlesNeeded(player, bottleXp.getDouble()));
		if (count == 0) {
			return; // enough XP is already on its way
		}
		for (int i = 0; i < count; i++) {
			int bottles = InventoryUtil.findHotbar(stack -> stack.is(Items.EXPERIENCE_BOTTLE));
			if (bottles < 0) {
				return;
			}
			CombatUtil.throwFromSlot(bottles, new Rotation(player.getYRot(), mendPitch.getFloat()));
		}
		// Thrown bottles show up a tick or two later: don't count them as missing in the meantime.
		wait = Math.max(style() == Style.Ghost ? interval.getInt() - 1 : 0, settle.getInt());
	}

	@Override
	public String hudInfo() {
		return Math.round(CombatUtil.lowestMendingArmor(mc.player) * 100) + "%";
	}
}
