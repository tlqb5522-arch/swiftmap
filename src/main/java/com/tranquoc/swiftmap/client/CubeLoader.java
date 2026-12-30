package com.tranquoc.swiftmap.client;

import com.tranquoc.swiftmap.core.MapChunk;
import com.tranquoc.swiftmap.core.WorldFiles;
import com.tranquoc.swiftmap.core.cube.CubeColumn;
import com.tranquoc.swiftmap.core.cube.CubeVolume;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.jspecify.annotations.Nullable;

// Nạp các chunk quanh chỗ đang xem cho chế độ 3D, gần trước xa sau. Chunk đang mở thì lấy ngay trong game, xa hơn thì đọc tệp
// thế giới (chơi đơn). Chỉ chunk đã sinh ra mới có, nên chỗ chưa đi tới thì vẫn trống. Mọi hàm chạy ở luồng game.
final class CubeLoader {
	private static final int IN_FLIGHT = 12;
	// Tâm lệch quá chừng này chunk thì dời khu vực theo.
	private static final int SLACK = 2;

	private final ResourceKey<Level> dimension;
	private final @Nullable ServerLevel server;
	private final CubeKinds kinds = new CubeKinds();
	private final int minY;
	private final int height;
	private final boolean ceiling;
	private final Map<Long, Optional<CubeColumn>> done = new HashMap<>();
	private final Map<Long, CompletableFuture<@Nullable CubeColumn>> reading = new HashMap<>();
	private List<Long> waiting = new ArrayList<>();
	private int next;
	private int radius;
	private CubeVolume volume;

	CubeLoader(ResourceKey<Level> dimension, int blockX, int blockZ, int radius) {
		this.dimension = dimension;
		this.server = MapSession.saved(dimension);
		Level level = server != null ? server : Minecraft.getInstance().level;
		this.minY = level.getMinY();
		this.height = level.getHeight();
		this.ceiling = level.dimensionType().hasCeiling();
		this.radius = radius;
		move(blockX >> 4, blockZ >> 4);
	}

	CubeVolume volume() {
		return volume;
	}

	int total() {
		return waiting.size();
	}

	int ready() {
		return next - reading.size();
	}

	// Trả về true nếu khu vực vừa dời.
	boolean center(int blockX, int blockZ, int radius) {
		int x = blockX >> 4;
		int z = blockZ >> 4;
		int nowX = volume.chunkX + this.radius;
		int nowZ = volume.chunkZ + this.radius;
		if (radius == this.radius && Math.abs(x - nowX) <= SLACK && Math.abs(z - nowZ) <= SLACK) {
			return false;
		}
		this.radius = radius;
		move(x, z);
		return true;
	}

	private void move(int centerX, int centerZ) {
		volume = new CubeVolume(minY, height, centerX - radius, centerZ - radius, radius * 2 + 1, ceiling);
		List<int[]> order = new ArrayList<>();
		for (int z = -radius; z <= radius; z++) {
			for (int x = -radius; x <= radius; x++) {
				order.add(new int[] {x, z});
			}
		}
		order.sort(java.util.Comparator.comparingInt(at -> at[0] * at[0] + at[1] * at[1]));
		waiting = new ArrayList<>(order.size());
		for (int[] at : order) {
			long pos = ChunkPos.pack(centerX + at[0], centerZ + at[1]);
			Optional<CubeColumn> have = done.get(pos);
			if (have != null) {
				volume.put(centerX + at[0], centerZ + at[1], have.orElse(null));
			} else if (!reading.containsKey(pos)) {
				waiting.add(pos);
			}
		}
		next = 0;
		// Giữ thêm một vành quanh khu vực, xa hơn thì bỏ cho nhẹ bộ nhớ.
		done.keySet().removeIf(pos -> Math.abs(ChunkPos.getX(pos) - centerX) > radius + 6 || Math.abs(ChunkPos.getZ(pos) - centerZ) > radius + 6);
	}

	// Trả về true nếu vừa có thêm chunk để vẽ.
	boolean tick() {
		boolean added = false;
		for (Iterator<Map.Entry<Long, CompletableFuture<@Nullable CubeColumn>>> all = reading.entrySet().iterator(); all.hasNext();) {
			Map.Entry<Long, CompletableFuture<@Nullable CubeColumn>> one = all.next();
			if (one.getValue().isDone()) {
				CubeColumn column = one.getValue().isCompletedExceptionally() ? null : one.getValue().join();
				if (one.getValue().isCompletedExceptionally()) {
					SwiftMapClient.LOGGER.warn("Cannot read chunk {} {}", ChunkPos.getX(one.getKey()), ChunkPos.getZ(one.getKey()), one.getValue().exceptionNow());
				}
				done.put(one.getKey(), Optional.ofNullable(column));
				volume.put(ChunkPos.getX(one.getKey()), ChunkPos.getZ(one.getKey()), column);
				added |= column != null;
				all.remove();
			}
		}
		while (reading.size() < IN_FLIGHT && next < waiting.size()) {
			long pos = waiting.get(next++);
			reading.put(pos, read(ChunkPos.getX(pos), ChunkPos.getZ(pos)));
		}
		return added;
	}

	private CompletableFuture<@Nullable CubeColumn> read(int x, int z) {
		ClientLevel level = Minecraft.getInstance().level;
		LevelChunk open = level == null || !level.dimension().equals(dimension) ? null : level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
		CompletableFuture<@Nullable MapChunk> chunk = open != null ? CompletableFuture.completedFuture(MapChunk.of(open))
				: server != null ? WorldFiles.read(server, new ChunkPos(x, z)) : CompletableFuture.completedFuture(null);
		return chunk.thenApplyAsync(found -> found == null ? null : CubeColumn.of(found, minY, height, kinds), CubeRenderer.WORKERS);
	}
}
