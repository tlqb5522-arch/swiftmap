package com.tranquoc.swiftmap.client;

import com.tranquoc.swiftmap.client.mc.McDraw;
import com.tranquoc.swiftmap.client.mc.McScreen;
import com.tranquoc.swiftmap.core.Layer;
import com.tranquoc.swiftmap.core.MapWorker;
import com.tranquoc.swiftmap.core.Structures;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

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
	private Button build;
	private boolean building;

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
		StructureMarks.search(MapSession.viewDimension(), Mth.floor(centerX), Mth.floor(centerZ));
		menu.clear();
		int width = Math.min(96, (this.width - 14) / 6);
		int x = (this.width - width * 6 - 10) / 2;
		ResourceKey<Level> dimension = MapSession.viewDimension();
		List<Integer> layers = MapSession.layers(dimension);
		button(x, width, Component.translatable("swiftmap.center"), this::goToMe);
		button(x + width + 2, width, dimensionName(dimension), this::nextDimension);
		button(x + (width + 2) * 2, width, layerName(MapSession.viewLayer()), () -> {
			MapSession.show(dimension, layers.get((layers.indexOf(MapSession.viewLayer()) + 1) % layers.size()));
			rebuildWidgets();
		}).active = layers.size() > 1;
		button(x + (width + 2) * 3, width, Component.translatable("swiftmap.waypoints"), () -> minecraft.gui.setScreen(new WaypointListScreen(this)));
		button(x + (width + 2) * 4, width, Component.translatable("swiftmap.settings"), () -> minecraft.gui.setScreen(new MapConfigScreen(this)));
		button(x + (width + 2) * 5, width, CommonComponents.GUI_DONE, this::onClose);
		if (CubeScreen.allowed()) {
			addRenderableWidget(Button.builder(Component.translatable("swiftmap.cube"), pressed -> openCube(Mth.floor(centerX), Mth.floor(centerZ)))
					.bounds(4, 3, 70, 18).tooltip(Tooltip.create(Component.translatable("swiftmap.cube.hint"))).build());
		}
		build = null;
		if (MapSession.canBuild()) {
			build = addRenderableWidget(Button.builder(Component.empty(), pressed -> {
				if (MapSession.worker().progress() != null) {
					MapSession.stopBuilding();
				} else {
					MapSession.build(Mth.floor(centerX), Mth.floor(centerZ));
				}
			}).bounds(this.width - 134, 3, 130, 18).tooltip(Tooltip.create(Component.translatable("swiftmap.build.hint"))).build());
			nameBuild();
		}
	}

	private Button button(int x, int width, Component text, Runnable action) {
		return addRenderableWidget(Button.builder(text, pressed -> action.run()).bounds(x, height - 22, width, 18).build());
	}

	// Nút dựng bản đồ ghi luôn tiến độ. Xong thì vẽ lại, vì ảnh thu nhỏ không tự cập nhật từng chunk.
	private void nameBuild() {
		MapWorker.Progress progress = MapSession.worker().progress();
		if (progress != null) {
			build.setMessage(progress.total() == 0 ? Component.translatable("swiftmap.build.listing")
					: Component.translatable("swiftmap.build.stop", (int) (progress.done() * 100L / progress.total())));
			if (minecraft.player != null && ++refresh >= 100) {
				refresh = 0;
				if (shownStep == 4) {
					MapSession.refreshBigMap();
				}
			}
		} else {
			build.setMessage(Component.translatable("swiftmap.build"));
			if (building) {
				MapSession.refreshBigMap();
				StructureMarks.search(MapSession.viewDimension(), Mth.floor(centerX), Mth.floor(centerZ));
			}
		}
		building = progress != null;
	}

	// Xem 3D quanh một chỗ; quay lại thì bản đồ phẳng đứng đúng chỗ vừa xem.
	private void openCube(int x, int z) {
		ResourceKey<Level> dimension = MapSession.viewDimension();
		int layer = MapSession.viewLayer();
		minecraft.gui.setScreen(new CubeScreen(dimension, layer, x, z, (toX, toZ) -> {
			centerX = toX;
			centerZ = toZ;
			MapSession.show(dimension, layer);
			minecraft.gui.setScreen(this);
		}));
	}

	private int refresh;
	private int shownStep = 1;

	@Override
	public void tick() {
		if (build != null) {
			nameBuild();
		}
	}

	private void goToMe() {
		if (!MapSession.viewingHere()) {
			MapSession.show(minecraft.level.dimension(), MapSession.liveLayer());
			rebuildWidgets();
		}
		centerX = minecraft.player.getX();
		centerZ = minecraft.player.getZ();
	}

	private void nextDimension() {
		List<ResourceKey<Level>> all = new ArrayList<>(minecraft.getConnection().levels());
		all.sort(Comparator.comparingInt(WorldMapScreen::order).thenComparing(key -> key.identifier().toString()));
		ResourceKey<Level> from = MapSession.viewDimension();
		ResourceKey<Level> to = all.get((all.indexOf(from) + 1) % all.size());
		// Nether đi 1 khối bằng 8 khối ngoài: giữ tâm ở chỗ tương ứng.
		double scale = scale(from) / scale(to);
		centerX = to == Level.END ? 0 : centerX * scale;
		centerZ = to == Level.END ? 0 : centerZ * scale;
		MapSession.show(to, to.equals(minecraft.level.dimension()) ? MapSession.liveLayer() : MapSession.layers(to).getFirst());
		rebuildWidgets();
	}

	private static int order(ResourceKey<Level> dimension) {
		return dimension == Level.OVERWORLD ? 0 : dimension == Level.NETHER ? 1 : dimension == Level.END ? 2 : 3;
	}

	private static double scale(ResourceKey<Level> dimension) {
		return dimension == Level.NETHER ? 8 : 1;
	}

	private static Component dimensionName(ResourceKey<Level> dimension) {
		if (order(dimension) < 3) {
			return Component.translatable("swiftmap.dimension." + dimension.identifier().getPath());
		}
		String name = dimension.identifier().getPath().replace('_', ' ').replace('/', ' ');
		return Component.translatableWithFallback(dimension.identifier().toLanguageKey("dimension"), Character.toUpperCase(name.charAt(0)) + name.substring(1));
	}

	private static Component layerName(int layer) {
		return layer == MapSession.SURFACE ? Component.translatable("swiftmap.surface")
				: Component.translatable("swiftmap.layer", layer * Layer.HEIGHT, (layer + 1) * Layer.HEIGHT - 1);
	}

	@Override
	protected void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		graphics.fill(0, 0, width, height, 0xFF101418);
		// Thu nhỏ tới mức một điểm ảnh chứa hơn hai khối thì dùng ảnh đã rút gọn 4 lần.
		double pixels = zoom * minecraft.getWindow().getGuiScale();
		int step = pixels >= 0.5 ? 1 : 4;
		shownStep = step;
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
		if (menu.isEmpty() && !dragging && !overButton(mouseX, mouseY)) {
			hint(graphics, mouseX, mouseY, blockX, blockZ);
		}
		if (!menu.isEmpty()) {
			graphics.nextStratum();
			Icons.draw(graphics, Icons.DOT, menuX, menuY, 7, 0, 0xFFFFFFFF);
		}
	}

	private boolean overButton(int mouseX, int mouseY) {
		return children().stream().anyMatch(widget -> widget.isMouseOver(mouseX, mouseY));
	}

	// Bảng nhỏ cạnh con trỏ: tên xe mỏ hoặc công trình đang trỏ, tên quần xã hoặc tên hang, và Y nếu đang xem một tầng.
	private void hint(GuiGraphicsExtractor graphics, int mouseX, int mouseY, int blockX, int blockZ) {
		List<Component> lines = new ArrayList<>(3);
		if (pointedTarget != null) {
			lines.add(pointedTarget.name());
		} else if (pointedCart != null) {
			lines.add(Component.translatable("swiftmap.cart", pointedCart.pos().getY()));
		} else if (pointed != null) {
			lines.add(StructureMarks.look(pointed.id()).name());
		}
		lines.addAll(Biomes.at(MapSession.viewDimension(), blockX, blockZ));
		if (lines.isEmpty()) {
			return;
		}
		int wide = lines.stream().mapToInt(font::width).max().orElse(0) + 6;
		int tall = lines.size() * 10 + 3;
		int x = mouseX + 10 + wide > width ? mouseX - 6 - wide : mouseX + 10;
		int y = Math.min(mouseY + 8, height - 26 - tall);
		graphics.nextStratum();
		graphics.fill(x, y, x + wide, y + tall, 0xD0101418);
		for (int i = 0; i < lines.size(); i++) {
			graphics.text(font, lines.get(i), x + 3, y + 2 + i * 10, (pointedTarget != null || pointedCart != null || pointed != null) && i == 0 ? 0xFFFFD24A : 0xFFFFFFFF);
		}
	}

	private Structures.@Nullable Found pointed;
	private Carts.@Nullable Cart pointedCart;
	private TreasureMaps.@Nullable Target pointedTarget;

	// Thu nhỏ thì bớt công trình vụn trước, và bỏ cái nằm chồng lên cái đã vẽ.
	private void structures(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		pointed = null;
		List<double[]> drawn = new ArrayList<>();
		for (int pass = 0; pass < 2; pass++) {
			if (zoom < (pass == 0 ? 0.12 : 0.6)) {
				break;
			}
			for (Structures.Found place : StructureMarks.shown(MapSession.viewDimension())) {
				double x = screenX(place.x());
				double y = screenY(place.z());
				if (x < -10 || y < -10 || x > width + 10 || y > height + 10 || StructureMarks.hidden(place)) {
					continue;
				}
				StructureMarks.Look look = StructureMarks.look(place.id());
				if (look.common() != (pass == 1) || drawn.stream().anyMatch(at -> Math.abs(at[0] - x) < 9 && Math.abs(at[1] - y) < 9)) {
					continue;
				}
				drawn.add(new double[] {x, y});
				StructureMarks.draw(graphics, look, x, y, zoom >= 0.6);
				if (pointed == null && near(x, y, mouseX, mouseY)) {
					pointed = place;
				}
			}
		}
	}

	private void marks(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		structures(graphics, mouseX, mouseY);
		graphics.nextStratum();
		float partial = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		boolean here = MapSession.viewingHere();
		String dimension = MapSession.viewDimension().identifier().toString();
		if (here && zoom >= 0.5) {
			for (Dots.Dot dot : Dots.dots()) {
				Vec3 at = dot.entity().getPosition(partial);
				double x = screenX(at.x);
				double y = screenY(at.z);
				Icons.draw(graphics, dot, x, y, dot.color());
				if (dot.named()) {
					label(graphics, dot.entity().getDisplayName(), x, y - 14);
				}
			}
		}
		for (GlobalPos home : CompanionLink.homes()) {
			if (home.dimension().equals(MapSession.viewDimension())) {
				double x = screenX(home.pos().getX() + 0.5);
				double y = screenY(home.pos().getZ() + 0.5);
				Icons.draw(graphics, Icons.HOME, x, y, 12, 0, -1);
				if (near(x, y, mouseX, mouseY)) {
					label(graphics, Component.translatable("swiftmap.home"), x, y - 16);
				}
			}
		}
		for (WaystonesLink.Stone stone : WaystonesLink.stones(dimension)) {
			double x = screenX(stone.pos().getX() + 0.5);
			double y = screenY(stone.pos().getZ() + 0.5);
			Icons.draw(graphics, Icons.WAYSTONE, x, y, 11, 0, -1);
			if (zoom >= 0.5 || near(x, y, mouseX, mouseY)) {
				label(graphics, Component.literal(stone.name()), x, y - 16);
			}
		}
		for (WaystonesLink.Stone stone : WaystonesLink.unseen(dimension)) {
			double x = screenX(stone.pos().getX() + 0.5);
			double y = screenY(stone.pos().getZ() + 0.5);
			Icons.draw(graphics, Icons.WAYSTONE, x, y, 11, 0, Icons.UNSEEN);
			if (near(x, y, mouseX, mouseY)) {
				label(graphics, Component.translatable("swiftmap.unseen_waystone"), x, y - 16);
			}
		}
		for (Meteors.Crater crater : Meteors.in(dimension)) {
			double x = screenX(crater.x + 0.5);
			double y = screenY(crater.z + 0.5);
			Icons.draw(graphics, Icons.METEOR, x, y, 14, 0, -1);
			if (near(x, y, mouseX, mouseY)) {
				label(graphics, Component.translatable("swiftmap.meteor"), x, y - 18);
			}
		}
		pointedTarget = null;
		for (TreasureMaps.Target target : TreasureMaps.in(dimension)) {
			double x = screenX(target.x() + 0.5);
			double y = screenY(target.z() + 0.5);
			Icons.draw(graphics, Icons.TARGET, x, y, 13, 0, -1);
			if (near(x, y, mouseX, mouseY)) {
				pointedTarget = target;
			}
		}
		pointedCart = null;
		Vec3 me = minecraft.player == null ? Vec3.ZERO : minecraft.player.position();
		for (Carts.Cart cart : Carts.in(dimension, me.x, me.y, me.z)) {
			double x = screenX(cart.pos().getX() + 0.5);
			double y = screenY(cart.pos().getZ() + 0.5);
			Icons.cart(graphics, x, y, 12, here ? cart.pos().getY() - me.y : 0);
			if (pointedCart == null && near(x, y, mouseX, mouseY)) {
				pointedCart = cart;
			}
		}
		for (Waypoints.Waypoint point : Waypoints.all()) {
			if (point.shown && point.dimension.equals(dimension)) {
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
			// Đang xem Nether hay thế giới thường mà mình ở bên kia: chấm mờ chỗ tương ứng.
			double scale = scale(minecraft.level.dimension()) / scale(MapSession.viewDimension());
			if (here || order(minecraft.level.dimension()) < 2 && order(MapSession.viewDimension()) < 2) {
				Icons.draw(graphics, Icons.ARROW, screenX(at.x * scale), screenY(at.z * scale), 12, Math.toRadians(minecraft.player.getViewYRot(partial) + 180), here ? -1 : 0x90FFFFFF);
			}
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
		Meteors.Crater crater = null;
		for (Meteors.Crater one : Meteors.in(MapSession.viewDimension().identifier().toString())) {
			if (near(screenX(one.x + 0.5), screenY(one.z + 0.5), x, y)) {
				crater = one;
			}
		}
		TreasureMaps.Target target = TreasureMaps.in(MapSession.viewDimension().identifier().toString()).stream()
				.filter(one -> near(screenX(one.x() + 0.5), screenY(one.z() + 0.5), x, y)).findFirst().orElse(null);
		Vec3 me = minecraft.player.position();
		Carts.Cart cart = Carts.in(MapSession.viewDimension().identifier().toString(), me.x, me.y, me.z).stream()
				.filter(one -> target == null && near(screenX(one.pos().getX() + 0.5), screenY(one.pos().getZ() + 0.5), x, y)).findFirst().orElse(null);
		Meteors.Crater meteor = target != null || cart != null ? null : crater;
		Structures.Found place = target != null || cart != null || meteor != null ? null : pointed;
		int blockX = target != null ? target.x() : cart != null ? cart.pos().getX() : meteor != null ? meteor.x : place != null ? place.x() : Mth.floor(worldX(x));
		int blockZ = target != null ? target.z() : cart != null ? cart.pos().getZ() : meteor != null ? meteor.z : place != null ? place.z() : Mth.floor(worldZ(y));
		menuX = x;
		menuY = y;
		Waypoints.Waypoint picked = null;
		for (Waypoints.Waypoint point : Waypoints.all()) {
			if (point.shown && point.dimension.equals(MapSession.viewDimension().identifier().toString()) && near(screenX(point.x + 0.5), screenY(point.z + 0.5), x, y)) {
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
			item("swiftmap.new_here", () -> withHeight(cart, blockX, blockZ, height -> {
				Waypoints.Waypoint point = SwiftMapClient.newWaypoint(blockX, height, blockZ);
				point.dimension = MapSession.viewDimension().identifier().toString();
				if (target != null) {
					point.name = target.name().getString();
				} else if (place != null) {
					point.name = StructureMarks.look(place.id()).name().getString();
				} else if (cart != null) {
					point.name = Component.translatable("entity.minecraft.chest_minecart").getString();
				} else if (meteor != null) {
					point.name = Component.translatable("swiftmap.meteor").getString();
				}
				minecraft.gui.setScreen(new WaypointEditScreen(this, point, true));
			}));
			if (CubeScreen.allowed()) {
				item("swiftmap.cube.here", () -> openCube(blockX, blockZ));
			}
			if (meteor != null) {
				item("swiftmap.meteor.remove", () -> {
					Meteors.remove(meteor);
					closeMenu();
				});
			}
			if (teleport) {
				item("swiftmap.teleport", () -> withHeight(cart, blockX, blockZ, height -> teleport(blockX, height, blockZ)));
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
	private void withHeight(Carts.@Nullable Cart cart, int x, int z, java.util.function.IntConsumer then) {
		if (cart != null) {
			then.accept(cart.pos().getY());
			return;
		}
		MapSession.worker().heightAt(x, z).thenAccept(found -> minecraft.execute(() -> {
			if (minecraft.gui.screen() == this && minecraft.player != null) {
				then.accept(found == null ? minecraft.player.getBlockY() : found + 1);
			}
		}));
	}

	private void teleport(int x, int y, int z) {
		minecraft.player.connection.sendCommand((MapSession.viewingHere() ? "" : "execute in " + MapSession.viewDimension().identifier() + " run ") + "tp @s " + x + ".5 " + y + " " + z + ".5");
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
