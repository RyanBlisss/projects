package dev.redline.util;

import net.minecraft.client.player.LocalPlayer;

/**
 * When an attack module may hit, for critical hits (vanilla crits while falling):
 * <ul>
 *   <li>{@code Off}: any time.</li>
 *   <li>{@code WhenAirborne}: on the ground, or in the air once you're falling — never on the way up, where a
 *   hit would be a plain one (it waits for the fall instead).</li>
 *   <li>{@code Only}: only while falling (no ground hits at all).</li>
 * </ul>
 */
public enum CritTiming {
	Off, WhenAirborne, Only;

	public static final String DESCRIPTION =
		"Off: any time. WhenAirborne: on the ground, or in the air only once falling (waits on the way up). Only: only while falling";

	public boolean allows(LocalPlayer player) {
		boolean falling = !player.onGround() && player.getDeltaMovement().y < 0 && player.fallDistance > 0;
		return switch (this) {
			case Off -> true;
			case WhenAirborne -> player.onGround() || falling;
			case Only -> falling;
		};
	}
}
