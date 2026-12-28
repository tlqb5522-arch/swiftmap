package com.tranquoc.swiftmap.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Thư mục bản đồ đặt theo tên thư mục thế giới, nên xóa thế giới rồi tạo cái mới trùng tên thì gặp lại bản đồ cũ.
 * Mỗi thế giới vì vậy mang một mã riêng, ghi ở cả hai nơi; mã khác nhau là bản đồ của thế giới khác.
 */
public final class WorldMark {
	private static final Logger LOGGER = LoggerFactory.getLogger("Swift Map");
	/** Thế giới chưa có mã mà mới chạy chưa tới một phút thì là thế giới vừa tạo. */
	public static final long FRESH = 1200;

	private WorldMark() {}

	/**
	 * Gọi trước khi mở bản đồ. Bản đồ của thế giới khác thì cất vào {@code swiftmap/old/}, giữ lại một bản gần nhất.
	 *
	 * @return true nếu vừa cất bản đồ cũ đi
	 */
	public static boolean claim(Path world, Path map, long gameTime) {
		Path worldFile = world.resolve("swiftmap.id");
		Path mapFile = map.resolve("world.id");
		try {
			String mark = read(worldFile);
			String owner = read(mapFile);
			boolean other = mark == null ? gameTime < FRESH : owner != null && !owner.equals(mark);
			if (mark == null) {
				mark = UUID.randomUUID().toString();
				Files.writeString(worldFile, mark);
			}
			boolean moved = other && Files.isDirectory(map);
			if (moved) {
				putAway(map);
			}
			if (moved || !mark.equals(owner)) {
				Files.createDirectories(map);
				Files.writeString(mapFile, mark);
			}
			return moved;
		} catch (IOException problem) {
			LOGGER.warn("Cannot tell whose map {} is", map, problem);
			return false;
		}
	}

	private static String read(Path file) throws IOException {
		return Files.exists(file) ? Files.readString(file).strip() : null;
	}

	private static void putAway(Path map) throws IOException {
		Path old = map.resolveSibling("old").resolve(map.getFileName().toString());
		if (Files.exists(old)) {
			try (Stream<Path> files = Files.walk(old)) {
				for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
					Files.delete(file);
				}
			}
		}
		Files.createDirectories(old.getParent());
		Files.move(map, old);
		LOGGER.info("{} belonged to another world, moved to {}", map, old);
	}
}
