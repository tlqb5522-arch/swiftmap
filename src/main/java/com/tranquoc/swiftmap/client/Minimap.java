package com.tranquoc.swiftmap.client;

import com.tranquoc.swiftmap.client.mc.McDraw;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.Util;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

// Bản đồ nhỏ. Mỗi khung hình chỉ dán một ảnh có sẵn rồi chấm thêm vài hình nhỏ.
final class Minimap {
	private static final int MARGIN = 5;
	private static final int CIRCLE_PIECES = 24;
	// Khoảng từ mép dưới bản đồ tới dòng chữ đầu, chừa chỗ cho chữ chỉ hướng nằm trên viền.
	private static final int TEXT_GAP = 7;

	// Tên quần xã chỉ hiện chừng này sau khi bước sang vùng mới.
	private static final long BIOME_SHOWN = 5000;
	private static @Nullable ResourceKey<Biome> biome;
	private static long biomeSince;

	private Minimap() {}

	static void draw(GuiGraphicsExtractor graphics) {
		Minecraft minecraft = Minecraft.getInstance();
		MapConfig config = MapConfig.current;
		LocalPlayer player = minecraft.player;
		if (!config.minimap || player == null || minecraft.level == null || MapSession.window() == null || minecraft.gui.screen() instanceof WorldMapScreen
				|| minecraft.getDebugOverlay().showDebugScreen()) {
			return;
		}
		float partial = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		Vec3 here = player.getPosition(partial);
		double turn = Math.toRadians(player.getViewYRot(partial) + 180);
		double angle = config.rotate ? turn : 0;
		double cos = Math.cos(angle);
		double sin = Math.sin(angle);
		float half = config.size / 2f;
		float scale = half / config.radius;
		TreasureMaps.Target following = TreasureMaps.followed(MapSession.dimension(), here.x, here.z);
		List<Component> lines = lines(minecraft, config, player, following);
		int textHeight = lines.isEmpty() ? 0 : lines.size() * 10 + TEXT_GAP - 3;
		boolean right = (config.corner & 1) == 1;
		boolean bottom = (config.corner & 2) == 2;
		int left = right ? graphics.guiWidth() - config.size - MARGIN : MARGIN;
		int top = bottom ? graphics.guiHeight() - config.size - MARGIN - textHeight : MARGIN;
		float cx = left + half;
		float cy = top + half;

		boolean smooth = config.rotate || scale * minecraft.getWindow().getGuiScale() < 1.5;
		McDraw.shape(graphics, MapSession.window().view(), GpuMap.sampler(smooth), points(config.round, cx, cy, half - 1, scale, here, cos, sin),
				left, top, left + config.size, top + config.size);

		graphics.nextStratum();
		double edge = half - 4;
		for (Dots.Dot dot : Dots.dots()) {
			Vec3 at = dot.entity().getPosition(partial);
			double dx = (at.x - here.x) * scale;
			double dz = (at.z - here.z) * scale;
			double x = dx * cos + dz * sin;
			double y = -dx * sin + dz * cos;
			if (inside(config.round, x, y, edge)) {
				// Ở cao hay thấp hơn nhiều thì mờ đi.
				int alpha = (int) Math.clamp(300 - Math.abs(at.y - here.y) * 8, 70, 255);
				Icons.draw(graphics, dot, cx + x, cy + y, dot.color() & 0xFFFFFF | alpha << 24);
			}
		}
		String dimension = MapSession.dimension();
		for (GlobalPos home : CompanionLink.homes()) {
			if (home.dimension().equals(minecraft.level.dimension())) {
				mark(config, home.pos().getX() + 0.5 - here.x, home.pos().getZ() + 0.5 - here.z, scale, cos, sin, edge, false,
						(x, y) -> Icons.draw(graphics, Icons.HOME, cx + x, cy + y, 9, 0, -1));
			}
		}
		for (WaystonesLink.Stone stone : WaystonesLink.stones(dimension)) {
			mark(config, stone.pos().getX() + 0.5 - here.x, stone.pos().getZ() + 0.5 - here.z, scale, cos, sin, edge, false,
					(x, y) -> Icons.draw(graphics, Icons.WAYSTONE, cx + x, cy + y, 8, 0, -1));
		}
		// Trụ chưa kích hoạt gần nhất nằm ngoài khung thì ghim ở mép để biết đường mà tìm.
		boolean nearest = true;
		for (WaystonesLink.Stone stone : WaystonesLink.unseen(dimension)) {
			mark(config, stone.pos().getX() + 0.5 - here.x, stone.pos().getZ() + 0.5 - here.z, scale, cos, sin, edge, nearest,
					(x, y) -> Icons.draw(graphics, Icons.WAYSTONE, cx + x, cy + y, 8, 0, Icons.UNSEEN));
			nearest = false;
		}
		// Hố thiên thạch gần nhất cũng ghim ở mép.
		Meteors.Crater closest = Meteors.nearest(dimension, here.x, here.z);
		for (Meteors.Crater crater : Meteors.in(dimension)) {
			mark(config, crater.x + 0.5 - here.x, crater.z + 0.5 - here.z, scale, cos, sin, edge, crater == closest,
					(x, y) -> Icons.draw(graphics, Icons.METEOR, cx + x, cy + y, 10, 0, -1));
		}
		// Xe mỏ có rương chưa mở; ở dưới hang thì xe gần nhất ghim ở mép. Lên mặt đất rồi thì thôi, trừ khu mỏ lộ thiên.
		boolean first = !MapSession.onSurface();
		for (Carts.Cart cart : Carts.in(dimension, here.x, here.y, here.z)) {
			double above = cart.pos().getY() - here.y;
			if (MapSession.onSurface() && Math.abs(above) > 8) {
				continue;
			}
			mark(config, cart.pos().getX() + 0.5 - here.x, cart.pos().getZ() + 0.5 - here.z, scale, cos, sin, edge, first, (x, y) -> Icons.cart(graphics, cx + x, cy + y, 9, above));
			first = false;
		}
		// Đích bản đồ kho báu: tấm đang đi theo thì ghim ở mép.
		for (TreasureMaps.Target target : TreasureMaps.in(dimension)) {
			mark(config, target.x() + 0.5 - here.x, target.z() + 0.5 - here.z, scale, cos, sin, edge, target == following, (x, y) -> Icons.draw(graphics, Icons.TARGET, cx + x, cy + y, 9, 0, -1));
		}
		for (Waypoints.Waypoint point : Waypoints.all()) {
			if (point.shown && point.dimension.equals(dimension)) {
				mark(config, point.x + 0.5 - here.x, point.z + 0.5 - here.z, scale, cos, sin, edge, true, (x, y) -> Icons.draw(graphics, point, cx + x, cy + y, 9));
			}
		}
		boolean names = config.namesOnTab && minecraft.options.keyPlayerList.isDown();
		Icons.draw(graphics, Icons.ARROW, cx, cy, 9, config.rotate ? 0 : turn, -1);

		Identifier frame = config.round ? Icons.ROUND_FRAME : Icons.SQUARE_FRAME;
		McDraw.image(graphics, frame, left - 1, top - 1, config.size + 2, 256, -1);
		Font font = minecraft.font;
		compass(graphics, font, "N", 0, cx, cy, half, angle, config.round);
		compass(graphics, font, "E", Math.PI / 2, cx, cy, half, angle, config.round);
		compass(graphics, font, "S", Math.PI, cx, cy, half, angle, config.round);
		compass(graphics, font, "W", -Math.PI / 2, cx, cy, half, angle, config.round);
		for (int i = 0; i < lines.size(); i++) {
			int width = font.width(lines.get(i));
			// Ngắn thì nằm giữa, dài hơn bản đồ thì thẳng mép ngoài với bản đồ.
			int x = width <= config.size ? (int) cx - width / 2 : right ? left + config.size - width : left;
			int y = top + config.size + TEXT_GAP + i * 10;
			// Nền mờ để chữ trắng vẫn đọc được trên tuyết, lửa.
			graphics.fill(x - 2, y - 1, x + width + 2, y + 9, 0x70101418);
			graphics.text(font, lines.get(i), x, y, 0xFFFFFFFF);
			if (following != null && i == (config.coordinates ? 1 : 0)) {
				TreasureMaps.arrow(graphics, following, here.x, here.z, player.getViewYRot(partial), x + 4, y + 4);
			}
		}
		if (names) {
			NearbyNames.draw(graphics, font, here, angle, config, right, bottom, left, bottom ? top - 4 : top + config.size + 5 + textHeight);
		}
	}

	private interface At {
		void draw(double x, double y);
	}

	// Điểm nằm ngoài khung thì ghim ở mép (pin) để biết hướng.
	private static void mark(MapConfig config, double worldX, double worldZ, float scale, double cos, double sin, double edge, boolean pin, At at) {
		double x = (worldX * cos + worldZ * sin) * scale;
		double y = (-worldX * sin + worldZ * cos) * scale;
		if (!inside(config.round, x, y, edge)) {
			if (!pin) {
				return;
			}
			double far = config.round ? Math.sqrt(x * x + y * y) : Math.max(Math.abs(x), Math.abs(y));
			x *= edge / far;
			y *= edge / far;
		}
		at.draw(x, y);
	}

	private static boolean inside(boolean round, double x, double y, double edge) {
		return round ? x * x + y * y <= edge * edge : Math.abs(x) <= edge && Math.abs(y) <= edge;
	}

	// Mảnh ghép hình tròn hoặc vuông; đỉnh mang tọa độ trong ảnh cuộn vòng 512 khối.
	private static float[] points(boolean round, float cx, float cy, float half, float scale, Vec3 here, double cos, double sin) {
		double u = here.x - Math.floor(here.x / GpuMap.SIZE) * GpuMap.SIZE;
		double v = here.z - Math.floor(here.z / GpuMap.SIZE) * GpuMap.SIZE;
		float[] points = new float[round ? CIRCLE_PIECES * 16 : 16];
		if (!round) {
			put(points, 0, cx, cy, -half, -half, scale, u, v, cos, sin);
			put(points, 4, cx, cy, -half, half, scale, u, v, cos, sin);
			put(points, 8, cx, cy, half, half, scale, u, v, cos, sin);
			put(points, 12, cx, cy, half, -half, scale, u, v, cos, sin);
			return points;
		}
		double step = Math.PI * 2 / (CIRCLE_PIECES * 2);
		for (int i = 0; i < CIRCLE_PIECES; i++) {
			int at = i * 16;
			put(points, at, cx, cy, 0, 0, scale, u, v, cos, sin);
			for (int corner = 0; corner < 3; corner++) {
				// Ngược chiều kim đồng hồ trên màn hình, cùng chiều với hình chữ nhật của game.
				double turn = -(i * 2 + corner) * step;
				put(points, at + 4 + corner * 4, cx, cy, (float) Math.cos(turn) * half, (float) Math.sin(turn) * half, scale, u, v, cos, sin);
			}
		}
		return points;
	}

	private static void put(float[] points, int at, float cx, float cy, float x, float y, float scale, double u, double v, double cos, double sin) {
		points[at] = cx + x;
		points[at + 1] = cy + y;
		points[at + 2] = (float) ((u + (x * cos - y * sin) / scale) / GpuMap.SIZE);
		points[at + 3] = (float) ((v + (x * sin + y * cos) / scale) / GpuMap.SIZE);
	}

	private static void compass(GuiGraphicsExtractor graphics, Font font, String letter, double direction, float cx, float cy, float half, double angle, boolean round) {
		double x = Math.sin(direction - angle);
		double y = -Math.cos(direction - angle);
		double far = round ? 1 : Math.max(Math.abs(x), Math.abs(y));
		x = cx + x / far * half;
		y = cy + y / far * half;
		graphics.pose().pushMatrix();
		graphics.pose().translate((float) x, (float) y);
		graphics.text(font, letter, -font.width(letter) / 2, -4, letter.equals("N") ? 0xFFFF6B6B : 0xFFE8E8E8);
		graphics.pose().popMatrix();
	}

	private static List<Component> lines(Minecraft minecraft, MapConfig config, LocalPlayer player, TreasureMaps.@Nullable Target target) {
		List<Component> lines = new ArrayList<>(4);
		BlockPos pos = player.blockPosition();
		if (config.coordinates) {
			lines.add(Component.literal(pos.getX() + ", " + pos.getY() + ", " + pos.getZ()));
		}
		if (target != null) {
			lines.add(TreasureMaps.line(target, player.getX(), player.getZ()));
		}
		if (config.biome) {
			Component name = newBiome(minecraft, pos);
			if (name != null) {
				lines.add(name);
			}
		}
		Component season = CompanionLink.season();
		if (season != null) {
			lines.add(season);
		}
		return lines;
	}

	private static @Nullable Component newBiome(Minecraft minecraft, BlockPos pos) {
		ResourceKey<Biome> now = minecraft.level.getBiome(pos).unwrapKey().orElse(null);
		if (now != biome) {
			biome = now;
			biomeSince = Util.getMillis();
		}
		return now == null || Util.getMillis() - biomeSince > BIOME_SHOWN ? null : Component.translatable(now.identifier().toLanguageKey("biome"));
	}
}
