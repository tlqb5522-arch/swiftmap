package com.tranquoc.swiftmap.client;

import com.tranquoc.swiftmap.core.ChunkScanner;
import com.tranquoc.swiftmap.core.MapWorker;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;

// Nối thế giới đang chơi với luồng vẽ bản đồ: báo chunk mới, gom khối vừa đổi, nhận ảnh xong đưa lên card đồ họa.
public final class MapSession {
	// Mỗi nhịp game chỉ đưa ảnh lên trong chừng này thời gian (0,5 ms), còn lại để nhịp sau.
	private static final long UPLOAD_NANOS = 500_000;
	private static final int RESCAN_TICKS = 20;
	private static final int LAYER = 32;

	private static final MapWorker WORKER = new MapWorker();
	private static final LongOpenHashSet changed = new LongOpenHashSet();
	private static final Map<MapWorker.TileKey, GpuMap> tiles = new HashMap<>();
	private static final java.util.Set<MapWorker.TileKey> asked = new java.util.HashSet<>();

	// Các ô đã hỏi nhưng chưa khám phá.
	private static final java.util.Set<MapWorker.TileKey> empty = new java.util.HashSet<>();

	private static ClientLevel level;
	private static Path worldFolder;
	private static int layer;
	private static int epoch;
	private static GpuMap window;
	private static int centerX;
	private static int centerZ;
	private static boolean bigMap;
	private static int ticks;

	private MapSession() {}

	static MapWorker worker() {
		return WORKER;
	}

	static GpuMap window() {
		return window;
	}

	static Path worldFolder() {
		return worldFolder;
	}

	static String dimension() {
		return level == null ? "" : level.dimension().identifier().toString();
	}

	public static void chunkLoaded(ClientLevel in, LevelChunk chunk) {
		follow(in);
		WORKER.scan(chunk);
	}

	// Gọi ở luồng chính mỗi khi có khối đổi. Khối nằm sâu dưới mặt đất thì bản đồ không cần biết.
	public static void blockChanged(ClientLevel in, BlockPos pos) {
		if (in != level) {
			return;
		}
		LevelChunk chunk = in.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
		if (chunk != null && (hasCeiling() || pos.getY() >= chunk.getHeight(Heightmap.Types.WORLD_SURFACE, pos.getX() & 15, pos.getZ() & 15) - 1)) {
			changed.add(ChunkPos.pack(pos.getX() >> 4, pos.getZ() >> 4));
		}
	}

	private static boolean hasCeiling() {
		return level.dimensionType().hasCeiling();
	}

	// Đổi thế giới thì mở bản đồ tương ứng.
	private static void follow(ClientLevel now) {
		if (now == level) {
			return;
		}
		level = now;
		changed.clear();
		if (now == null) {
			worldFolder = null;
			epoch = WORKER.open(null, 0);
			Waypoints.open(null);
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		Path folder = minecraft.gameDirectory.toPath().resolve("swiftmap").resolve(worldName(minecraft));
		if (!folder.equals(worldFolder)) {
			worldFolder = folder;
			Waypoints.open(folder);
		}
		layer = minecraft.player == null ? 2 : Math.floorDiv(minecraft.player.getBlockY(), LAYER);
		openMap();
	}

	private static void openMap() {
		String dimension = level.dimension().identifier().toString().replaceAll("[^a-z0-9_.-]", "_");
		Path folder = worldFolder.resolve(dimension);
		epoch = hasCeiling() ? WORKER.open(folder.resolve("layer" + layer), layer * LAYER + LAYER + 2) : WORKER.open(folder, ChunkScanner.SURFACE);
		WORKER.chunkImages.clear();
		WORKER.tiles.clear();
		if (window != null) {
			window.clear();
		}
		dropTiles();
		WORKER.center(centerX, centerZ);
	}

	private static String worldName(Minecraft minecraft) {
		String name;
		if (minecraft.getSingleplayerServer() != null) {
			name = "local_" + minecraft.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getFileName();
		} else {
			ServerData server = minecraft.getCurrentServer();
			name = "server_" + (server == null ? "unknown" : server.ip);
		}
		return name.replaceAll("[^\\p{L}\\p{N} _.()-]", "_");
	}

	static void tick(Minecraft minecraft) {
		follow(minecraft.level);
		if (level == null || minecraft.player == null) {
			return;
		}
		if (window == null) {
			window = new GpuMap("Swift Map window");
			window.clear();
		}
		int x = minecraft.player.getBlockX() >> 4;
		int z = minecraft.player.getBlockZ() >> 4;
		if (x != centerX || z != centerZ) {
			centerX = x;
			centerZ = z;
			WORKER.center(x, z);
		}
		if (hasCeiling()) {
			changeLayer(minecraft.player.getBlockY());
		}
		if (++ticks % RESCAN_TICKS == 0 && !changed.isEmpty()) {
			for (LongIterator it = changed.iterator(); it.hasNext();) {
				long key = it.nextLong();
				LevelChunk chunk = level.getChunkSource().getChunkNow(ChunkPos.getX(key), ChunkPos.getZ(key));
				if (chunk != null) {
					WORKER.scan(chunk);
				}
			}
			changed.clear();
		}
		upload();
	}

	// Nether có trần đá nên vẽ theo tầng 32 khối. Chỉ đổi tầng khi đã qua ranh 4 khối, đi lại sát ranh không bị nhấp nháy.
	private static void changeLayer(int y) {
		if (y >= layer * LAYER - 4 && y < (layer + 1) * LAYER + 4) {
			return;
		}
		layer = Math.floorDiv(y, LAYER);
		openMap();
		int distance = Minecraft.getInstance().options.getEffectiveRenderDistance() + 1;
		for (int dz = -distance; dz <= distance; dz++) {
			for (int dx = -distance; dx <= distance; dx++) {
				LevelChunk chunk = level.getChunkSource().getChunkNow(centerX + dx, centerZ + dz);
				if (chunk != null) {
					WORKER.scan(chunk);
				}
			}
		}
	}

	private static void upload() {
		long end = System.nanoTime() + UPLOAD_NANOS;
		MapWorker.ChunkImage image;
		while (System.nanoTime() < end && (image = WORKER.chunkImages.poll()) != null) {
			if (image.epoch() != epoch) {
				continue;
			}
			int x = image.chunkX();
			int z = image.chunkZ();
			int half = MapWorker.WINDOW / 2;
			if (x >= centerX - half && x < centerX + half && z >= centerZ - half && z < centerZ + half) {
				window.write(image.pixels(), (x & 31) * 16, (z & 31) * 16, 16, 16);
			}
			GpuMap tile = tiles.get(new MapWorker.TileKey(1, x >> 5, z >> 5));
			if (empty.remove(new MapWorker.TileKey(1, x >> 5, z >> 5))) {
				// Vùng trước đó còn trống, giờ có chunk đầu tiên: xin lại cả ô.
				asked.remove(new MapWorker.TileKey(1, x >> 5, z >> 5));
			}
			if (tile != null) {
				tile.write(image.pixels(), (x & 31) * 16, (z & 31) * 16, 16, 16);
			}
		}
		for (int i = 0; i < 3; i++) {
			MapWorker.Tile tile = WORKER.tiles.poll();
			if (tile == null) {
				break;
			}
			if (tile.epoch() != epoch || !bigMap) {
				continue;
			}
			if (tile.pixels() == null) {
				empty.add(tile.key());
			} else {
				GpuMap map = tiles.computeIfAbsent(tile.key(), key -> new GpuMap("Swift Map tile"));
				map.write(tile.pixels(), 0, 0, GpuMap.SIZE, GpuMap.SIZE);
			}
		}
	}

	// ---- Bản đồ lớn ----

	static void openBigMap() {
		bigMap = true;
		WORKER.sendAll = true;
	}

	static void closeBigMap() {
		bigMap = false;
		WORKER.sendAll = false;
		dropTiles();
	}

	static GpuMap tile(int step, int x, int z) {
		MapWorker.TileKey key = new MapWorker.TileKey(step, x, z);
		GpuMap map = tiles.get(key);
		if (map == null && asked.add(key)) {
			WORKER.requestTile(key);
		}
		return map;
	}

	// Bỏ các ô đã trôi xa khỏi khung nhìn để không ngốn bộ nhớ card đồ họa.
	static void keepTiles(int step, int x0, int z0, int x1, int z1) {
		if (asked.size() < 96) {
			return;
		}
		List<MapWorker.TileKey> far = new ArrayList<>();
		for (MapWorker.TileKey key : asked) {
			if (key.step() != step || key.x() < x0 || key.x() > x1 || key.z() < z0 || key.z() > z1) {
				far.add(key);
			}
		}
		for (MapWorker.TileKey key : far) {
			asked.remove(key);
			empty.remove(key);
			GpuMap map = tiles.remove(key);
			if (map != null) {
				map.close();
			}
		}
	}

	private static void dropTiles() {
		WORKER.clearTileRequests();
		tiles.values().forEach(GpuMap::close);
		tiles.clear();
		asked.clear();
		empty.clear();
	}
}
