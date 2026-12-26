package com.tranquoc.swiftmap.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

// Bảng tên sinh vật quanh mình, hiện khi giữ Tab. Cùng loài thì gộp một dòng, ghi con gần nhất.
final class NearbyNames {
	private static final int ROW = 10;
	private static final int MAX_ROWS = 10;
	private static final int PADDING = 3;

	private static final class Row {
		final Dots.Dot nearest;
		final double distance;
		final double x;
		final double z;
		int count = 1;

		Row(Dots.Dot nearest, double distance, double x, double z) {
			this.nearest = nearest;
			this.distance = distance;
			this.x = x;
			this.z = z;
		}
	}

	private NearbyNames() {}

	// edge: mép trên của bảng, hoặc mép dưới nếu bản đồ nằm ở đáy màn hình.
	static void draw(GuiGraphicsExtractor graphics, Font font, Vec3 here, double mapAngle, MapConfig config, boolean right, boolean bottom, int left, int edge) {
		List<Map.Entry<String, Row>> rows = rows(here, config.radius);
		int room = Math.max(1, ((bottom ? edge : graphics.guiHeight() - edge) - PADDING * 2 - 4) / ROW);
		int shown = Math.min(Math.min(MAX_ROWS, room), Math.max(1, rows.size()));
		List<Component> names = new ArrayList<>();
		List<Component> distances = new ArrayList<>();
		int nameWidth = 0;
		int distanceWidth = 0;
		for (int i = 0; i < shown && i < rows.size(); i++) {
			Row row = rows.get(i).getValue();
			Component name = Component.literal(rows.get(i).getKey() + (row.count > 1 ? " ×" + row.count : ""));
			Component distance = Component.literal((int) row.distance + " m");
			names.add(name);
			distances.add(distance);
			nameWidth = Math.max(nameWidth, font.width(name));
			distanceWidth = Math.max(distanceWidth, font.width(distance));
		}
		if (names.isEmpty()) {
			names.add(Component.translatable("swiftmap.nobody"));
			nameWidth = font.width(names.get(0));
		}
		// Chấm màu, tên, khoảng cách, mũi tên chỉ hướng.
		int width = PADDING * 2 + (rows.isEmpty() ? nameWidth : 9 + nameWidth + 6 + distanceWidth + 11);
		int height = shown * ROW + PADDING * 2 - 1;
		int x = right ? left + config.size - width : left;
		int y = bottom ? edge - height : edge;
		graphics.nextStratum();
		graphics.fill(x, y, x + width, y + height, 0xA0101418);
		for (int i = 0; i < names.size(); i++) {
			int line = y + PADDING + i * ROW;
			if (rows.isEmpty()) {
				graphics.text(font, names.get(i), x + PADDING, line, 0xFFAAAAAA);
				continue;
			}
			Row row = rows.get(i).getValue();
			Icons.draw(graphics, Icons.DOT, x + PADDING + 3, line + 4, 6, 0, row.nearest.color());
			graphics.text(font, names.get(i), x + PADDING + 9, line, 0xFFFFFFFF);
			int end = x + width - PADDING;
			graphics.text(font, distances.get(i), end - 11 - font.width(distances.get(i)), line, 0xFFB8C0CC);
			// Hướng tính như trên bản đồ nhỏ: mũi tên chỉ lên là phía trên bản đồ.
			Icons.draw(graphics, Icons.ARROW, end - 4, line + 4, 8, Math.atan2(row.x, -row.z) - mapAngle, 0xFFB8C0CC);
		}
	}

	private static List<Map.Entry<String, Row>> rows(Vec3 here, int radius) {
		List<Row> all = new ArrayList<>();
		for (Dots.Dot dot : Dots.dots()) {
			if (dot.item()) {
				continue;
			}
			double x = dot.entity().getX() - here.x;
			double z = dot.entity().getZ() - here.z;
			if (x * x + z * z <= (double) radius * radius) {
				double y = dot.entity().getY() - here.y;
				all.add(new Row(dot, Math.sqrt(x * x + y * y + z * z), x, z));
			}
		}
		// Bạn đồng hành và người chơi lên đầu, còn lại gần trước xa sau.
		all.sort(Comparator.comparing((Row row) -> !row.nearest.named()).thenComparingDouble(row -> row.distance));
		Map<String, Row> grouped = new LinkedHashMap<>();
		for (Row row : all) {
			Row same = grouped.putIfAbsent(row.nearest.entity().getDisplayName().getString(), row);
			if (same != null) {
				same.count++;
			}
		}
		return new ArrayList<>(grouped.entrySet());
	}
}
