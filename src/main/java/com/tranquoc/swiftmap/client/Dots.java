package com.tranquoc.swiftmap.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

// Sinh vật quanh mình. Danh sách lập lại mỗi 5 nhịp, vị trí thì lấy theo từng khung hình.
final class Dots {
	record Dot(Entity entity, int color, boolean named) {}

	private static final int LIMIT = 120;
	private static List<Dot> dots = List.of();

	private Dots() {}

	static List<Dot> dots() {
		return dots;
	}

	static void refresh(Minecraft minecraft) {
		MapConfig config = MapConfig.current;
		if (minecraft.level == null || minecraft.player == null) {
			dots = List.of();
			return;
		}
		List<Dot> found = new ArrayList<>();
		double reach = 256;
		for (Entity entity : minecraft.level.entitiesForRendering()) {
			if (found.size() >= LIMIT) {
				break;
			}
			if (entity == minecraft.player || !(entity instanceof LivingEntity) || !entity.isAlive() || entity.isInvisibleTo(minecraft.player)
					|| Math.abs(entity.getX() - minecraft.player.getX()) > reach || Math.abs(entity.getZ() - minecraft.player.getZ()) > reach) {
				continue;
			}
			if (BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getNamespace().equals("soulfellow")) {
				if (config.companions) {
					found.add(new Dot(entity, 0xFFFFD24A, true));
				}
			} else if (entity instanceof Player) {
				if (config.players) {
					found.add(new Dot(entity, 0xFFFFFFFF, true));
				}
			} else if (entity instanceof Enemy) {
				if (config.hostiles) {
					found.add(new Dot(entity, 0xFFFF4040, false));
				}
			} else if (config.animals) {
				found.add(new Dot(entity, entity instanceof Animal ? 0xFF6BE36B : 0xFF7FC8FF, false));
			}
		}
		dots = found;
	}
}
