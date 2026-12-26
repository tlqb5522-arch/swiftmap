package com.tranquoc.swiftmap.core;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// Mọi việc nặng (quét chunk, đọc ghi đĩa, ghép ảnh) nằm hết ở một luồng ưu tiên thấp. Luồng chính chỉ gửi yêu cầu và nhận ảnh xong.
public final class MapWorker {
	private static final Logger LOGGER = LoggerFactory.getLogger("swiftmap");
	// Bản đồ nhỏ là một ảnh 512x512 cuộn vòng: chunk (x, z) luôn nằm ở ô (x & 31, z & 31).
	public static final int WINDOW = 32;
	private static final int MAX_REGIONS = 20;
	private static final long SAVE_EVERY_MS = 30_000;
	private static final long EMPTY = Long.MIN_VALUE;

	// Một chunk đã tô xong. 256 điểm ABGR.
	public record ChunkImage(int epoch, int chunkX, int chunkZ, int[] pixels) {}

	// Một ô bản đồ lớn 512x512 điểm. step 1: mỗi điểm một khối; step 4: mỗi điểm 4 khối. pixels null = chưa khám phá.
	public record TileKey(int step, int x, int z) {}

	private record Scan(int epoch, LevelChunk chunk) {}

	public record Tile(int epoch, TileKey key, int[] pixels) {}

	public final ConcurrentLinkedQueue<ChunkImage> chunkImages = new ConcurrentLinkedQueue<>();
	public final ConcurrentLinkedQueue<Tile> tiles = new ConcurrentLinkedQueue<>();
	// Bản đồ lớn đang mở: chunk ngoài tầm bản đồ nhỏ cũng gửi ảnh lên.
	public volatile boolean sendAll;

	private final Object lock = new Object();
	private final ArrayDeque<Runnable> orders = new ArrayDeque<>();
	// Không khóa chung với luồng phụ: lúc vào game có cả nghìn chunk đến cùng lúc, luồng chính không được đứng chờ.
	private final ConcurrentHashMap<Long, Scan> scans = new ConcurrentHashMap<>();
	private volatile boolean sleeping;
	private final LinkedHashSet<TileKey> tileRequests = new LinkedHashSet<>();
	private volatile int epoch;
	private boolean running = true;
	private final Thread thread;

	// Từ đây trở xuống chỉ luồng phụ được đụng.
	private Path folder;
	private int startY = ChunkScanner.SURFACE;
	private int current;
	private final Map<Long, Region> regions = new HashMap<>();
	private final Set<Long> onDisk = new HashSet<>();
	private final long[] slots = new long[WINDOW * WINDOW];
	private int centerX;
	private int centerZ;
	private boolean windowReady = true;
	private long lastSave = System.currentTimeMillis();
	private final int[] colors = new int[256];
	private final short[] heights = new short[256];

	public MapWorker() {
		Arrays.fill(slots, EMPTY);
		thread = new Thread(this::run, "Swift Map");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		thread.start();
	}

	// ---- Gọi từ luồng chính ----

	// Đổi thế giới, chiều không gian hoặc tầng Nether. folder null = rời thế giới. Trả về số hiệu; ảnh mang số cũ thì bỏ.
	public int open(Path newFolder, int newStartY) {
		synchronized (lock) {
			int next = ++epoch;
			scans.clear();
			tileRequests.clear();
			orders.add(() -> {
				saveAll();
				regions.clear();
				onDisk.clear();
				folder = newFolder;
				startY = newStartY;
				current = next;
				Arrays.fill(slots, EMPTY);
				windowReady = false;
				listRegions();
			});
			lock.notifyAll();
			return next;
		}
	}

	public void scan(LevelChunk chunk) {
		scans.put(key(chunk.getPos().x(), chunk.getPos().z()), new Scan(epoch, chunk));
		if (sleeping) {
			synchronized (lock) {
				lock.notifyAll();
			}
		}
	}

	public void center(int chunkX, int chunkZ) {
		order(() -> {
			centerX = chunkX;
			centerZ = chunkZ;
			windowReady = false;
		});
	}

	public void requestTile(TileKey tile) {
		synchronized (lock) {
			if (tileRequests.add(tile)) {
				lock.notifyAll();
			}
		}
	}

	public void clearTileRequests() {
		synchronized (lock) {
			tileRequests.clear();
		}
	}

	// Độ cao mặt đất đã ghi trên bản đồ, null nếu chưa biết.
	public CompletableFuture<Integer> heightAt(int x, int z) {
		CompletableFuture<Integer> answer = new CompletableFuture<>();
		order(() -> {
			Region region = region(x >> 9, z >> 9, false);
			short height = region == null ? Short.MIN_VALUE : region.heights[(z & 511) * Region.SIZE + (x & 511)];
			answer.complete(height == Short.MIN_VALUE ? null : (int) height);
		});
		return answer;
	}

	public int waiting() {
		synchronized (lock) {
			return scans.size() + orders.size();
		}
	}

	// Lưu hết rồi dừng, dùng lúc tắt game.
	public void close(long waitMs) {
		synchronized (lock) {
			running = false;
			scans.clear();
			lock.notifyAll();
		}
		try {
			thread.join(waitMs);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private void order(Runnable work) {
		synchronized (lock) {
			orders.add(work);
			lock.notifyAll();
		}
	}

	// ---- Luồng phụ ----

	private void run() {
		while (true) {
			Runnable order;
			LevelChunk chunk = null;
			TileKey tile = null;
			synchronized (lock) {
				order = orders.poll();
				if (order == null) {
					if (!running) {
						break;
					}
					tile = first(tileRequests);
					if (tile == null && windowReady) {
						sleeping = true;
						if (scans.isEmpty()) {
							try {
								lock.wait(1000);
							} catch (InterruptedException e) {
								break;
							}
						}
						sleeping = false;
						if (!orders.isEmpty() || !tileRequests.isEmpty()) {
							continue;
						}
					}
				}
			}
			if (order == null && tile == null) {
				chunk = nearestScan();
			}
			try {
				if (order != null) {
					order.run();
				} else if (tile != null) {
					drawTile(tile);
				} else if (chunk != null) {
					scanNow(chunk);
				} else if (!windowReady) {
					fillWindow();
				}
				if (order == null && System.currentTimeMillis() - lastSave > SAVE_EVERY_MS) {
					saveAll();
				}
			} catch (Throwable problem) {
				LOGGER.warn("Swift Map work failed", problem);
			}
		}
		saveAll();
	}

	private static TileKey first(LinkedHashSet<TileKey> requests) {
		Iterator<TileKey> iterator = requests.iterator();
		if (!iterator.hasNext()) {
			return null;
		}
		TileKey tile = iterator.next();
		iterator.remove();
		return tile;
	}

	private LevelChunk nearestScan() {
		Map.Entry<Long, Scan> best = null;
		long bestDistance = Long.MAX_VALUE;
		for (Map.Entry<Long, Scan> entry : scans.entrySet()) {
			// Chunk của thế giới vừa mở nhưng lệnh mở còn nằm chờ: để vòng sau.
			if (entry.getValue().epoch() != current) {
				continue;
			}
			long dx = ChunkPos.getX(entry.getKey()) - centerX;
			long dz = ChunkPos.getZ(entry.getKey()) - centerZ;
			if (dx * dx + dz * dz < bestDistance) {
				bestDistance = dx * dx + dz * dz;
				best = entry;
			}
		}
		return best != null && scans.remove(best.getKey(), best.getValue()) ? best.getValue().chunk() : null;
	}

	private void scanNow(LevelChunk chunk) {
		if (folder == null) {
			return;
		}
		int x = chunk.getPos().x();
		int z = chunk.getPos().z();
		try {
			ChunkScanner.scan(chunk, startY, colors, heights);
		} catch (RuntimeException busy) {
			// Game đang ghi đúng lúc đọc: bỏ qua, lần đổi khối sau sẽ quét lại.
			return;
		}
		boolean changed = region(x >> 5, z >> 5, true).put(x, z, colors, heights);
		boolean inWindow = inWindow(x, z);
		if (inWindow && (changed || slots[slot(x, z)] != key(x, z)) || changed && sendAll) {
			send(x, z);
		}
		// Bóng ở mép chunk phía nam lấy độ cao từ chunk này.
		if (changed && (inWindow(x, z + 1) && slots[slot(x, z + 1)] == key(x, z + 1) || sendAll) && known(x, z + 1)) {
			send(x, z + 1);
		}
	}

	private boolean known(int chunkX, int chunkZ) {
		Region region = region(chunkX >> 5, chunkZ >> 5, false);
		return region != null && region.heights[(chunkZ & 31) * 16 * Region.SIZE + (chunkX & 31) * 16] != Short.MIN_VALUE;
	}

	private void send(int chunkX, int chunkZ) {
		Region region = region(chunkX >> 5, chunkZ >> 5, false);
		int[] pixels = new int[256];
		if (region != null) {
			Region north = (chunkZ & 31) == 0 ? region(chunkX >> 5, (chunkZ >> 5) - 1, false) : null;
			int startX = (chunkX & 31) * 16;
			int startZ = (chunkZ & 31) * 16;
			for (int i = 0; i < 256; i++) {
				pixels[i] = region.shaded(startX + (i & 15), startZ + (i >> 4), north);
			}
		}
		if (inWindow(chunkX, chunkZ)) {
			slots[slot(chunkX, chunkZ)] = key(chunkX, chunkZ);
		}
		chunkImages.add(new ChunkImage(current, chunkX, chunkZ, pixels));
	}

	// Mỗi lần gọi lấp một ô còn thiếu gần người chơi nhất, để việc gấp hơn chen vào được.
	private void fillWindow() {
		int best = Integer.MAX_VALUE;
		int bestX = 0;
		int bestZ = 0;
		for (int dz = -WINDOW / 2; dz < WINDOW / 2; dz++) {
			for (int dx = -WINDOW / 2; dx < WINDOW / 2; dx++) {
				int x = centerX + dx;
				int z = centerZ + dz;
				if (slots[slot(x, z)] != key(x, z) && dx * dx + dz * dz < best) {
					best = dx * dx + dz * dz;
					bestX = x;
					bestZ = z;
				}
			}
		}
		if (best == Integer.MAX_VALUE || folder == null) {
			windowReady = true;
			return;
		}
		if (slots[slot(bestX, bestZ)] == EMPTY && region(bestX >> 5, bestZ >> 5, false) == null) {
			slots[slot(bestX, bestZ)] = key(bestX, bestZ);
		} else {
			send(bestX, bestZ);
		}
	}

	private void drawTile(TileKey key) {
		int[] pixels = null;
		if (key.step() == 1) {
			Region region = region(key.x(), key.z(), false);
			if (region != null) {
				Region north = region(key.x(), key.z() - 1, false);
				pixels = new int[Region.SIZE * Region.SIZE];
				for (int i = 0; i < pixels.length; i++) {
					pixels[i] = region.shaded(i & 511, i >> 9, north);
				}
			}
		} else {
			for (int i = 0; i < 16; i++) {
				int[] thumb = thumbnail(key.x() * 4 + (i & 3), key.z() * 4 + (i >> 2));
				if (thumb != null) {
					if (pixels == null) {
						pixels = new int[Region.SIZE * Region.SIZE];
					}
					for (int row = 0; row < Region.THUMB; row++) {
						System.arraycopy(thumb, row * Region.THUMB, pixels, ((i >> 2) * Region.THUMB + row) * Region.SIZE + (i & 3) * Region.THUMB, Region.THUMB);
					}
				}
			}
		}
		tiles.add(new Tile(current, key, pixels));
	}

	private int[] thumbnail(int x, int z) {
		Region loaded = regions.get(key(x, z));
		if (loaded != null) {
			return loaded.thumbnail(regions.get(key(x, z - 1)));
		}
		if (folder == null || !onDisk.contains(key(x, z))) {
			return null;
		}
		try {
			return Region.loadThumbnail(file(x, z));
		} catch (IOException problem) {
			LOGGER.warn("Cannot read map region {}, {}", x, z, problem);
			return null;
		}
	}

	private Region region(int x, int z, boolean create) {
		Region region = regions.get(key(x, z));
		if (region == null && folder != null) {
			if (onDisk.contains(key(x, z))) {
				try {
					region = Region.load(file(x, z));
				} catch (IOException problem) {
					LOGGER.warn("Cannot read map region {}, {}; it will be drawn again", x, z, problem);
					onDisk.remove(key(x, z));
				}
			}
			if (region == null && create) {
				region = new Region();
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

	private void saveAll() {
		regions.forEach(this::save);
		lastSave = System.currentTimeMillis();
	}

	private void save(long key, Region region) {
		if (!region.dirty || folder == null) {
			return;
		}
		int x = ChunkPos.getX(key);
		int z = ChunkPos.getZ(key);
		try {
			region.save(file(x, z), regions.get(key(x, z - 1)));
			onDisk.add(key);
		} catch (IOException problem) {
			LOGGER.warn("Cannot save map region {}, {}", x, z, problem);
		}
	}

	private void listRegions() {
		if (folder == null || !Files.isDirectory(folder)) {
			return;
		}
		try (DirectoryStream<Path> files = Files.newDirectoryStream(folder, "r.*.map")) {
			for (Path file : files) {
				String[] parts = file.getFileName().toString().split("\\.");
				if (parts.length == 4) {
					onDisk.add(key(Integer.parseInt(parts[1]), Integer.parseInt(parts[2])));
				}
			}
		} catch (IOException | NumberFormatException problem) {
			LOGGER.warn("Cannot list map folder {}", folder, problem);
		}
	}

	private Path file(int x, int z) {
		return folder.resolve("r." + x + "." + z + ".map");
	}

	private boolean inWindow(int x, int z) {
		int dx = x - centerX;
		int dz = z - centerZ;
		return dx >= -WINDOW / 2 && dx < WINDOW / 2 && dz >= -WINDOW / 2 && dz < WINDOW / 2;
	}

	private static int slot(int x, int z) {
		return (z & WINDOW - 1) * WINDOW + (x & WINDOW - 1);
	}

	private static long key(int x, int z) {
		return ChunkPos.pack(x, z);
	}
}
