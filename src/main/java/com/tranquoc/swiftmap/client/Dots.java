package com.tranquoc.swiftmap.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

// Sinh vật quanh mình. Danh sách lập lại mỗi 5 nhịp, vị trí thì lấy theo từng khung hình.
final class Dots {
	record Dot(Entity entity, int color, boolean named) {
		// Đồ rơi vẽ hình thoi viền trắng, để không lẫn với chấm tròn đỏ của quái vật.
		boolean item() {
			return entity instanceof ItemEntity;
		}
	}

	private static final int LIMIT = 120;
	private static final int ITEM_LIMIT = 60;
	// Nhiều món rơi sát nhau thì chỉ chấm một cái.
	private static final double ITEM_SPACING = 1.5;
	// Rơi tận hang sâu dưới chân thì không chấm, vì không nhặt ngay được.
	private static final double ITEM_HEIGHT = 24;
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
		List<Dot> items = new ArrayList<>();
		for (Entity entity : minecraft.level.entitiesForRendering()) {
			if (found.size() >= LIMIT) {
				break;
			}
			if (config.items && entity instanceof ItemEntity && items.size() < ITEM_LIMIT && entity.isAlive() && !entity.isInvisible()
					&& Math.abs(entity.getY() - minecraft.player.getY()) <= ITEM_HEIGHT
					&& items.stream().noneMatch(dot -> dot.entity().distanceToSqr(entity) < ITEM_SPACING * ITEM_SPACING)) {
				items.add(new Dot(entity, 0xFFFFFFFF, false));
				continue;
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
		found.addAll(0, items); // vẽ trước để nằm dưới sinh vật
		dots = found;
	}
}
