package com.tranquoc.swiftmap.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.tranquoc.swiftmap.client.mc.McScreen;
import com.tranquoc.swiftmap.core.Layer;
import com.tranquoc.swiftmap.core.cube.CubeView;
import com.tranquoc.swiftmap.core.cube.CubeVolume;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

// Xem chỗ đã khám phá ở dạng 3D, có thanh kéo bên phải để cắt từng lát theo Y. Dưới lát cắt giữ nguyên đá đặc nên thấy quặng và hang.
final class CubeScreen extends McScreen {
	interface Back {
		void open(double x, double z);
	}

	private static final double NEAREST = 14;
	private static final int TOP = 30;
	private static final int BOTTOM = 34;
	private static double yaw = Math.toRadians(28);
	private static double pitch = Math.toRadians(48);
	private static double distance = 190;

	private final ResourceKey<Level> dimension;
	private final Back back;
	private final CubeLoader loader;
	private @Nullable CubeRenderer renderer;
	private double x;
	private double y;
	private double z;
	private boolean settled;
	// Integer.MAX_VALUE = không cắt.
	private int cut;
	private boolean changed = true;
	private boolean added;
	private long lastAdded;
	private long lastFrame;
	private final long opened = System.currentTimeMillis();
	private @Nullable CubeView view;
	private CubeView.@Nullable Hit pointed;

	private int dragging = -1;
	private boolean moved;
	private boolean sliding;
	private final boolean[] held = new boolean[4];
	private final List<Button> menu = new ArrayList<>();

	CubeScreen(ResourceKey<Level> dimension, int layer, int blockX, int blockZ, Back back) {
		super(Component.translatable("swiftmap.cube"));
		this.dimension = dimension;
		this.back = back;
		this.loader = new CubeLoader(dimension, blockX, blockZ, MapConfig.current.cubeRadius);
		this.x = blockX + 0.5;
		this.z = blockZ + 0.5;
		this.cut = layer == MapSession.SURFACE ? Integer.MAX_VALUE : (layer + 1) * Layer.HEIGHT - 1;
		this.y = 64;
	}

	// Nhìn xuyên lòng đất trên máy chủ của người khác thì phải có quyền quản trị; chơi đơn thì thoải mái.
	static boolean allowed() {
		Minecraft minecraft = Minecraft.getInstance();
		ResourceKey<Level> dimension = MapSession.viewDimension();
		return dimension != null && (MapSession.saved(dimension) != null
				|| MapSession.viewingHere() && minecraft.player != null && minecraft.player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER));
	}

	@Override
	protected void init() {
		menu.clear();
		int count = 5;
		int wide = Math.min(110, (width - 8 - (count - 1) * 2) / count);
		int left = (width - wide * count - (count - 1) * 2) / 2;
		button(left, wide, Component.translatable("swiftmap.center"), this::goToMe).active = here();
		button(left + (wide + 2), wide, Component.translatable("swiftmap.cube.ores", MapConfig.current.cubeOres ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF), () -> {
			MapConfig.current.cubeOres = !MapConfig.current.cubeOres;
			MapConfig.save();
			changed = true;
			rebuildWidgets();
		});
		button(left + (wide + 2) * 2, wide, Component.translatable("swiftmap.cube.radius", MapConfig.current.cubeRadius * 32 + 16), () -> {
			MapConfig.current.cubeRadius = MapConfig.step(MapConfig.CUBE_RADII, MapConfig.current.cubeRadius, 1, true);
			MapConfig.save();
			rebuildWidgets();
		});
		button(left + (wide + 2) * 3, wide, Component.translatable("swiftmap.cube.flat"), () -> back.open(x, z));
		button(left + (wide + 2) * 4, wide, CommonComponents.GUI_DONE, this::onClose);
		int realWidth = minecraft.getWindow().getWidth();
		int realHeight = minecraft.getWindow().getHeight();
		if (renderer == null || !renderer.fits(realWidth, realHeight)) {
			closeRenderer();
			renderer = new CubeRenderer(realWidth, realHeight);
			changed = true;
		}
	}

	private Button button(int left, int wide, Component text, Runnable action) {
		return addRenderableWidget(Button.builder(text, pressed -> action.run()).bounds(left, height - 22, wide, 18).build());
	}

	private boolean here() {
		return minecraft.level != null && minecraft.level.dimension().equals(dimension);
	}

	private void goToMe() {
		if (minecraft.player != null) {
			x = minecraft.player.getX();
			z = minecraft.player.getZ();
			settled = false;
			changed = true;
		}
	}

	// ---- Vẽ ----

	@Override
	protected void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		graphics.fillGradient(0, 0, width, height, 0xFF1C2634, 0xFF0C0F14);
		long now = System.nanoTime();
		double seconds = lastFrame == 0 ? 0 : Math.min(0.1, (now - lastFrame) / 1e9);
		lastFrame = now;
		walk(seconds);
		changed |= loader.center(Mth.floor(x), Mth.floor(z), MapConfig.current.cubeRadius);
		added |= loader.tick();
		// Chunk mới tới dồn dập thì gom lại, mỗi giây vẽ thêm vài lần là đủ.
		if (added && now - lastAdded > 200_000_000L) {
			added = false;
			lastAdded = now;
			changed = true;
		}
		follow(seconds);
		if (view == null || changed) {
			view = new CubeView(loader.volume(), cut, MapConfig.current.cubeOres, x, y, z, yaw, pitch, distance);
		}
		renderer.update(view, changed);
		changed = false;
		renderer.draw(graphics, width, height);
		graphics.nextStratum();
		marks(graphics, mouseX, mouseY);
		slider(graphics);
		north(graphics);
		labels(graphics, mouseX, mouseY);
	}

	private void walk(double seconds) {
		double side = (held[3] ? 1 : 0) - (held[2] ? 1 : 0);
		double ahead = (held[0] ? 1 : 0) - (held[1] ? 1 : 0);
		if (side != 0 || ahead != 0) {
			double speed = Math.max(12, distance * 0.7) * seconds;
			move(side * speed, ahead * speed);
		}
	}

	private void move(double side, double ahead) {
		x += Math.cos(yaw) * side + Math.sin(yaw) * ahead;
		z += Math.sin(yaw) * side - Math.cos(yaw) * ahead;
		changed = true;
	}

	// Điểm nhìn bám theo mặt đất, hoặc lát cắt nếu lát cắt thấp hơn.
	private void follow(double seconds) {
		Integer ground = loader.volume().ground(Mth.floor(x), Mth.floor(z));
		if (ground == null) {
			return;
		}
		double to = Math.min(ground, cut) + 1;
		if (!settled) {
			settled = true;
			y = to;
			changed = true;
		} else if (Math.abs(to - y) > 0.05) {
			y += (to - y) * Math.min(1, seconds * 8);
			changed = true;
		}
	}

	private void marks(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		CubeVolume volume = loader.volume();
		for (Waypoints.Waypoint point : Waypoints.all()) {
			if (point.shown && point.dimension.equals(dimension.identifier().toString()) && point.x >> 4 >= volume.chunkX && point.z >> 4 >= volume.chunkZ
					&& point.x >> 4 < volume.chunkX + volume.size && point.z >> 4 < volume.chunkZ + volume.size) {
				double[] at = view.project(point.x + 0.5, point.y + 0.5, point.z + 0.5, width, height);
				if (at != null) {
					Icons.draw(graphics, point, at[0], at[1], 12);
					if (Math.abs(at[0] - mouseX) < 8 && Math.abs(at[1] - mouseY) < 8) {
						graphics.centeredText(font, Component.literal(point.name + "  Y " + point.y), (int) at[0], (int) at[1] + 8, 0xFFFFFFFF);
					}
				}
			}
		}
		if (here() && minecraft.player != null) {
			float partial = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
			Vec3 me = minecraft.player.getPosition(partial);
			double[] at = view.project(me.x, me.y + 1, me.z, width, height);
			if (at != null) {
				Icons.draw(graphics, Icons.ARROW, at[0], at[1], 13, Math.toRadians(minecraft.player.getViewYRot(partial) + 180) - yaw, -1);
			}
		}
	}

	private int lowest() {
		return loader.volume().minY;
	}

	private int highest() {
		return Math.max(loader.volume().top(), lowest() + 1);
	}

	private int shownCut() {
		return Math.clamp(cut, lowest(), highest());
	}

	private int sliderY(int level) {
		return height - BOTTOM - (int) Math.round((double) (level - lowest()) / (highest() - lowest()) * (height - BOTTOM - TOP));
	}

	private void slider(GuiGraphicsExtractor graphics) {
		int left = width - 14;
		int at = sliderY(shownCut());
		graphics.fill(left - 1, TOP - 1, left + 7, height - BOTTOM + 1, 0xC0000000);
		graphics.fill(left, TOP, left + 6, at, 0xFF303844);
		graphics.fill(left, at, left + 6, height - BOTTOM, 0xFF6E7F93);
		for (int level = Math.ceilDiv(lowest(), 64) * 64; level <= highest(); level += 64) {
			int line = sliderY(level);
			graphics.fill(left - 4, line, left - 1, line + 1, 0xC0FFFFFF);
			if (Math.abs(line - at) > 9) {
				String text = Integer.toString(level);
				graphics.text(font, text, left - 6 - font.width(text), line - 4, 0xB0FFFFFF);
			}
		}
		graphics.fill(left - 3, at - 2, left + 9, at + 2, 0xFFFFFFFF);
		Component text = Component.translatable("swiftmap.height", shownCut());
		int wide = font.width(text);
		graphics.fill(left - 10 - wide, at - 6, left - 5, at + 6, 0xE0101418);
		graphics.text(font, text, left - 7 - wide, at - 4, cut >= highest() ? 0xFFB0B0B0 : 0xFFFFD24A);
	}

	// La bàn nhỏ ở góc.
	private void north(GuiGraphicsExtractor graphics) {
		Component text = Component.translatable("swiftmap.cube.north");
		graphics.centeredText(font, text, 16 - (int) Math.round(Math.sin(yaw) * 9), 14 - (int) Math.round(Math.cos(yaw) * 9), 0xFFFF7070);
		Icons.draw(graphics, Icons.DOT, 16, 18, 5, 0, 0xFFFFFFFF);
	}

	private void labels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		boolean busy = loader.ready() < loader.total();
		if (busy) {
			graphics.text(font, Component.translatable("swiftmap.cube.loading", loader.ready(), loader.total()), 32, 6, 0xFFB0B0B0);
		} else if (loader.volume().ground(Mth.floor(x), Mth.floor(z)) == null) {
			graphics.centeredText(font, Component.translatable("swiftmap.cube.empty"), width / 2, height / 2 - 4, 0xFFB0B0B0);
		}
		if (System.currentTimeMillis() - opened < 12000) {
			for (int i = 0; i < 2; i++) {
				Component keys = Component.translatable("swiftmap.cube.keys." + i);
				int wide = font.width(keys) / 2 + 4;
				graphics.fill(width / 2 - wide, height - 47 + i * 11, width / 2 + wide, height - 36 + i * 11, 0x90101418);
				graphics.centeredText(font, keys, width / 2, height - 45 + i * 11, 0xFFE0E0E0);
			}
		}
		if (!menu.isEmpty()) {
			return;
		}
		pointed = dragging >= 0 && moved || sliding || overSlider(mouseX, mouseY) || children().stream().anyMatch(widget -> widget.isMouseOver(mouseX, mouseY)) ? null
				: view.pick(mouseX + 0.5, mouseY + 0.5, width, height);
		if (pointed != null) {
			Component name = pointed.kind().state.getBlock().getName();
			Component place = Component.literal(pointed.x() + ", " + pointed.z() + "   Y " + pointed.y());
			int wide = Math.max(font.width(name), font.width(place)) + 8;
			int left = mouseX + 12 + wide > width - 40 ? mouseX - 8 - wide : mouseX + 12;
			int top = Math.min(mouseY + 8, height - 52);
			graphics.nextStratum();
			graphics.fill(left, top, left + wide, top + 24, 0xD0101418);
			graphics.text(font, name, left + 4, top + 3, 0xFFFFFFFF);
			graphics.text(font, place, left + 4, top + 13, 0xFFB8C4D0);
		}
	}

	// ---- Chuột và phím ----

	private boolean overSlider(double mouseX, double mouseY) {
		return mouseX >= width - 22 && mouseY >= TOP - 6 && mouseY <= height - BOTTOM + 6;
	}

	private void slide(double mouseY) {
		double part = Math.clamp((height - BOTTOM - mouseY) / (height - BOTTOM - TOP), 0, 1);
		slice(lowest() + (int) Math.round(part * (highest() - lowest())));
	}

	private void slice(int to) {
		int next = to >= highest() ? Integer.MAX_VALUE : Math.max(to, lowest());
		if (next != cut) {
			cut = next;
			changed = true;
		}
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) {
			return true;
		}
		closeMenu();
		if (overSlider(event.x(), event.y())) {
			sliding = true;
			slide(event.y());
		} else {
			dragging = event.button();
			moved = false;
		}
		return true;
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (dragging == InputConstants.MOUSE_BUTTON_RIGHT && !moved && pointed != null) {
			openMenu(pointed, (int) event.x(), (int) event.y());
		}
		dragging = -1;
		sliding = false;
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
		if (sliding) {
			slide(event.y());
			return true;
		}
		if (dragging < 0) {
			return super.mouseDragged(event, dx, dy);
		}
		moved = true;
		if (dragging == InputConstants.MOUSE_BUTTON_LEFT) {
			yaw += Math.toRadians(dx * 0.6);
			pitch = Math.clamp(pitch + Math.toRadians(dy * 0.5), Math.toRadians(6), Math.toRadians(89));
			changed = true;
		} else {
			double perPixel = 2 * distance * Math.tan(CubeView.FOV / 2) / height;
			move(-dx * perPixel, dy * perPixel / Math.max(0.35, Math.sin(pitch)));
		}
		return true;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		closeMenu();
		if (minecraft.hasShiftDown() || overSlider(mouseX, mouseY)) {
			// Giữ Shift thì có máy đổi lăn dọc thành lăn ngang.
			double by = scrollY != 0 ? scrollY : scrollX;
			slice(shownCut() + (by > 0 ? Math.max(1, (int) by) : Math.min(-1, (int) by)) * (minecraft.hasControlDown() ? 8 : 1));
		} else {
			distance = Math.clamp(distance * Math.pow(1.18, -scrollY), NEAREST, loader.volume().size * 16 * 1.8);
			changed = true;
		}
		return true;
	}

	private boolean hold(KeyEvent event, boolean down) {
		KeyMapping[] keys = {minecraft.options.keyUp, minecraft.options.keyDown, minecraft.options.keyLeft, minecraft.options.keyRight};
		for (int i = 0; i < keys.length; i++) {
			if (keys[i].matches(event)) {
				held[i] = down;
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (SwiftMapClient.mapKey.matches(event)) {
			onClose();
			return true;
		}
		if (event.key() == InputConstants.KEY_PAGEUP || event.key() == InputConstants.KEY_PAGEDOWN) {
			slice(shownCut() + (event.key() == InputConstants.KEY_PAGEUP ? 1 : -1) * (event.hasShiftDown() ? 8 : 1));
			return true;
		}
		return hold(event, true) || super.keyPressed(event);
	}

	@Override
	public boolean keyReleased(KeyEvent event) {
		return hold(event, false) || super.keyReleased(event);
	}

	// ---- Bảng chọn ----

	private void openMenu(CubeView.Hit at, int mouseX, int mouseY) {
		item("swiftmap.new_here", () -> {
			Waypoints.Waypoint point = SwiftMapClient.newWaypoint(at.x(), at.y(), at.z());
			point.dimension = dimension.identifier().toString();
			if (com.tranquoc.swiftmap.core.cube.CubeKind.isOre(at.kind().state)) {
				point.name = at.kind().state.getBlock().getName().getString();
			}
			minecraft.gui.setScreen(new WaypointEditScreen(this, point, true));
		});
		if (minecraft.player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
			item("swiftmap.teleport", () -> {
				BlockPos room = loader.volume().room(at.x(), at.y() + 1, at.z());
				minecraft.player.connection.sendCommand((here() ? "" : "execute in " + dimension.identifier() + " run ") + "tp @s " + room.getX() + ".5 " + room.getY() + " " + room.getZ() + ".5");
				onClose();
			});
		}
		int left = Math.min(mouseX + 6, width - 142);
		int top = Math.min(mouseY + 6, height - 26 - menu.size() * 17);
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

	private void closeRenderer() {
		if (renderer != null) {
			renderer.close();
			renderer = null;
		}
	}

	@Override
	public void removed() {
		java.util.Arrays.fill(held, false);
		closeRenderer();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
