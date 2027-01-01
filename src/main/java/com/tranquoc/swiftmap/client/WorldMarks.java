package com.tranquoc.swiftmap.client;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

// Điểm đánh dấu hiện ngay trong tầm nhìn, kèm khoảng cách. Nhìn gần vào điểm nào thì hiện tên điểm đó.
final class WorldMarks {
	private WorldMarks() {}

	static void draw(GuiGraphicsExtractor graphics) {
		Minecraft minecraft = Minecraft.getInstance();
		if (!MapConfig.current.waypointsInWorld || minecraft.player == null || minecraft.gui.screen() != null) {
			return;
		}
		String dimension = MapSession.dimension();
		float partial = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		Vec3 eye = minecraft.gameRenderer.mainCamera().position();
		Vec3 look = minecraft.player.getViewVector(partial);
		// Đích bản đồ kho báu không ghi độ cao nên đặt ngang tầm mắt.
		TreasureMaps.Target following = TreasureMaps.followed(dimension, eye.x, eye.z);
		if (following != null) {
			Vec3 target = new Vec3(following.x() + 0.5, eye.y, following.z() + 0.5);
			mark(minecraft, graphics, target, target.subtract(eye), look, following.name().getString(), true, (x, y) -> Icons.draw(graphics, Icons.TARGET, x, y, 10, 0, -1));
		}
		for (Waypoints.Waypoint point : Waypoints.all()) {
			if (!point.shown || !point.dimension.equals(dimension)) {
				continue;
			}
			Vec3 target = new Vec3(point.x + 0.5, point.y + 1.5, point.z + 0.5);
			mark(minecraft, graphics, target, target.subtract(eye), look, point.name, false, (x, y) -> Icons.draw(graphics, point, x, y, 10));
		}
	}

	private interface At {
		void draw(double x, double y);
	}

	private static void mark(Minecraft minecraft, GuiGraphicsExtractor graphics, Vec3 target, Vec3 way, Vec3 look, String name, boolean always, At at) {
		double distance = way.length();
		// Đứng ngay tại chỗ thì thôi; ở sau lưng thì phép chiếu cho kết quả lật ngược nên bỏ.
		if (distance < 4 || way.dot(look) <= distance * 0.15) {
			return;
		}
		Vec3 screen = minecraft.gameRenderer.projectPointToScreen(target);
		if (Math.abs(screen.x) > 1 || Math.abs(screen.y) > 1) {
			return;
		}
		double x = (screen.x + 1) / 2 * graphics.guiWidth();
		double y = (1 - screen.y) / 2 * graphics.guiHeight();
		at.draw(x, y);
		everyFrame();
		boolean aimed = Math.abs(x - graphics.guiWidth() / 2.0) < 24 && Math.abs(y - graphics.guiHeight() / 2.0) < 24;
		if (aimed || always || distance < 1000) {
			Component label = Component.literal((aimed ? name + " · " : "") + (int) distance + " m");
			graphics.pose().pushMatrix();
			graphics.pose().translate((float) x, (float) y + 7);
			graphics.pose().scale(aimed ? 1f : 0.75f);
			graphics.text(minecraft.font, label, -minecraft.font.width(label) / 2, 0, aimed ? 0xFFFFFFFF : 0xC0FFFFFF);
			graphics.pose().popMatrix();
		}
	}

	// Swift Tweaks có thể vẽ lại giao diện thưa hơn khung hình. Điểm dính vào cảnh vật thì phải theo kịp camera, nên xin vẽ đủ.
	private static void everyFrame() {
		if (FabricLoader.getInstance().getObjectShare().get("swifttweaks:hud_every_frame") instanceof Runnable ask) {
			ask.run();
		}
	}
}
