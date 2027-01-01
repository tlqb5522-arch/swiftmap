package com.tranquoc.swiftmap.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

// config/swiftmap.json. Đổi trong màn hình cài đặt thì có tác dụng ngay.
public final class MapConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	public static final int[] RADII = {32, 48, 64, 96, 128, 192, 224};
	public static final int[] SIZES = {48, 56, 64, 72, 80, 88, 104, 120, 144, 168};
	public static final int[] CUBE_RADII = {6, 8, 10, 12, 16};
	private static final int VERSION = 2;

	public static MapConfig current = new MapConfig();

	// Tệp cũ không có mục này nên đọc ra 0.
	public int configVersion;
	public boolean minimap = true;
	public boolean round = true;
	public boolean rotate = true;
	// 0 trái trên, 1 phải trên, 2 trái dưới, 3 phải dưới.
	public int corner = 0;
	public int size = 72;
	// Số khối nhìn được từ tâm ra mép.
	public int radius = 64;
	public boolean coordinates = true;
	public boolean biome = true;
	public boolean season = true;
	// Cỏ, lá trên bản đồ đổi màu theo mùa của Soulfellow Extras.
	public boolean seasonColors = true;
	// Xuống lòng đất thì bản đồ nhỏ tự đổi sang tầng hang.
	public boolean caves = true;
	public boolean players = true;
	public boolean companions = true;
	public boolean hostiles = true;
	public boolean animals = true;
	public boolean items = true;
	// Giữ phím danh sách người chơi (Tab) để xem tên sinh vật quanh mình.
	public boolean namesOnTab = true;
	public boolean waystones = true;
	// Cả trụ chưa kích hoạt quanh mình (chơi đơn).
	public boolean unseenWaystones = true;
	// Công trình trên bản đồ lớn (chơi đơn): 0 tắt, 1 chỉ trên mặt đất, 2 cả dưới lòng đất.
	public int structures = 2;
	// Hố thiên thạch rơi (Soulfellow Extras báo sang).
	public boolean meteors = true;
	// Đích của bản đồ kho báu, bản đồ khám phá trong túi.
	public boolean treasureMaps = true;
	// Xe mỏ có rương chưa mở, khi đã tới khu mỏ bỏ hoang.
	public boolean carts = true;
	public boolean waypointsInWorld = true;
	public boolean deathPoint = true;
	// Chế độ 3D: số chunk nhìn được từ tâm ra mép, và có làm nổi quặng không.
	public int cubeRadius = 10;
	public boolean cubeOres = false;

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("swiftmap.json");
	}

	public static void load() {
		if (Files.exists(file())) {
			try (Reader reader = Files.newBufferedReader(file())) {
				MapConfig read = GSON.fromJson(reader, MapConfig.class);
				if (read != null) {
					// Bản 0.1.0 mặc định 104, hơi to; ai chưa tự chỉnh thì thu về cỡ mới.
					if (read.configVersion < 2 && read.size == 104) {
						read.size = 72;
					}
					read.size = Math.clamp(read.size, SIZES[0], SIZES[SIZES.length - 1]);
					read.radius = Math.clamp(read.radius, RADII[0], RADII[RADII.length - 1]);
					read.corner = Math.clamp(read.corner, 0, 3);
					read.structures = Math.clamp(read.structures, 0, 2);
					current = read;
				}
			} catch (IOException | JsonParseException problem) {
				SwiftMapClient.LOGGER.warn("Cannot read swiftmap.json, using defaults", problem);
			}
		}
	}

	public static void save() {
		current.configVersion = VERSION;
		try (Writer writer = Files.newBufferedWriter(file())) {
			GSON.toJson(current, writer);
		} catch (IOException problem) {
			SwiftMapClient.LOGGER.warn("Cannot save swiftmap.json", problem);
		}
	}

	// Giá trị kế trong danh sách; hết thì đứng lại (wrap = false) hoặc quay về đầu.
	public static int step(int[] choices, int value, int by, boolean wrap) {
		int at = 0;
		for (int i = 0; i < choices.length; i++) {
			if (Math.abs(choices[i] - value) < Math.abs(choices[at] - value)) {
				at = i;
			}
		}
		int next = at + by;
		return choices[wrap ? Math.floorMod(next, choices.length) : Math.clamp(next, 0, choices.length - 1)];
	}
}
