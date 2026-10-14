package dev.redline.module.combat;

import dev.redline.event.events.AttackEvent;
import dev.redline.module.Category;
import dev.redline.module.Module;
import dev.redline.module.Style;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.NumberSetting;
import dev.redline.util.PacketUtil;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.item.Items;

/**
 * Fakes a fall right before a mace hit. The mace's smash bonus comes from the server's own
 * {@code fallDistance} (needs {@code > 1.5}, not gliding); this climbs {@code Height} blocks with
 * off-ground position packets and drops straight back, so the server records a {@code Height}-block
 * fall and the hit becomes a full smash. A smash also resets fall distance, so no fall damage.
 * Vanilla rejects a single move of ~10+ blocks, so the climb is split into hops of at most 9.5.
 */
public final class MaceSmash extends Module {
	private static final double MAX_HOP = 9.5;

	private final NumberSetting height = number("Height", "Fake fall height, blocks (smash bonus grows with it)", 10.0, 1.6, 64.0, 0.1);
	private final BoolSetting onlyMace = bool("OnlyMace", "Only when hitting with a mace", true);

	public MaceSmash() {
		super("MaceSmash", "Fakes a fall before mace hits for maximum smash damage", Category.Combat, Style.Blatant);
		on(AttackEvent.Pre.class, e -> beforeAttack(mc.player));
	}

	private void beforeAttack(LocalPlayer player) {
		if (onlyMace.isOn() && !player.getMainHandItem().is(Items.MACE)) {
			return;
		}
		if (player.fallDistance > 1.5 || player.isFallFlying()) {
			return; // a real fall already smashes
		}
		double x = player.getX(), y = player.getY(), z = player.getZ();
		double total = height.getDouble();
		int hops = (int) Math.ceil(total / MAX_HOP);
		for (int i = 1; i <= hops; i++) {
			PacketUtil.send(new ServerboundMovePlayerPacket.Pos(x, y + total * i / hops, z, false, false));
		}
		for (int i = hops - 1; i >= 0; i--) {
			PacketUtil.send(new ServerboundMovePlayerPacket.Pos(x, y + total * i / hops, z, false, false));
		}
	}

	@Override
	public String hudInfo() {
		return height.display();
	}
}
