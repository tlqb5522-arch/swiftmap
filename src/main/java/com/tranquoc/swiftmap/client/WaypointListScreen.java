package com.tranquoc.swiftmap.client;

import com.tranquoc.swiftmap.client.mc.McScreen;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

// Danh sách điểm đánh dấu của thế giới, chia trang.
final class WaypointListScreen extends McScreen {
	private static final int ROW = 22;
	private final Screen parent;
	private int page;
	private Component notice = Component.empty();

	WaypointListScreen(Screen parent) {
		super(Component.translatable("swiftmap.waypoints"));
		this.parent = parent;
	}

	private int rows() {
		return Math.max(1, (height - 64) / ROW);
	}

	@Override
	protected void init() {
		List<Waypoints.Waypoint> all = Waypoints.all();
		int pages = Math.max(1, (all.size() + rows() - 1) / rows());
		page = Math.clamp(page, 0, pages - 1);
		int full = Math.min(320, width - 16);
		int left = (width - full) / 2;
		for (int i = 0; i < rows() && page * rows() + i < all.size(); i++) {
			Waypoints.Waypoint point = all.get(page * rows() + i);
			int y = 28 + i * ROW;
			addRenderableWidget(Button.builder(Component.literal(point.name), pressed -> minecraft.gui.setScreen(new WaypointEditScreen(this, point, false)))
					.bounds(left + 16, y, full - 136, 20).build());
			addRenderableWidget(Button.builder(shown(point), pressed -> {
				point.shown = !point.shown;
				Waypoints.save();
				pressed.setMessage(shown(point));
			}).bounds(left + full - 118, y, 58, 20).build());
			addRenderableWidget(Button.builder(Component.translatable("swiftmap.delete"), pressed -> {
				Waypoints.all().remove(point);
				Waypoints.save();
				rebuildWidgets();
			}).bounds(left + full - 58, y, 58, 20).build());
		}
		Button back = addRenderableWidget(Button.builder(Component.literal("<"), pressed -> turn(-1)).bounds(left, height - 26, 20, 20).build());
		back.active = page > 0;
		Button next = addRenderableWidget(Button.builder(Component.literal(">"), pressed -> turn(1)).bounds(left + full - 20, height - 26, 20, 20).build());
		next.active = page < pages - 1;
		Path xaero = MapSession.worldFolder() == null ? null
				: XaeroPoints.folder(minecraft.gameDirectory.toPath(), MapSession.worldId(minecraft), minecraft.getSingleplayerServer() == null);
		if (xaero != null) {
			addRenderableWidget(Button.builder(Component.translatable("swiftmap.xaero"), pressed -> {
				notice = Component.translatable("swiftmap.xaero.done", Waypoints.addNew(XaeroPoints.read(xaero)));
				rebuildWidgets();
			}).bounds(left + full - 90, 5, 90, 18).build());
		}
		addRenderableWidget(Button.builder(Component.translatable("swiftmap.new"), pressed -> {
			if (minecraft.player != null) {
				minecraft.gui.setScreen(new WaypointEditScreen(this, SwiftMapClient.newWaypoint(minecraft.player.blockPosition()), true));
			}
		}).bounds(width / 2 - 102, height - 26, 100, 20).build());
		addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, pressed -> onClose()).bounds(width / 2 + 2, height - 26, 100, 20).build());
	}

	private void turn(int by) {
		page += by;
		rebuildWidgets();
	}

	private static Component shown(Waypoints.Waypoint point) {
		return Component.translatable(point.shown ? "swiftmap.shown" : "swiftmap.hidden");
	}

	@Override
	protected void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		graphics.text(font, title.copy().append(notice.getString().isEmpty() ? "" : "  ").append(notice), (width - Math.min(320, width - 16)) / 2, 10, 0xFFFFFFFF);
		List<Waypoints.Waypoint> all = Waypoints.all();
		if (all.isEmpty()) {
			graphics.centeredText(font, Component.translatable("swiftmap.empty"), width / 2, height / 2 - 4, 0xFFAAAAAA);
		}
		int left = (width - Math.min(320, width - 16)) / 2;
		for (int i = 0; i < rows() && page * rows() + i < all.size(); i++) {
			Icons.draw(graphics, all.get(page * rows() + i), left + 7, 38 + i * ROW, 12);
		}
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(parent);
	}
}
