package com.tranquoc.swiftmap.client;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;

// Hố thiên thạch chưa tới xem, lưu ở <thư mục game>/swiftmap/<thế giới>/meteors.json. Đi tới nơi thì dấu tự mất.
// Mod làm ra thiên thạch (Soulfellow Extras) báo sang qua ObjectShare "swiftmap:meteor" (Consumer<BlockPos>).
final class Meteors {
	private static final Gson GSON = new Gson();
	private static final int MOST = 20;
	// Tới gần chừng này khối thì coi như đã thấy hố.
	private static final int VISITED = 7;

	static final class Crater {
		int x;
		int y;
		int z;
		String dimension = "";
	}

	private static List<Crater> list = new ArrayList<>();
	private static @Nullable Path file;

	private Meteors() {}

	static void listen() {
		Consumer<BlockPos> landed = pos -> Minecraft.getInstance().execute(() -> add(pos));
		FabricLoader.getInstance().getObjectShare().put("swiftmap:meteor", landed);
	}

	static List<Crater> in(String dimension) {
		return MapConfig.current.meteors ? list.stream().filter(crater -> crater.dimension.equals(dimension)).toList() : List.of();
	}

	static @Nullable Crater nearest(String dimension, double x, double z) {
		Crater best = null;
		for (Crater crater : in(dimension)) {
			if (best == null || distance(crater, x, z) < distance(best, x, z)) {
				best = crater;
			}
		}
		return best;
	}

	private static double distance(Crater crater, double x, double z) {
		return Math.hypot(crater.x + 0.5 - x, crater.z + 0.5 - z);
	}

	private static void add(BlockPos pos) {
		Crater crater = new Crater();
		crater.x = pos.getX();
		crater.y = pos.getY();
		crater.z = pos.getZ();
		crater.dimension = MapSession.dimension();
		list.add(crater);
		while (list.size() > MOST) {
			list.removeFirst(); // cũ nhất
		}
		save();
	}

	static void remove(Crater crater) {
		if (list.remove(crater)) {
			save();
		}
	}

	static void visit(Player player) {
		if (!list.isEmpty()) {
			String dimension = MapSession.dimension();
			if (list.removeIf(crater -> crater.dimension.equals(dimension) && Math.abs(crater.y - player.getY()) < 12
					&& distance(crater, player.getX(), player.getZ()) < VISITED)) {
				save();
			}
		}
	}

	static void open(@Nullable Path worldFolder) {
		list = new ArrayList<>();
		file = worldFolder == null ? null : worldFolder.resolve("meteors.json");
		if (file != null && Files.exists(file)) {
			try (Reader reader = Files.newBufferedReader(file)) {
				List<Crater> read = GSON.fromJson(reader, new TypeToken<List<Crater>>() {}.getType());
				if (read != null) {
					list = new ArrayList<>(read);
					list.removeIf(crater -> crater == null || crater.dimension == null);
				}
			} catch (IOException | JsonParseException problem) {
				SwiftMapClient.LOGGER.warn("Cannot read {}", file, problem);
			}
		}
	}

	private static void save() {
		if (file == null) {
			return;
		}
		try {
			Files.createDirectories(file.getParent());
			Path temp = file.resolveSibling("meteors.json.tmp");
			try (Writer writer = Files.newBufferedWriter(temp)) {
				GSON.toJson(list, writer);
			}
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException problem) {
			SwiftMapClient.LOGGER.warn("Cannot save {}", file, problem);
		}
	}
}
