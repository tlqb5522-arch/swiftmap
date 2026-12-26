package com.tranquoc.swiftmap.core;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.SharedConstants;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import org.jspecify.annotations.Nullable;

// Đọc các chunk đã lưu của thế giới chơi đơn để dựng bản đồ. Đọc qua đúng đường đọc của game nên không tranh tệp với game,
// chỉ đọc chứ không nạp chunk vào thế giới. Trừ lúc tạo, chỉ luồng bản đồ được đụng.
public final class WorldFiles {
	private static final int IN_FLIGHT = 4;

	private record Reading(long pos, CompletableFuture<@Nullable MapChunk> chunk) {}

	private final ServerLevel level;
	private final Path regions;
	private final int fromX;
	private final int fromZ;
	private @Nullable List<Long> waiting;
	private int next;
	private final ArrayDeque<Reading> reading = new ArrayDeque<>();

	// from: dựng từ vùng quanh chunk này ra xa.
	public WorldFiles(ServerLevel level, int fromX, int fromZ) {
		this.level = level;
		this.regions = DimensionType.getStorageFolder(level.dimension(), level.getServer().getWorldPath(LevelResource.ROOT)).resolve("region");
		this.fromX = fromX;
		this.fromZ = fromZ;
	}

	int total() {
		return waiting == null ? 0 : waiting.size();
	}

	int done() {
		return next - reading.size();
	}

	boolean finished() {
		return waiting != null && next >= waiting.size() && reading.isEmpty();
	}

	interface Skip {
		boolean skip(int x, int z);
	}

	// Chunk đọc xong tiếp theo; null = chưa có, hoặc chunk đó không dùng được.
	@Nullable MapChunk poll(Skip skip) {
		if (waiting == null) {
			waiting = list();
		}
		// Chunk đã có thì lướt qua, mỗi lượt một ít để không giữ luồng quá lâu.
		for (int looked = 0; looked < 256 && reading.size() < IN_FLIGHT && next < waiting.size(); looked++) {
			long pos = waiting.get(next++);
			if (!skip.skip(ChunkPos.getX(pos), ChunkPos.getZ(pos))) {
				reading.add(new Reading(pos, read(level, new ChunkPos(ChunkPos.getX(pos), ChunkPos.getZ(pos)))));
			}
		}
		Reading first = reading.peek();
		if (first == null || !first.chunk().isDone()) {
			return null;
		}
		reading.poll();
		return first.chunk().isCompletedExceptionally() ? null : first.chunk().join();
	}

	// Đọc một chunk đã lưu; null = chưa có hoặc chưa sinh xong.
	public static CompletableFuture<@Nullable MapChunk> read(ServerLevel level, ChunkPos pos) {
		ChunkMap storage = level.getChunkSource().chunkMap;
		return storage.read(pos).thenApplyAsync(saved -> saved.map(tag -> {
			SerializableChunkData data = SerializableChunkData.parse(level, level.palettedContainerFactory(), storage.upgradeChunkTag(tag, -1,
					ChunkMap.getChunkDataFixContextTag(level.dimension(), level.getChunkSource().getGenerator().getTypeNameForDataFixer()),
					SharedConstants.getCurrentVersion().dataVersion().version()));
			return data == null || data.chunkStatus() != ChunkStatus.FULL ? null : (MapChunk) new SavedChunk(data, level.getMinY(), level.getHeight());
		}).orElse(null), READER);
	}

	// Một luồng riêng ưu tiên thấp, không chen vào các luồng nạp chunk của game.
	static final java.util.concurrent.Executor READER = java.util.concurrent.Executors.newSingleThreadExecutor(work -> {
		Thread thread = new Thread(work, "Swift Map reader");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	});

	// 4 KB đầu mỗi tệp vùng ghi chỗ của 1.024 chunk; số 0 là chưa có.
	private List<Long> list() {
		List<Long> found = new ArrayList<>();
		if (Files.isDirectory(regions)) {
			try (DirectoryStream<Path> files = Files.newDirectoryStream(regions, "r.*.mca")) {
				for (Path file : files) {
					String[] parts = file.getFileName().toString().split("\\.");
					if (parts.length != 4) {
						continue;
					}
					try (DataInputStream in = new DataInputStream(Files.newInputStream(file))) {
						int x = Integer.parseInt(parts[1]) * 32;
						int z = Integer.parseInt(parts[2]) * 32;
						java.nio.IntBuffer places = java.nio.ByteBuffer.wrap(in.readNBytes(4096)).asIntBuffer();
						for (int i = 0; i < places.limit(); i++) {
							if (places.get(i) != 0) {
								found.add(ChunkPos.pack(x + (i & 31), z + (i >> 5)));
							}
						}
					} catch (IOException | NumberFormatException ignored) {
						// Tệp lạ hoặc game đang ghi: bỏ qua, lần dựng sau sẽ có.
					}
				}
			} catch (IOException problem) {
				MapWorker.LOGGER.warn("Cannot list {}", regions, problem);
			}
		}
		// Gần trước xa sau, nhưng xong hẳn một vùng 512 khối rồi mới sang vùng khác để khỏi mở đi mở lại tệp bản đồ.
		found.sort(Comparator.comparingLong((Long pos) -> {
			long dx = (ChunkPos.getX(pos) >> 5) * 32L + 16 - fromX;
			long dz = (ChunkPos.getZ(pos) >> 5) * 32L + 16 - fromZ;
			return dx * dx + dz * dz;
		}).thenComparingLong(pos -> ChunkPos.pack(ChunkPos.getX(pos) >> 5, ChunkPos.getZ(pos) >> 5)));
		return found;
	}
}
