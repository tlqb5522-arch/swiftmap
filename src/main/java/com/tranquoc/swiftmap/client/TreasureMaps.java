package com.tranquoc.swiftmap.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.MapDecorations;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import org.jspecify.annotations.Nullable;

// Đích của bản đồ kho báu, bản đồ khám phá đang có trong túi. Chính vật phẩm đã ghi tọa độ dấu X nên chỉ việc đọc ra.
// Tấm cầm trên tay gần đây nhất là tấm đang đi theo: chỉ tấm đó ghim ở mép bản đồ nhỏ, có dòng khoảng cách và dấu ngoài cảnh vật.
final class TreasureMaps {
	record Target(int map, int x, int z, String dimension, Component name, boolean buried, boolean held) {
		String key() {
			return dimension + " " + x + " " + z;
		}

		double distance(double fromX, double fromZ) {
			return Math.hypot(x + 0.5 - fromX, z + 0.5 - fromZ);
		}
	}

	// Tới gần chừng này là coi như đã tới. Kho báu chôn nằm đúng dưới dấu X nên phải đứng ngay đó.
	private static final int REACHED = 24;
	private static final int REACHED_BURIED = 2;

	private static List<Target> targets = List.of();
	private static int followed = -1;
	// Bản đồ vẽ chiều nào: chơi đơn thì hỏi máy chủ trong game, không biết thì coi là Thế giới thực.
	private static Map<Integer, String> dimensions = new ConcurrentHashMap<>();
	private static Set<String> reached = new HashSet<>();
	private static @Nullable Path file;

	private TreasureMaps() {}

	static void open(@Nullable Path worldFolder) {
		targets = List.of();
		followed = -1;
		dimensions = new ConcurrentHashMap<>();
		reached = new HashSet<>();
		file = worldFolder == null ? null : worldFolder.resolve("reached_maps.txt");
		if (file != null && Files.exists(file)) {
			try {
				reached.addAll(Files.readAllLines(file));
			} catch (IOException problem) {
				SwiftMapClient.LOGGER.warn("Cannot read {}", file, problem);
			}
		}
	}

	static List<Target> in(String dimension) {
		return targets.stream().filter(target -> target.dimension().equals(dimension)).toList();
	}

	static boolean reached(Target target) {
		return reached.contains(target.key());
	}

	// Đích đang đi theo ở chiều này; đã tới rồi thì thôi, trừ khi đang cầm bản đồ trên tay.
	static @Nullable Target followed(String dimension, double x, double z) {
		return in(dimension).stream().filter(target -> target.held() || !reached(target))
				.min(Comparator.comparing((Target target) -> !target.held()).thenComparing(target -> target.map() != followed).thenComparingDouble(target -> target.distance(x, z))).orElse(null);
	}

	// "215 m · -1032, -104", chừa chỗ đầu dòng cho mũi tên.
	static Component line(Target target, double x, double z) {
		return Component.literal("   " + (int) target.distance(x, z) + " m · " + target.x() + ", " + target.z()).withColor(0xFFD24A);
	}

	// Mũi tên theo hướng đang nhìn, chỉ lên là thẳng trước mặt. Đứng ngay trên đích thì thành dấu X.
	static void arrow(GuiGraphicsExtractor graphics, Target target, double x, double z, float yaw, double atX, double atY) {
		if (target.distance(x, z) < REACHED_BURIED) {
			Icons.draw(graphics, Icons.TARGET, atX, atY, 8, 0, -1);
			return;
		}
		double way = Math.atan2(-(target.x() + 0.5 - x), target.z() + 0.5 - z);
		Icons.draw(graphics, Icons.ARROW, atX, atY, 10, way - Math.toRadians(yaw), 0xFFFFD24A);
	}

	static void refresh(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		if (!MapConfig.current.treasureMaps || player == null) {
			targets = List.of();
			return;
		}
		Map<String, Target> found = new HashMap<>();
		Inventory inventory = player.getInventory();
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack stack = inventory.getItem(slot);
			MapId map = stack.get(DataComponents.MAP_ID);
			MapDecorations marks = stack.get(DataComponents.MAP_DECORATIONS);
			if (map == null || marks == null || marks.decorations().isEmpty()) {
				continue;
			}
			boolean held = stack == player.getMainHandItem() || stack == player.getOffhandItem();
			if (held) {
				followed = map.id();
			}
			for (MapDecorations.Entry mark : marks.decorations().values()) {
				Target target = new Target(map.id(), Mth.floor(mark.x()), Mth.floor(mark.z()), dimension(minecraft, map), stack.getHoverName(), mark.type().is(MapDecorationTypes.RED_X), held);
				found.merge(target.key(), target, (old, now) -> now.held() ? now : old);
			}
		}
		targets = new ArrayList<>(found.values());
		String here = MapSession.dimension();
		for (Target target : targets) {
			if (target.dimension().equals(here) && target.distance(player.getX(), player.getZ()) < (target.buried() ? REACHED_BURIED : REACHED) && reached.add(target.key())) {
				save();
			}
		}
	}

	private static String dimension(Minecraft minecraft, MapId map) {
		String known = dimensions.get(map.id());
		if (known != null) {
			return known;
		}
		String overworld = Level.OVERWORLD.identifier().toString();
		dimensions.put(map.id(), overworld);
		MinecraftServer server = minecraft.getSingleplayerServer();
		if (server != null) {
			Map<Integer, String> into = dimensions;
			server.execute(() -> {
				MapItemSavedData data = server.overworld().getMapData(map);
				if (data != null) {
					into.put(map.id(), data.dimension.identifier().toString());
				}
			});
		}
		return overworld;
	}

	private static void save() {
		if (file == null) {
			return;
		}
		try {
			Files.createDirectories(file.getParent());
			Path temp = file.resolveSibling("reached_maps.txt.tmp");
			Files.write(temp, new TreeSet<>(reached));
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException problem) {
			SwiftMapClient.LOGGER.warn("Cannot save {}", file, problem);
		}
	}
}
