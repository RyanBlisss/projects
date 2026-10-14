package dev.redline.module.combat;

import dev.redline.event.events.TickEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.InventoryUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;

/** Leaves the server when a danger condition hits, then turns itself off (so rejoining is safe). */
public final class AutoDisconnect extends Module {
	private final NumberSetting health = number("Health", "Leave at or below this health (0 = off)", 6, 0, 40, 0.5);
	private final BoolSetting noTotems = bool("NoTotems", "Leave when you run out of totems (only if you had one)", false);
	private final BoolSetting playerNear = bool("PlayerNear", "Leave when another player comes within Range", false);
	private final NumberSetting range = when(playerNear::isOn, number("Range", "Distance for PlayerNear, blocks", 16, 2, 128, 1));

	private boolean hadTotem;

	public AutoDisconnect() {
		super("AutoDisconnect", "Leaves the server when in danger", Category.Combat, Style.Ghost);
		on(TickEvent.Post.class, e -> tick(mc.player));
	}

	@Override
	protected void onEnable() {
		hadTotem = false;
	}

	private void tick(LocalPlayer player) {
		String reason = null;
		int totems = InventoryUtil.count(s -> s.is(Items.TOTEM_OF_UNDYING)) + (player.getOffhandItem().is(Items.TOTEM_OF_UNDYING) ? 1 : 0);
		hadTotem |= totems > 0;

		if (health.getDouble() > 0 && player.getHealth() <= health.getDouble()) {
			reason = "health " + String.format("%.1f", player.getHealth());
		} else if (noTotems.isOn() && hadTotem && totems == 0) {
			reason = "out of totems";
		} else if (playerNear.isOn()) {
			for (Entity entity : mc.level.entitiesForRendering()) {
				if (entity instanceof Player other && other != player && other.distanceTo(player) <= range.getDouble()) {
					reason = other.getName().getString() + " nearby";
					break;
				}
			}
		}

		if (reason != null) {
			setEnabled(false);
			Component message = Component.literal("Redline AutoDisconnect: " + reason);
			// Queue it: disconnecting in the middle of a tick would pull the world out from under it.
			mc.schedule(() -> mc.disconnectFromWorld(message));
		}
	}
}
