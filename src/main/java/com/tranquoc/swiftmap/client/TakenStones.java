package com.tranquoc.swiftmap.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;

// Chỗ từng có trụ dịch chuyển nhưng trụ đã bị lấy đi. Đập trụ bằng Mềm mại thì Waystones giữ nguyên dữ liệu ở chỗ cũ (để đặt lại
// còn dùng tiếp), nên phải tự nhìn khối. Chỉ nhìn được chunk đang mở, vì vậy nhớ vào <thư mục game>/swiftmap/<thế giới>/taken_waystones.txt.
final class TakenStones {
	private static Set<String> taken = new HashSet<>();
	private static Path file;

	private TakenStones() {}

	static void open(Path worldFolder) {
		taken = new HashSet<>();
		file = worldFolder == null ? null : worldFolder.resolve("taken_waystones.txt");
		if (file != null && Files.exists(file)) {
			try {
				taken.addAll(Files.readAllLines(file));
			} catch (IOException problem) {
				SwiftMapClient.LOGGER.warn("Cannot read {}", file, problem);
			}
		}
	}

	// Bỏ những trụ không còn ở chỗ đã ghi.
	static List<WaystonesLink.Stone> standing(ClientLevel level, List<WaystonesLink.Stone> stones) {
		String here = level.dimension().identifier().toString();
		boolean changed = false;
		for (WaystonesLink.Stone stone : stones) {
			BlockPos pos = stone.pos();
			if (stone.dimension().equals(here) && level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
				changed |= isStone(level, pos) ? taken.remove(key(stone)) : taken.add(key(stone));
			}
		}
		if (changed) {
			save();
		}
		return stones.stream().filter(stone -> !taken.contains(key(stone))).toList();
	}

	private static boolean isStone(ClientLevel level, BlockPos pos) {
		return BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getNamespace().equals("waystones");
	}

	private static String key(WaystonesLink.Stone stone) {
		return stone.dimension() + " " + stone.pos().getX() + " " + stone.pos().getY() + " " + stone.pos().getZ();
	}

	private static void save() {
		if (file == null) {
			return;
		}
		try {
			Files.createDirectories(file.getParent());
			Path temp = file.resolveSibling("taken_waystones.txt.tmp");
			Files.write(temp, new TreeSet<>(taken));
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException problem) {
			SwiftMapClient.LOGGER.warn("Cannot save {}", file, problem);
		}
	}
}
