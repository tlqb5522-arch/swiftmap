package com.tranquoc.swiftmap.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LightLayer;

// Sinh vật quanh mình. Danh sách lập lại mỗi 5 nhịp, vị trí thì lấy theo từng khung hình.
final class Dots {
	record Dot(Entity entity, int color, boolean named) {
		// Đồ rơi vẽ hình thoi viền trắng, để không lẫn với chấm tròn đỏ của quái vật.
		boolean item() {
			return entity instanceof ItemEntity;
		}
	}

	private static final double REACH = 256;
	private static final int LIMIT = 120;
	private static final int ITEM_LIMIT = 60;
	// Nhiều món rơi sát nhau thì chỉ chấm một cái.
	private static final double ITEM_SPACING = 1.5;
	// Rơi tận hang sâu dưới chân thì không chấm, vì không nhặt ngay được.
	private static final double ITEM_HEIGHT = 24;
	private static List<Dot> dots = List.of();

	// Sinh vật cách quá chừng này theo chiều cao: ở mặt đất thì ẩn con nằm trong hang, ở hang thì ẩn con khác tầng.
	private static final double BURIED = 8;
	private static final double OTHER_FLOOR = 24;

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
		Player me = minecraft.player;
		List<Entity> living = new ArrayList<>();
		List<Entity> dropped = new ArrayList<>();
		for (Entity entity : minecraft.level.entitiesForRendering()) {
			if (entity == me || !entity.isAlive() || entity.isInvisibleTo(me) || Math.abs(entity.getX() - me.getX()) > REACH || Math.abs(entity.getZ() - me.getZ()) > REACH) {
				continue;
			}
			if (entity instanceof LivingEntity) {
				if (entity instanceof Player || soulfellow(entity) || !outOfReach(entity, me)) {
					living.add(entity);
				}
			} else if (config.items && entity instanceof ItemEntity && Math.abs(entity.getY() - me.getY()) <= ITEM_HEIGHT) {
				dropped.add(entity);
			}
		}
		// Đông quá thì giữ những thứ gần nhất.
		Comparator<Entity> near = Comparator.comparingDouble(entity -> entity.distanceToSqr(me));
		living.sort(near);
		dropped.sort(near);
		List<Dot> found = new ArrayList<>();
		for (Entity entity : dropped) { // vẽ trước để nằm dưới sinh vật
			if (found.size() >= ITEM_LIMIT) {
				break;
			}
			if (found.stream().noneMatch(dot -> dot.entity().distanceToSqr(entity) < ITEM_SPACING * ITEM_SPACING)) {
				found.add(new Dot(entity, 0xFFFFFFFF, false));
			}
		}
		int room = found.size() + LIMIT;
		for (Entity entity : living) {
			if (found.size() >= room) {
				break;
			}
			if (soulfellow(entity)) {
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

	private static boolean soulfellow(Entity entity) {
		return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getNamespace().equals("soulfellow");
	}

	private static boolean outOfReach(Entity entity, Player me) {
		double apart = Math.abs(entity.getY() - me.getY());
		if (MapSession.onSurface()) {
			return apart > BURIED && entity.level().getBrightness(LightLayer.SKY, entity.blockPosition().above()) == 0;
		}
		return apart > OTHER_FLOOR;
	}
}
