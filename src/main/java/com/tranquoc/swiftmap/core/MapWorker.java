package com.tranquoc.swiftmap.core;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// Mọi việc nặng (quét chunk, đọc ghi đĩa, ghép ảnh) nằm hết ở một luồng ưu tiên thấp. Luồng chính chỉ gửi yêu cầu và nhận ảnh xong.
public final class MapWorker {
	static final Logger LOGGER = LoggerFactory.getLogger("swiftmap");
	// Bản đồ nhỏ là một ảnh 512x512 cuộn vòng: chunk (x, z) luôn nằm ở ô (x & 31, z & 31).
	public static final int WINDOW = 32;
	private static final long SAVE_EVERY_MS = 30_000;
	private static final long EMPTY = Long.MIN_VALUE;

	// Một chunk đã tô xong, 256 điểm ABGR. epoch: số hiệu bản đồ nhỏ, view: số hiệu bản đồ lớn; 0 = không dành cho bên đó.
	public record ChunkImage(int epoch, int view, int chunkX, int chunkZ, int[] pixels) {}

	// Một ô bản đồ lớn 512x512 điểm. step 1: mỗi điểm một khối; step 4: mỗi điểm 4 khối. pixels null = chưa khám phá.
	public record TileKey(int step, int x, int z) {}

	private record Scan(int epoch, LevelChunk chunk) {}

	public record Tile(int view, TileKey key, int @Nullable [] pixels) {}

	// Tiến độ dựng bản đồ từ tệp thế giới.
	public record Progress(Layer layer, int done, int total) {}

	public final ConcurrentLinkedQueue<ChunkImage> chunkImages = new ConcurrentLinkedQueue<>();
	public final ConcurrentLinkedQueue<Tile> tiles = new ConcurrentLinkedQueue<>();

	private final Object lock = new Object();
	private final ArrayDeque<Runnable> orders = new ArrayDeque<>();
	// Không khóa chung với luồng phụ: lúc vào game có cả nghìn chunk đến cùng lúc, luồng chính không được đứng chờ.
	private final ConcurrentHashMap<Long, Scan> scans = new ConcurrentHashMap<>();
	private volatile boolean sleeping;
	private final LinkedHashSet<TileKey> tileRequests = new LinkedHashSet<>();
	private volatile int epoch;
	private int views;
	private volatile @Nullable Progress progress;
	private boolean running = true;
	private final Thread thread;

	// Từ đây trở xuống chỉ luồng phụ được đụng.
	private final Map<Path, Store> stores = new HashMap<>();
	// Lớp bản đồ nhỏ đang vẽ, mặt đất phía trên khi đang ở trong hang, lớp bản đồ lớn đang xem.
	private @Nullable Store live;
	private @Nullable Store above;
	private @Nullable Store view;
	private int current;
	private int currentView;
	private @Nullable WorldFiles files;
	private @Nullable Store filesStore;
	private long restUntil;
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

	public int open(@Nullable Layer layer) {
		return open(layer, null);
	}

	// Đổi lớp bản đồ nhỏ đang vẽ. layer null = rời thế giới. surface: ở trong hang thì vẫn vẽ tiếp mặt đất vào lớp này.
	// Trả về số hiệu; ảnh mang số cũ thì bỏ.
	public int open(@Nullable Layer layer, @Nullable Layer surface) {
		synchronized (lock) {
			int next = ++epoch;
			scans.clear();
			orders.add(() -> {
				live = store(layer);
				above = store(surface);
				current = next;
				if (layer == null) {
					stopFiles();
					view = null;
				}
				closeUnused();
				Arrays.fill(slots, EMPTY);
				windowReady = false;
			});
			lock.notifyAll();
			return next;
		}
	}

	// Đổi mùa đang tô (SeasonColors): bản đồ nhỏ tự vẽ lại dần, bản đồ lớn thì phải xin lại các ô.
	public void season(int season) {
		order(() -> {
			SeasonColors.current = season;
			Arrays.fill(slots, EMPTY);
			windowReady = false;
		});
	}

	// Đổi lớp bản đồ lớn đang xem, null = đóng bản đồ lớn. Trả về số hiệu của các ô.
	public int view(@Nullable Layer layer) {
		synchronized (lock) {
			int next = ++views;
			tileRequests.clear();
			orders.add(() -> {
				view = store(layer);
				currentView = layer == null ? 0 : next;
				closeUnused();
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

	// Độ cao mặt đất của lớp đang xem trên bản đồ lớn, null nếu chưa biết.
	public CompletableFuture<@Nullable Integer> heightAt(int x, int z) {
		CompletableFuture<@Nullable Integer> answer = new CompletableFuture<>();
		order(() -> {
			Store store = view != null ? view : live;
			Region region = store == null ? null : store.region(x >> 9, z >> 9, false);
			short height = region == null ? Short.MIN_VALUE : region.heights[(z & 511) * Region.SIZE + (x & 511)];
			answer.complete(height == Short.MIN_VALUE ? null : (int) height);
		});
		return answer;
	}

	// Các vùng 512x512 đã có trên lớp bản đồ lớn đang xem.
	public CompletableFuture<long[]> regions() {
		CompletableFuture<long[]> answer = new CompletableFuture<>();
		order(() -> answer.complete(view == null ? new long[0] : view.keys()));
		return answer;
	}

	// Chunk nào của vùng đã được vẽ (z * 32 + x).
	public CompletableFuture<BitSet> knownChunks(int regionX, int regionZ) {
		CompletableFuture<BitSet> answer = new CompletableFuture<>();
		order(() -> {
			BitSet known = new BitSet(1024);
			Region region = view == null ? null : view.region(regionX, regionZ, false);
			for (int i = 0; region != null && i < 1024; i++) {
				known.set(i, region.known(i & 31, i >> 5));
			}
			answer.complete(known);
		});
		return answer;
	}

	// Dựng một lớp từ các chunk đã lưu của thế giới; chunk đã có trên bản đồ thì bỏ qua. world null = dừng.
	public void build(Layer layer, @Nullable WorldFiles world) {
		progress = world == null ? null : new Progress(layer, 0, 0);
		order(() -> {
			stopFiles();
			if (world != null && live != null) {
				files = world;
				filesStore = store(layer);
				progress = new Progress(layer, 0, 0);
			}
			closeUnused();
		});
	}

	public @Nullable Progress progress() {
		return progress;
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
								// Đang dựng từ tệp thì chỉ chợp mắt, còn lại ngủ tới khi có việc.
								long wait = files == null ? 1000 : Math.clamp(restUntil - System.currentTimeMillis(), 0, 1000);
								if (wait > 0) {
									lock.wait(wait);
								}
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
					MapChunk map = MapChunk.of(chunk);
					paint(live, map);
					paint(above, map);
				} else if (!windowReady) {
					fillWindow();
				} else if (files != null && System.currentTimeMillis() >= restUntil) {
					buildStep();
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

	private static @Nullable TileKey first(LinkedHashSet<TileKey> requests) {
		Iterator<TileKey> iterator = requests.iterator();
		if (!iterator.hasNext()) {
			return null;
		}
		TileKey tile = iterator.next();
		iterator.remove();
		return tile;
	}

	private @Nullable Store store(@Nullable Layer layer) {
		return layer == null ? null : stores.computeIfAbsent(layer.folder(), folder -> new Store(layer));
	}

	// Lớp không ai dùng nữa thì lưu rồi bỏ khỏi bộ nhớ.
	private void closeUnused() {
		stores.values().removeIf(store -> {
			if (store == live || store == above || store == view || store == filesStore) {
				return false;
			}
			store.saveAll();
			return true;
		});
	}

	private @Nullable LevelChunk nearestScan() {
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

	private void paint(@Nullable Store store, MapChunk chunk) {
		if (store == null) {
			return;
		}
		int x = chunk.x();
		int z = chunk.z();
		try {
			ChunkScanner.scan(chunk, store.layer, colors, heights);
		} catch (RuntimeException busy) {
			// Game đang ghi đúng lúc đọc: bỏ qua, lần đổi khối sau sẽ quét lại.
			return;
		}
		boolean changed = store.region(x >> 5, z >> 5, true).put(x, z, colors, heights);
		boolean window = store == live && inWindow(x, z) && (changed || slots[slot(x, z)] != key(x, z));
		boolean big = store == view && changed;
		if (window || big) {
			send(store, x, z, window, big);
		}
		// Bóng ở mép chunk phía nam lấy độ cao từ chunk này.
		boolean windowSouth = changed && store == live && inWindow(x, z + 1) && slots[slot(x, z + 1)] == key(x, z + 1);
		if ((windowSouth || big) && store.known(x, z + 1)) {
			send(store, x, z + 1, windowSouth, big);
		}
	}

	private void send(Store store, int chunkX, int chunkZ, boolean window, boolean big) {
		Region region = store.region(chunkX >> 5, chunkZ >> 5, false);
		int[] pixels = new int[256];
		if (region != null) {
			Region north = (chunkZ & 31) == 0 ? store.region(chunkX >> 5, (chunkZ >> 5) - 1, false) : null;
			int startX = (chunkX & 31) * 16;
			int startZ = (chunkZ & 31) * 16;
			for (int i = 0; i < 256; i++) {
				pixels[i] = region.shaded(startX + (i & 15), startZ + (i >> 4), north);
			}
		}
		if (window) {
			slots[slot(chunkX, chunkZ)] = key(chunkX, chunkZ);
		}
		chunkImages.add(new ChunkImage(window ? current : 0, big ? currentView : 0, chunkX, chunkZ, pixels));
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
		if (best == Integer.MAX_VALUE || live == null) {
			windowReady = true;
			return;
		}
		if (slots[slot(bestX, bestZ)] == EMPTY && live.region(bestX >> 5, bestZ >> 5, false) == null) {
			slots[slot(bestX, bestZ)] = key(bestX, bestZ);
		} else {
			send(live, bestX, bestZ, true, false);
		}
	}

	private void drawTile(TileKey key) {
		if (view == null) {
			return;
		}
		int[] pixels = null;
		if (key.step() == 1) {
			Region region = view.region(key.x(), key.z(), false);
			if (region != null) {
				Region north = view.region(key.x(), key.z() - 1, false);
				pixels = new int[Region.SIZE * Region.SIZE];
				for (int i = 0; i < pixels.length; i++) {
					pixels[i] = region.shaded(i & 511, i >> 9, north);
				}
			}
		} else {
			for (int i = 0; i < 16; i++) {
				int[] thumb = view.thumbnail(key.x() * 4 + (i & 3), key.z() * 4 + (i >> 2));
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
		tiles.add(new Tile(currentView, key, pixels));
	}

	// Mỗi lần gọi tô nhiều nhất một chunk đọc từ đĩa, rồi nghỉ lâu bằng lúc làm để máy còn chỗ chạy game.
	private void buildStep() {
		WorldFiles world = Objects.requireNonNull(files);
		Store store = Objects.requireNonNull(filesStore);
		long start = System.nanoTime();
		MapChunk chunk = world.poll(store::sorted);
		if (chunk != null && !store.sorted(chunk.x(), chunk.z())) {
			paint(store, chunk);
		}
		progress = new Progress(store.layer, world.done(), world.total());
		if (world.finished()) {
			stopFiles();
			store.saveAll();
			closeUnused();
			return;
		}
		restUntil = System.currentTimeMillis() + Math.clamp((System.nanoTime() - start) / 1_000_000, 1, 50);
	}

	private void stopFiles() {
		files = null;
		filesStore = null;
		progress = null;
	}

	private void saveAll() {
		stores.values().forEach(Store::saveAll);
		lastSave = System.currentTimeMillis();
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
