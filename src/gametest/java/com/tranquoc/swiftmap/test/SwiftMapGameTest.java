package com.tranquoc.swiftmap.test;

import com.tranquoc.swiftmap.core.ChunkScanner;
import com.tranquoc.swiftmap.core.MapWorker;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;

public class SwiftMapGameTest {
	// Quét, gửi ảnh, lưu ra đĩa rồi mở lại phải ra đúng ảnh cũ.
	@GameTest
	public void savesAndReloads(GameTestHelper helper) throws Exception {
		LevelChunk chunk = helper.getLevel().getChunkAt(helper.absolutePos(BlockPos.ZERO));
		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				helper.getLevel().setBlockAndUpdate(chunk.getPos().getWorldPosition().offset(x, 200 + (x & 3), z), (z & 1) == 0 ? Blocks.STONE.defaultBlockState() : Blocks.REDSTONE_BLOCK.defaultBlockState());
			}
		}
		int cx = chunk.getPos().x();
		int cz = chunk.getPos().z();
		Path folder = Files.createTempDirectory("swiftmap");
		MapWorker worker = new MapWorker();
		int epoch = worker.open(folder, ChunkScanner.SURFACE);
		worker.center(cx, cz);
		worker.scan(chunk);
		int[] first = waitFor(worker, epoch, cx, cz);
		for (int pixel : first) {
			helper.assertTrue(pixel >>> 24 == 255, "Điểm chưa được tô");
		}
		helper.assertTrue(first[0] != first[16], "Hai loại khối phải khác màu");
		helper.assertTrue(first[16 * 2 + 1] != 0, "Thiếu màu");
		worker.close(5000);
		helper.assertTrue(Files.exists(folder.resolve("r." + (cx >> 5) + "." + (cz >> 5) + ".map")), "Chưa lưu ra đĩa");

		MapWorker again = new MapWorker();
		int next = again.open(folder, ChunkScanner.SURFACE);
		again.center(cx, cz);
		int[] second = waitFor(again, next, cx, cz);
		helper.assertTrue(java.util.Arrays.equals(first, second), "Mở lại ra ảnh khác");
		again.requestTile(new MapWorker.TileKey(4, cx >> 7, cz >> 7));
		again.requestTile(new MapWorker.TileKey(1, cx >> 5, cz >> 5));
		Map<Integer, int[]> tiles = new HashMap<>();
		for (int i = 0; i < 300 && tiles.size() < 2; i++) {
			MapWorker.Tile tile = again.tiles.poll();
			if (tile == null) {
				Thread.sleep(10);
			} else {
				tiles.put(tile.key().step(), tile.pixels());
			}
		}
		helper.assertTrue(tiles.get(1) != null && tiles.get(1)[(cz & 31) * 16 * 512 + (cx & 31) * 16] == first[0], "Ô bản đồ lớn sai");
		helper.assertTrue(tiles.get(4) != null && tiles.get(4)[((cz & 127) * 4) * 512 + (cx & 127) * 4] != 0, "Ô thu nhỏ trống");
		Integer height = again.heightAt(cx * 16 + 2, cz * 16).get();
		helper.assertTrue(height != null && height == 202, "Độ cao sai: " + height);
		// Đổi thế giới: ảnh cũ không được lẫn sang, thế giới mới phải trống.
		int other = again.open(Files.createTempDirectory("swiftmap2"), ChunkScanner.SURFACE);
		Thread.sleep(200);
		for (MapWorker.ChunkImage image; (image = again.chunkImages.poll()) != null;) {
			helper.assertTrue(image.epoch() != other || image.pixels()[0] == 0, "Lẫn ảnh thế giới cũ");
		}
		again.close(5000);
		helper.succeed();
	}

	private static int[] waitFor(MapWorker worker, int epoch, int cx, int cz) throws InterruptedException {
		int[] found = null;
		for (int i = 0; i < 100; i++) {
			for (MapWorker.ChunkImage image; (image = worker.chunkImages.poll()) != null;) {
				if (image.epoch() == epoch && image.chunkX() == cx && image.chunkZ() == cz && image.pixels()[0] != 0) {
					found = image.pixels();
				}
			}
			if (found != null) {
				return found;
			}
			Thread.sleep(20);
		}
		throw new IllegalStateException("Không nhận được ảnh chunk");
	}
}
