package dev.redline.util;

import dev.redline.module.combat.AntiBot;
import dev.redline.setting.BoolSetting;
import dev.redline.setting.Setting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The shared "who can be targeted" settings for combat modules. Create via {@code Module.targets(...)}
 * so the settings are registered on the module.
 */
public final class Targets {
	public final BoolSetting players;
	public final BoolSetting hostiles;
	public final BoolSetting passives;
	public final BoolSetting invisibles;
	public final BoolSetting teammates;

	public Targets(boolean players, boolean hostiles, boolean passives) {
		this.players = new BoolSetting("Players", "Target players", players);
		this.hostiles = new BoolSetting("Hostiles", "Target hostile mobs", hostiles);
		this.passives = new BoolSetting("Passives", "Target animals, villagers and other non-hostile mobs", passives);
		this.invisibles = new BoolSetting("Invisibles", "Target invisible entities", false);
		this.teammates = new BoolSetting("Teammates", "Target players on your scoreboard team", false);
	}

	public List<Setting<?>> settings() {
		return List.of(players, hostiles, passives, invisibles, teammates);
	}

	public boolean accepts(LocalPlayer player, Entity entity) {
		if (!(entity instanceof LivingEntity living) || entity == player || !living.isAlive() || entity instanceof ArmorStand) {
			return false;
		}
		if (entity.isInvisible() && !invisibles.isOn()) {
			return false;
		}
		if (entity instanceof Player) {
			return players.isOn() && (teammates.isOn() || !player.isAlliedTo(entity)) && !AntiBot.isBot(entity);
		}
		return entity instanceof Enemy ? hostiles.isOn() : passives.isOn();
	}

	/** Accepted entities whose hitbox is within {@code range} of the eyes, nearest first. */
	public List<LivingEntity> inRange(LocalPlayer player, double range) {
		Vec3 eye = player.getEyePosition();
		double rangeSq = range * range;
		List<LivingEntity> found = new ArrayList<>();
		for (Entity entity : Minecraft.getInstance().level.entitiesForRendering()) {
			if (accepts(player, entity) && entity.getBoundingBox().distanceToSqr(eye) <= rangeSq) {
				found.add((LivingEntity) entity);
			}
		}
		found.sort(Comparator.comparingDouble(e -> e.getBoundingBox().distanceToSqr(eye)));
		return found;
	}
}
