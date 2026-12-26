package com.tranquoc.swiftmap.client;

import com.tranquoc.swiftmap.client.mc.McDraw;
import com.tranquoc.swiftmap.client.mc.McScreen;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

// Bản đồ lớn: kéo để di chuyển, lăn chuột để phóng to thu nhỏ, chuột phải để mở bảng chọn.
final class WorldMapScreen extends McScreen {
	private static final double MIN_ZOOM = 1 / 16.0;
	private static final double MAX_ZOOM = 8;
	private static double zoom = 1;

	private double centerX;
	private double centerZ;
	private boolean placed;
	private boolean dragging;
	private final List<Button> menu = new ArrayList<>();
	private int menuX;
	private int menuY;

	WorldMapScreen() {
		super(Component.translatable("swiftmap.map"));
	}

	@Override
	protected void init() {
		if (!placed && minecraft.player != null) {
			centerX = minecraft.player.getX();
			centerZ = minecraft.player.getZ();
			placed = true;
		}
		MapSession.openBigMap();
		menu.clear();
		int width = Math.min(96, (this.width - 16) / 4);
		int x = (this.width - width * 4 - 6) / 2;
		button(x, width, "swiftmap.center", () -> {
			centerX = minecraft.player.getX();
			centerZ = minecraft.player.getZ();
		});
		button(x + width + 2, width, "swiftmap.waypoints", () -> minecraft.gui.setScreen(new WaypointListScreen(this)));
		button(x + (width + 2) * 2, width, "swiftmap.settings", () -> minecraft.gui.setScreen(new MapConfigScreen(this)));
		button(x + (width + 2) * 3, width, "gui.done", this::onClose);
	}

	private void button(int x, int width, String text, Runnable action) {
		addRenderableWidget(Button.builder(Component.translatable(text), pressed -> action.run()).bounds(x, height - 22, width, 18).build());
	}

	@Override
	protected void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		graphics.fill(0, 0, width, height, 0xFF101418);
		// Thu nhỏ tới mức một điểm ảnh chứa hơn hai khối thì dùng ảnh đã rút gọn 4 lần.
		double pixels = zoom * minecraft.getWindow().getGuiScale();
		int step = pixels >= 0.5 ? 1 : 4;
		double tile = GpuMap.SIZE * step;
		double left = centerX - width / 2.0 / zoom;
		double top = centerZ - height / 2.0 / zoom;
		int x0 = (int) Math.floor(left / tile);
		int z0 = (int) Math.floor(top / tile);
		int x1 = (int) Math.floor((left + width / zoom) / tile);
		int z1 = (int) Math.floor((top + height / zoom) / tile);
		MapSession.keepTiles(step, x0, z0, x1, z1);
		boolean smooth = pixels * step < 1.5;
		for (int z = z0; z <= z1; z++) {
			for (int x = x0; x <= x1; x++) {
				GpuMap map = MapSession.tile(step, x, z);
				if (map != null) {
					float sx = (float) screenX(x * tile);
					float sy = (float) screenY(z * tile);
					float ex = (float) screenX((x + 1) * tile);
					float ey = (float) screenY((z + 1) * tile);
					McDraw.shape(graphics, map.view(), GpuMap.edgeSampler(smooth), new float[] {sx, sy, 0, 0, sx, ey, 0, 1, ex, ey, 1, 1, ex, sy, 1, 0},
							Math.max(0, (int) sx), Math.max(0, (int) sy), Math.min(width, (int) ex + 1), Math.min(height, (int) ey + 1));
				}
			}
		}
		graphics.nextStratum();
		marks(graphics, mouseX, mouseY);
		int blockX = Mth.floor(worldX(mouseX));
		int blockZ = Mth.floor(worldZ(mouseY));
		Component text = Component.literal(blockX + ", " + blockZ);
		graphics.fill(width / 2 - 45, 3, width / 2 + 45, 16, 0x90000000);
		graphics.centeredText(font, text, width / 2, 6, 0xFFFFFFFF);
		if (!menu.isEmpty()) {
			graphics.nextStratum();
			Icons.draw(graphics, Icons.DOT, menuX, menuY, 7, 0, 0xFFFFFFFF);
		}
	}

	private void marks(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		float partial = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		if (zoom >= 0.5) {
			for (Dots.Dot dot : Dots.dots()) {
				Vec3 at = dot.entity().getPosition(partial);
				double x = screenX(at.x);
				double y = screenY(at.z);
				Icons.draw(graphics, Icons.DOT, x, y, dot.named() ? 7 : 5, 0, dot.color());
				if (dot.named()) {
					label(graphics, dot.entity().getDisplayName(), x, y - 14);
				}
			}
		}
		for (WaystonesLink.Stone stone : WaystonesLink.stones()) {
			double x = screenX(stone.pos().getX() + 0.5);
			double y = screenY(stone.pos().getZ() + 0.5);
			Icons.draw(graphics, Icons.WAYSTONE, x, y, 11, 0, -1);
			if (zoom >= 0.5 || near(x, y, mouseX, mouseY)) {
				label(graphics, Component.literal(stone.name()), x, y - 16);
			}
		}
		for (Waypoints.Waypoint point : Waypoints.all()) {
			if (point.shown && point.dimension.equals(MapSession.dimension())) {
				double x = screenX(point.x + 0.5);
				double y = screenY(point.z + 0.5);
				Icons.draw(graphics, point, x, y, 12);
				if (zoom >= 0.5 || near(x, y, mouseX, mouseY)) {
					label(graphics, Component.literal(point.name), x, y + 8);
				}
			}
		}
		if (minecraft.player != null) {
			Vec3 at = minecraft.player.getPosition(partial);
			Icons.draw(graphics, Icons.ARROW, screenX(at.x), screenY(at.z), 12, Math.toRadians(minecraft.player.getViewYRot(partial) + 180), -1);
		}
	}

	private void label(GuiGraphicsExtractor graphics, Component text, double x, double y) {
		if (x > -80 && x < width + 80 && y > -20 && y < height + 20) {
			graphics.centeredText(font, text, (int) x, (int) y, 0xFFFFFFFF);
		}
	}

	private static boolean near(double x, double y, double mouseX, double mouseY) {
		return Math.abs(x - mouseX) < 7 && Math.abs(y - mouseY) < 7;
	}

	private double screenX(double x) {
		return (x - centerX) * zoom + width / 2.0;
	}

	private double screenY(double z) {
		return (z - centerZ) * zoom + height / 2.0;
	}

	private double worldX(double x) {
		return (x - width / 2.0) / zoom + centerX;
	}

	private double worldZ(double y) {
		return (y - height / 2.0) / zoom + centerZ;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) {
			return true;
		}
		closeMenu();
		if (event.button() == RIGHT) {
			openMenu((int) event.x(), (int) event.y());
		} else {
			dragging = true;
		}
		return true;
	}

	// Số nút chuột phải lấy từ game vì 26.x không còn đánh số kiểu cũ.
	private static final int RIGHT = com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT;

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		dragging = false;
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (dragging) {
			centerX -= dx / zoom;
			centerZ -= dy / zoom;
			return true;
		}
		return super.mouseDragged(event, dx, dy);
	}

	@Override
	public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
		closeMenu();
		double fixedX = worldX(x);
		double fixedZ = worldZ(y);
		zoom = Math.clamp(zoom * Math.pow(1.25, scrollY), MIN_ZOOM, MAX_ZOOM);
		centerX = fixedX - (x - width / 2.0) / zoom;
		centerZ = fixedZ - (y - height / 2.0) / zoom;
		return true;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (SwiftMapClient.mapKey.matches(event)) {
			onClose();
			return true;
		}
		return super.keyPressed(event);
	}

	private void openMenu(int x, int y) {
		int blockX = Mth.floor(worldX(x));
		int blockZ = Mth.floor(worldZ(y));
		menuX = x;
		menuY = y;
		Waypoints.Waypoint picked = null;
		for (Waypoints.Waypoint point : Waypoints.all()) {
			if (point.shown && point.dimension.equals(MapSession.dimension()) && near(screenX(point.x + 0.5), screenY(point.z + 0.5), x, y)) {
				picked = point;
			}
		}
		boolean teleport = minecraft.player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
		if (picked != null) {
			Waypoints.Waypoint point = picked;
			item("swiftmap.edit", () -> minecraft.gui.setScreen(new WaypointEditScreen(this, point, false)));
			item("swiftmap.hide", () -> {
				point.shown = false;
				Waypoints.save();
				closeMenu();
			});
			item("swiftmap.delete", () -> {
				Waypoints.all().remove(point);
				Waypoints.save();
				closeMenu();
			});
			if (teleport) {
				item("swiftmap.teleport", () -> teleport(point.x, point.y, point.z));
			}
		} else {
			item("swiftmap.new_here", () -> withHeight(blockX, blockZ, height -> {
				Waypoints.Waypoint point = SwiftMapClient.newWaypoint(blockX, height, blockZ);
				minecraft.gui.setScreen(new WaypointEditScreen(this, point, true));
			}));
			if (teleport) {
				item("swiftmap.teleport", () -> withHeight(blockX, blockZ, height -> teleport(blockX, height, blockZ)));
			}
		}
		int left = Math.min(x + 6, width - 122);
		int top = Math.min(y + 6, height - 26 - menu.size() * 17);
		for (int i = 0; i < menu.size(); i++) {
			menu.get(i).setPosition(left, top + i * 17);
			addRenderableWidget(menu.get(i));
		}
	}

	private void item(String text, Runnable action) {
		menu.add(Button.builder(Component.translatable(text), pressed -> action.run()).size(116, 16).build());
	}

	private void closeMenu() {
		menu.forEach(this::removeWidget);
		menu.clear();
	}

	// Độ cao mặt đất do luồng bản đồ trả lời; chỗ chưa khám phá thì lấy độ cao của mình.
	private void withHeight(int x, int z, java.util.function.IntConsumer then) {
		MapSession.worker().heightAt(x, z).thenAccept(found -> minecraft.execute(() -> {
			if (minecraft.gui.screen() == this && minecraft.player != null) {
				then.accept(found == null ? minecraft.player.getBlockY() : found + 1);
			}
		}));
	}

	private void teleport(int x, int y, int z) {
		minecraft.player.connection.sendCommand("tp @s " + x + ".5 " + y + " " + z + ".5");
		onClose();
	}

	@Override
	public void removed() {
		MapSession.closeBigMap();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
