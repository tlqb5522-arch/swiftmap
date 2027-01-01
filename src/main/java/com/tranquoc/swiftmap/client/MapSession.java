package com.tranquoc.swiftmap.client;

import com.tranquoc.swiftmap.core.ChunkScanner;
import com.tranquoc.swiftmap.core.Layer;
import com.tranquoc.swiftmap.core.MapWorker;
import com.tranquoc.swiftmap.core.WorldMark;
import com.tranquoc.swiftmap.core.WorldFiles;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;

// Nối thế giới đang chơi với luồng vẽ bản đồ: báo chunk mới, gom khối vừa đổi, nhận ảnh xong đưa lên card đồ họa.
public final class MapSession {
	// Tầng "mặt đất": nơi có bầu trời, không ở trong hang.
	static final int SURFACE = Integer.MIN_VALUE;
	// Mỗi nhịp game chỉ đưa ảnh lên trong chừng này thời gian (0,5 ms), còn lại để nhịp sau.
	private static final long UPLOAD_NANOS = 500_000;
	private static final int RESCAN_TICKS = 20;
	// Vào hang, ra hang phải giữ nguyên chừng này nhịp mới đổi bản đồ.
	private static final Identifier DAPPLED_FOREST = Identifier.withDefaultNamespace("dappled_forest");
	private static final int CAVE_TICKS = 30;

	private static final MapWorker WORKER = new MapWorker();
	private static final LongOpenHashSet changed = new LongOpenHashSet();
	private static final Map<MapWorker.TileKey, GpuMap> tiles = new HashMap<>();
	private static final Set<MapWorker.TileKey> asked = new HashSet<>();
	// Các ô đã hỏi nhưng chưa khám phá.
	private static final Set<MapWorker.TileKey> empty = new HashSet<>();

	private static ClientLevel level;
	private static Path worldFolder;
	private static int layer;
	private static int epoch;
	private static GpuMap window;
	private static int centerX;
	private static int centerZ;
	private static int ticks;
	private static int caveTicks;
	private static int season;

	// Bản đồ lớn: chiều và tầng đang xem, null = đang đóng.
	private static @Nullable ResourceKey<Level> viewDimension;
	private static int viewLayer;
	private static int view;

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

	// Gọi ở luồng chính mỗi khi có khối đổi. Đang vẽ mặt đất thì khối nằm sâu bên dưới bản đồ không cần biết.
	public static void blockChanged(ClientLevel in, BlockPos pos) {
		if (in != level) {
			return;
		}
		LevelChunk chunk = in.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
		if (chunk != null && (layer != SURFACE || pos.getY() >= chunk.getHeight(Heightmap.Types.WORLD_SURFACE, pos.getX() & 15, pos.getZ() & 15) - 1)) {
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
		caveTicks = 0;
		if (now != null) {
			var biomes = now.registryAccess().lookupOrThrow(Registries.BIOME);
			var server = Minecraft.getInstance().getSingleplayerServer();
			var stored = server == null ? biomes : server.registryAccess().lookupOrThrow(Registries.BIOME);
			Biome one = biomes.getValue(DAPPLED_FOREST);
			Biome two = stored.getValue(DAPPLED_FOREST); // chunk đọc từ tệp dùng sổ của máy chủ
			ChunkScanner.dappled = biome -> biome == one || biome == two;
		}
		if (now == null) {
			worldFolder = null;
			epoch = WORKER.open(null);
			Waypoints.open(null);
			Meteors.open(null);
			TakenStones.open(null);
			TreasureMaps.open(null);
			CompanionLink.clear();
			Carts.clear();
			WaystonesLink.clear();
			StructureMarks.leave();
			return;
		}
		Minecraft minecraft = Minecraft.getInstance();
		Path folder = minecraft.gameDirectory.toPath().resolve("swiftmap").resolve(worldName(minecraft));
		if (!folder.equals(worldFolder)) {
			worldFolder = folder;
			var server = minecraft.getSingleplayerServer();
			if (server != null) {
				WorldMark.claim(server.getWorldPath(LevelResource.ROOT), folder, server.overworld().getGameTime()); // đồng hồ ở máy chơi lúc mới vào còn là 0
			}
			Waypoints.open(folder);
			Meteors.open(folder);
			TakenStones.open(folder);
			TreasureMaps.open(folder);
		}
		layer = !hasCeiling() ? SURFACE : minecraft.player == null ? 2 : Math.floorDiv(minecraft.player.getBlockY(), Layer.HEIGHT);
		openMap();
	}

	private static Path folder(ResourceKey<Level> dimension) {
		return worldFolder.resolve(dimension.identifier().toString().replaceAll("[^a-z0-9_.-]", "_"));
	}

	private static Layer layerOf(ResourceKey<Level> dimension, int number) {
		Path folder = folder(dimension);
		return number == SURFACE ? Layer.surface(folder) : layered(dimension) ? Layer.nether(folder, number) : Layer.cave(folder, number);
	}

	private static void openMap() {
		boolean cave = layer != SURFACE && !hasCeiling();
		epoch = WORKER.open(layerOf(level.dimension(), layer), cave ? Layer.surface(folder(level.dimension())) : null);
		if (window != null) {
			window.clear();
		}
		WORKER.center(centerX, centerZ);
	}

	private static String worldName(Minecraft minecraft) {
		return ((minecraft.getSingleplayerServer() != null ? "local_" : "server_") + worldId(minecraft)).replaceAll("[^\\p{L}\\p{N} _.()-]", "_");
	}

	// Tên thư mục thế giới, hoặc địa chỉ máy chủ.
	static String worldId(Minecraft minecraft) {
		if (minecraft.getSingleplayerServer() != null) {
			return minecraft.getSingleplayerServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getFileName().toString();
		}
		ServerData server = minecraft.getCurrentServer();
		return server == null ? "unknown" : server.ip;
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
		ticks++;
		if (CompanionLink.colors() != season) {
			season = CompanionLink.colors();
			WORKER.season(season);
			refreshBigMap();
		}
		if (hasCeiling()) {
			changeLayer(minecraft.player.getBlockY());
		} else if (ticks % 10 == 0) {
			enterOrLeaveCave(minecraft.player.blockPosition());
		}
		if (ticks % RESCAN_TICKS == 0 && !changed.isEmpty()) {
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

	// Đang xem mặt đất (không phải tầng hang hay tầng Nether).
	static boolean onSurface() {
		return layer == SURFACE;
	}

	// Vẽ theo tầng 32 khối. Chỉ đổi tầng khi đã qua ranh 4 khối, đi lại sát ranh không bị nhấp nháy.
	private static void changeLayer(int y) {
		if (y >= layer * Layer.HEIGHT - 4 && y < (layer + 1) * Layer.HEIGHT + 4) {
			return;
		}
		switchTo(Math.floorDiv(y, Layer.HEIGHT));
	}

	private static void enterOrLeaveCave(BlockPos pos) {
		boolean inCave = layer != SURFACE;
		if ((MapConfig.current.caves && underground(pos)) == inCave) {
			caveTicks = 0;
			if (inCave) {
				changeLayer(pos.getY());
			}
			return;
		}
		caveTicks += 10;
		if (caveTicks >= CAVE_TICKS) {
			caveTicks = 0;
			switchTo(inCave ? SURFACE : Math.floorDiv(pos.getY(), Layer.HEIGHT));
		}
	}

	// Dưới lòng đất: không có ánh sáng trời, và mặt đất quanh đó đều cao hơn hẳn. Trong nhà, dưới tán cây thì không tính.
	private static boolean underground(BlockPos pos) {
		if (level.getBrightness(LightLayer.SKY, pos.above()) > 0) {
			return false;
		}
		int covered = 0;
		for (int i = 0; i < 9; i++) {
			int x = pos.getX() + (i % 3 - 1) * 12;
			int z = pos.getZ() + (i / 3 - 1) * 12;
			if (level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) > pos.getY() + 8) {
				covered++;
			}
		}
		return covered >= 7;
	}

	private static void switchTo(int number) {
		layer = number;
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
			int x = image.chunkX();
			int z = image.chunkZ();
			int half = MapWorker.WINDOW / 2;
			if (image.epoch() == epoch && x >= centerX - half && x < centerX + half && z >= centerZ - half && z < centerZ + half) {
				window.writeOpaque(image.pixels(), (x & 31) * 16, (z & 31) * 16, 16, 16);
			}
			if (image.view() == view && viewDimension != null) {
				MapWorker.TileKey key = new MapWorker.TileKey(1, x >> 5, z >> 5);
				if (empty.remove(key)) {
					// Vùng trước đó còn trống, giờ có chunk đầu tiên: xin lại cả ô.
					asked.remove(key);
				}
				GpuMap tile = tiles.get(key);
				if (tile != null) {
					tile.write(image.pixels(), (x & 31) * 16, (z & 31) * 16, 16, 16);
				}
			}
		}
		for (int i = 0; i < 3; i++) {
			MapWorker.Tile tile = WORKER.tiles.poll();
			if (tile == null) {
				break;
			}
			if (tile.view() != view || viewDimension == null) {
				continue;
			}
			if (tile.pixels() == null) {
				empty.add(tile.key());
			} else {
				GpuMap map = tiles.computeIfAbsent(tile.key(), key -> new GpuMap("Swift Map tile"));
				empty.remove(tile.key());
				map.write(tile.pixels(), 0, 0, GpuMap.SIZE, GpuMap.SIZE);
			}
		}
	}

	// ---- Bản đồ lớn ----

	// Mở lần đầu thì xem đúng chỗ mình đang đứng.
	static void openBigMap() {
		if (viewDimension == null && level != null) {
			show(level.dimension(), layer);
		}
	}

	static void show(ResourceKey<Level> dimension, int number) {
		dropTiles();
		viewDimension = dimension;
		viewLayer = number;
		view = WORKER.view(layerOf(dimension, number));
		Biomes.reset();
	}

	static void closeBigMap() {
		viewDimension = null;
		view = WORKER.view(null);
		dropTiles();
		Biomes.reset();
		StructureMarks.stop();
	}

	// Xin lại các ô đang hiện, sau khi dựng thêm nhiều chunk. Ảnh cũ giữ tới khi có ảnh mới nên không nháy.
	static void refreshBigMap() {
		asked.forEach(WORKER::requestTile);
	}

	static @Nullable ResourceKey<Level> viewDimension() {
		return viewDimension;
	}

	static int viewLayer() {
		return viewLayer;
	}

	// Đang xem chính chiều không gian mình đang ở.
	static boolean viewingHere() {
		return level != null && level.dimension().equals(viewDimension);
	}

	static int liveLayer() {
		return layer;
	}

	static @Nullable ServerLevel saved(ResourceKey<Level> dimension) {
		var server = Minecraft.getInstance().getSingleplayerServer();
		return server == null ? null : server.getLevel(dimension);
	}

	// Chiều có trần đá như Nether thì chia tầng, không có bản đồ mặt đất.
	static boolean layered(ResourceKey<Level> dimension) {
		if (level != null && level.dimension().equals(dimension)) {
			return hasCeiling();
		}
		ServerLevel server = saved(dimension);
		return server != null ? server.dimensionType().hasCeiling() : !numbers(folder(dimension), "layer").isEmpty() || dimension.equals(Level.NETHER);
	}

	// Các tầng xem được của một chiều, từ trên xuống.
	static List<Integer> layers(ResourceKey<Level> dimension) {
		boolean layered = layered(dimension);
		TreeSet<Integer> found = numbers(folder(dimension), layered ? "layer" : "cave");
		if (level.dimension().equals(dimension) && layer != SURFACE) {
			found.add(layer);
		}
		if (layered && found.isEmpty()) {
			found.add(2);
		}
		List<Integer> layers = new ArrayList<>(found.descendingSet());
		if (!layered) {
			layers.add(0, SURFACE);
		}
		return layers;
	}

	private static TreeSet<Integer> numbers(Path folder, String prefix) {
		TreeSet<Integer> found = new TreeSet<>();
		if (Files.isDirectory(folder)) {
			try (DirectoryStream<Path> layers = Files.newDirectoryStream(folder, prefix + "*")) {
				for (Path path : layers) {
					found.add(Integer.parseInt(path.getFileName().toString().substring(prefix.length())));
				}
			} catch (IOException | NumberFormatException problem) {
				SwiftMapClient.LOGGER.warn("Cannot list {}", folder, problem);
			}
		}
		return found;
	}

	// Dựng lớp đang xem từ các chunk đã lưu của thế giới. Chỉ chơi đơn mới có tệp thế giới để đọc.
	static boolean canBuild() {
		return viewDimension != null && saved(viewDimension) != null;
	}

	static void build(int blockX, int blockZ) {
		ServerLevel server = viewDimension == null ? null : saved(viewDimension);
		if (server != null) {
			WORKER.build(layerOf(viewDimension, viewLayer), new WorldFiles(server, blockX >> 4, blockZ >> 4));
		}
	}

	static void stopBuilding() {
		WORKER.build(Layer.surface(Path.of("")), null);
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
		tiles.values().forEach(GpuMap::close);
		tiles.clear();
		asked.clear();
		empty.clear();
	}
}
