package com.tranquoc.swiftmap.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

// Điểm đánh dấu của thế giới đang chơi, lưu ở <thư mục game>/swiftmap/<thế giới>/waypoints.json.
public final class Waypoints {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	static final int[] COLORS = {0xFF5555, 0xFFAA00, 0xFFFF55, 0x55FF55, 0x55FFFF, 0x5599FF, 0xC77DFF, 0xFF77CC, 0xFFFFFF};

	public static final class Waypoint {
		public String name = "";
		public int x;
		public int y;
		public int z;
		public String dimension = "";
		public int color = 0xFFFFFF;
		public boolean shown = true;
		// Chỗ chết gần nhất, tự thay mỗi lần chết.
		public boolean death;
	}

	private static List<Waypoint> list = new ArrayList<>();
	private static Path file;

	private Waypoints() {}

	static List<Waypoint> all() {
		return list;
	}

	static void open(Path worldFolder) {
		list = new ArrayList<>();
		file = worldFolder == null ? null : worldFolder.resolve("waypoints.json");
		if (file != null && Files.exists(file)) {
			try (Reader reader = Files.newBufferedReader(file)) {
				List<Waypoint> read = GSON.fromJson(reader, new TypeToken<List<Waypoint>>() {}.getType());
				if (read != null) {
					read.removeIf(point -> point == null || point.name == null || point.dimension == null);
					list = new ArrayList<>(read);
				}
			} catch (IOException | JsonParseException problem) {
				SwiftMapClient.LOGGER.warn("Cannot read {}", file, problem);
				// Giữ lại tệp hỏng để cứu bằng tay, không ghi đè lên.
				try {
					Files.move(file, file.resolveSibling("waypoints.broken.json"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				} catch (IOException ignored) {
					file = null;
				}
			}
		}
	}

	static void save() {
		if (file == null) {
			return;
		}
		try {
			Files.createDirectories(file.getParent());
			Path temp = file.resolveSibling("waypoints.json.tmp");
			try (Writer writer = Files.newBufferedWriter(temp)) {
				GSON.toJson(list, writer);
			}
			Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException problem) {
			SwiftMapClient.LOGGER.warn("Cannot save {}", file, problem);
		}
	}

	// Thêm các điểm chưa có, trả về số điểm đã thêm.
	static int addNew(List<Waypoint> points) {
		int added = 0;
		for (Waypoint point : points) {
			if (list.stream().noneMatch(old -> old.x == point.x && old.y == point.y && old.z == point.z && old.dimension.equals(point.dimension) && old.name.equals(point.name))) {
				list.add(point);
				added++;
			}
		}
		if (added > 0) {
			save();
		}
		return added;
	}

	static void died(String name, int x, int y, int z, String dimension) {
		list.removeIf(point -> point.death);
		Waypoint point = new Waypoint();
		point.name = name;
		point.x = x;
		point.y = y;
		point.z = z;
		point.dimension = dimension;
		point.color = 0xFF5555;
		point.death = true;
		list.add(point);
		save();
	}
}
