package com.tranquoc.swiftmap.core;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.level.ChunkPos;
import org.jspecify.annotations.Nullable;

// Các vùng của một lớp bản đồ, trong bộ nhớ và trên đĩa. Chỉ luồng bản đồ được đụng.
final class Store {
	private static final int MAX_REGIONS = 20;

	final Layer layer;
	private final Map<Long, Region> regions = new HashMap<>();
	private final Set<Long> onDisk = new HashSet<>();

	Store(Layer layer) {
		this.layer = layer;
		if (!Files.isDirectory(layer.folder())) {
			return;
		}
		try (DirectoryStream<Path> files = Files.newDirectoryStream(layer.folder(), "r.*.map")) {
			for (Path file : files) {
				String[] parts = file.getFileName().toString().split("\\.");
				if (parts.length == 4) {
					onDisk.add(key(Integer.parseInt(parts[1]), Integer.parseInt(parts[2])));
				}
			}
		} catch (IOException | NumberFormatException problem) {
			MapWorker.LOGGER.warn("Cannot list map folder {}", layer.folder(), problem);
		}
	}

	@Nullable Region region(int x, int z, boolean create) {
		Region region = regions.get(key(x, z));
		if (region == null) {
			if (onDisk.contains(key(x, z))) {
				try {
					region = Region.load(file(x, z), x, z);
				} catch (IOException problem) {
					MapWorker.LOGGER.warn("Cannot read map region {}, {}; it will be drawn again", x, z, problem);
					onDisk.remove(key(x, z));
				}
			}
			if (region == null && create) {
				region = new Region(x, z);
			}
			if (region != null) {
				regions.put(key(x, z), region);
				region.lastUse = System.nanoTime();
				dropOld();
			}
		}
		if (region != null) {
			region.lastUse = System.nanoTime();
		}
		return region;
	}

	int @Nullable [] thumbnail(int x, int z) {
		Region loaded = regions.get(key(x, z));
		if (loaded != null) {
			return loaded.thumbnail(regions.get(key(x, z - 1)));
		}
		if (!onDisk.contains(key(x, z))) {
			return null;
		}
		try {
			int[] saved = Region.loadThumbnail(file(x, z));
			if (saved != null) {
				return saved;
			}
		} catch (IOException problem) {
			MapWorker.LOGGER.warn("Cannot read map region {}, {}", x, z, problem);
			return null;
		}
		// Đã sang mùa khác: vẽ lại rồi lưu, lần sau khỏi làm nữa.
		Region region = region(x, z, false);
		if (region == null) {
			return null;
		}
		region.dirty = true;
		return region.thumbnail(regions.get(key(x, z - 1)));
	}

	long[] keys() {
		Set<Long> all = new HashSet<>(onDisk);
		all.addAll(regions.keySet());
		return all.stream().mapToLong(Long::longValue).toArray();
	}

	// Chunk đã có trên bản đồ chưa.
	boolean known(int chunkX, int chunkZ) {
		Region region = region(chunkX >> 5, chunkZ >> 5, false);
		return region != null && region.known(chunkX, chunkZ);
	}

	// Chunk đã có và biết loại cây để đổi màu theo mùa.
	boolean sorted(int chunkX, int chunkZ) {
		Region region = region(chunkX >> 5, chunkZ >> 5, false);
		return region != null && region.sorted(chunkX, chunkZ);
	}

	void saveAll() {
		regions.forEach(this::save);
	}

	private void dropOld() {
		while (regions.size() > MAX_REGIONS) {
			long oldest = 0;
			Region old = null;
			for (Map.Entry<Long, Region> entry : regions.entrySet()) {
				if (old == null || entry.getValue().lastUse < old.lastUse) {
					old = entry.getValue();
					oldest = entry.getKey();
				}
			}
			save(oldest, old);
			regions.remove(oldest);
		}
	}

	private void save(long key, Region region) {
		if (!region.dirty) {
			return;
		}
		int x = ChunkPos.getX(key);
		int z = ChunkPos.getZ(key);
		try {
			region.save(file(x, z), regions.get(key(x, z - 1)));
			onDisk.add(key);
		} catch (IOException problem) {
			MapWorker.LOGGER.warn("Cannot save map region {}, {}", x, z, problem);
		}
	}

	private Path file(int x, int z) {
		return layer.folder().resolve("r." + x + "." + z + ".map");
	}

	private static long key(int x, int z) {
		return ChunkPos.pack(x, z);
	}
}
