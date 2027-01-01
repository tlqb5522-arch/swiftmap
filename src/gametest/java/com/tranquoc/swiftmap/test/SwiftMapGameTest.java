package com.tranquoc.swiftmap.test;

import com.tranquoc.swiftmap.client.Waypoints;
import com.tranquoc.swiftmap.client.XaeroPoints;
import com.tranquoc.swiftmap.core.CaveNames;
import com.tranquoc.swiftmap.core.MapChunk;
import com.tranquoc.swiftmap.core.WorldMark;
import com.tranquoc.swiftmap.core.Layer;
import com.tranquoc.swiftmap.core.MapWorker;
import com.tranquoc.swiftmap.core.SeasonColors;
import com.tranquoc.swiftmap.core.WorldFiles;
import com.tranquoc.swiftmap.core.cube.CubeColumn;
import com.tranquoc.swiftmap.core.cube.CubeKind;
import com.tranquoc.swiftmap.core.cube.CubeView;
import com.tranquoc.swiftmap.core.cube.CubeVolume;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

public class SwiftMapGameTest {
	// Quét, gửi ảnh, lưu ra đĩa rồi mở lại phải ra đúng ảnh cũ.
	// Các bài thử đứng cạnh nhau theo trục X và cùng đặt khối, nên mỗi bài lấy một chunk riêng theo trục Z.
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
		int epoch = worker.open(Layer.surface(folder));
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
		int next = again.open(Layer.surface(folder));
		again.center(cx, cz);
		int[] second = waitFor(again, next, cx, cz);
		helper.assertTrue(java.util.Arrays.equals(first, second), "Mở lại ra ảnh khác");
		int view = again.view(Layer.surface(folder));
		again.requestTile(new MapWorker.TileKey(4, cx >> 7, cz >> 7));
		again.requestTile(new MapWorker.TileKey(1, cx >> 5, cz >> 5));
		Map<Integer, int[]> tiles = new HashMap<>();
		for (int i = 0; i < 300 && tiles.size() < 2; i++) {
			MapWorker.Tile tile = again.tiles.poll();
			if (tile == null) {
				Thread.sleep(10);
			} else {
				helper.assertTrue(tile.view() == view, "Sai số hiệu bản đồ lớn");
				tiles.put(tile.key().step(), tile.pixels());
			}
		}
		helper.assertTrue(tiles.get(1) != null && tiles.get(1)[(cz & 31) * 16 * 512 + (cx & 31) * 16] == first[0], "Ô bản đồ lớn sai");
		helper.assertTrue(tiles.get(4) != null && tiles.get(4)[((cz & 127) * 4) * 512 + (cx & 127) * 4] != 0, "Ô thu nhỏ trống");
		Integer height = again.heightAt(cx * 16 + 2, cz * 16).get();
		helper.assertTrue(height != null && height == 202, "Độ cao sai: " + height);
		// Đổi thế giới: ảnh cũ không được lẫn sang, thế giới mới phải trống.
		int other = again.open(Layer.surface(Files.createTempDirectory("swiftmap2")));
		Thread.sleep(200);
		for (MapWorker.ChunkImage image; (image = again.chunkImages.poll()) != null;) {
			helper.assertTrue(image.epoch() != other || image.pixels()[0] == 0, "Lẫn ảnh thế giới cũ");
		}
		again.close(5000);
		helper.succeed();
	}

	// Trong hang: thấy nền hang, không thấy mặt đất; mặt đất vẫn được vẽ tiếp vào lớp riêng.
	@GameTest
	public void drawsCavesAndSurfaceTogether(GameTestHelper helper) throws Exception {
		LevelChunk chunk = helper.getLevel().getChunkAt(helper.absolutePos(new BlockPos(0, 0, 64)));
		BlockPos corner = chunk.getPos().getWorldPosition();
		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				for (int y = 126; y < 164; y++) {
					// Hang rộng nửa chunk, nền Đá đỏ ở Y 140; nửa còn lại toàn đá.
					boolean open = x < 8 && y > 140 && y < 146;
					helper.getLevel().setBlockAndUpdate(corner.offset(x, y, z), open ? Blocks.AIR.defaultBlockState()
							: x < 8 && y == 140 ? Blocks.REDSTONE_BLOCK.defaultBlockState() : Blocks.STONE.defaultBlockState());
				}
			}
		}
		int cx = chunk.getPos().x();
		int cz = chunk.getPos().z();
		Path folder = Files.createTempDirectory("swiftmap");
		MapWorker worker = new MapWorker();
		int epoch = worker.open(Layer.cave(folder, 4), Layer.surface(folder));
		worker.center(cx, cz);
		worker.scan(chunk);
		int[] cave = waitFor(worker, epoch, cx, cz);
		helper.assertTrue((cave[0] & 255) > (cave[0] >> 8 & 255) * 2, "Nền hang phải đỏ");
		helper.assertTrue(cave[12] == 0, "Chỗ toàn đá phải để trống");
		epoch = worker.open(Layer.surface(folder));
		int[] surface = waitFor(worker, epoch, cx, cz);
		helper.assertTrue(surface[0] != cave[0] && surface[12] == surface[2], "Mặt đất phải là đá");
		worker.close(5000);
		MapChunk map = MapChunk.of(chunk);
		helper.assertTrue(CaveNames.covered(map, corner.getX(), corner.getY() + 140, corner.getZ()), "Nền hang phải tính là dưới đất");
		helper.assertTrue(!CaveNames.covered(map, corner.getX(), corner.getY() + 163, corner.getZ()), "Mặt đất thì không");
		helper.assertTrue(Files.exists(folder.resolve("cave4").resolve("r." + (cx >> 5) + "." + (cz >> 5) + ".map")), "Chưa lưu tầng hang");
		helper.succeed();
	}

	// Dựng từ tệp thế giới phải ra đúng như quét chunk đang mở.
	@GameTest(maxTicks = 400)
	public void buildsFromSavedWorld(GameTestHelper helper) throws Exception {
		LevelChunk chunk = helper.getLevel().getChunkAt(helper.absolutePos(new BlockPos(0, 0, 128)));
		for (int i = 0; i < 256; i++) {
			helper.getLevel().setBlockAndUpdate(chunk.getPos().getWorldPosition().offset(i & 15, 180 + i % 5, i >> 4),
					(i % 3 == 0 ? Blocks.GRASS_BLOCK : i % 3 == 1 ? Blocks.WATER : Blocks.OAK_LEAVES).defaultBlockState());
		}
		int cx = chunk.getPos().x();
		int cz = chunk.getPos().z();
		MapWorker live = new MapWorker();
		int epoch = live.open(Layer.surface(Files.createTempDirectory("swiftmap")));
		live.center(cx, cz);
		live.scan(chunk);
		int[] expected = waitFor(live, epoch, cx, cz);
		live.close(5000);
		helper.getLevel().getServer().saveAllChunks(true, true, true);

		Layer layer = Layer.surface(Files.createTempDirectory("swiftmap"));
		MapWorker worker = new MapWorker();
		int next = worker.open(layer);
		worker.center(cx, cz);
		worker.build(layer, new WorldFiles(helper.getLevel(), cx, cz));
		long start = System.currentTimeMillis();
		while (worker.progress() != null && System.currentTimeMillis() - start < 60_000) {
			Thread.sleep(20);
		}
		helper.assertTrue(worker.progress() == null, "Dựng mãi không xong");
		int[] built = waitFor(worker, next, cx, cz);
		// Hàng đầu đổ bóng theo chunk phía bắc, bản quét một chunk không có nên bỏ qua.
		for (int i = 16; i < 256; i++) {
			helper.assertTrue(built[i] == expected[i], "Lệch ở điểm " + i);
		}
		worker.close(5000);
		helper.succeed();
	}

	@GameTest
	public void readsXaeroWaypoints(GameTestHelper helper) throws Exception {
		Path game = Files.createTempDirectory("swiftmap");
		Path world = game.resolve("xaero/minimap/The gioi%us%1");
		Files.createDirectories(world.resolve("dim%0"));
		Files.createDirectories(world.resolve("dim%-1"));
		Files.createDirectories(world.resolve("dim%some_mod$deep%place"));
		Files.writeString(world.resolve("dim%0/mw$default_1.txt"), """
				sets:gui.xaero_default
				#
				#waypoint:name:initials:x:y:z:color:disabled:type:set:rotate_on_tp:tp_yaw:visibility_type:destination
				#
				waypoint:Nhà§§ chính:N:10:70:-20:10:false:0:gui.xaero_default:false:0:0:false
				waypoint:gui.xaero_deathpoint:D:1:2:3:0:false:1:gui.xaero_default:false:0:0:false
				waypoint:Mỏ:M:5:~:6:0:true:0:gui.xaero_default:false:0:0:false
				""");
		Files.writeString(world.resolve("dim%-1/waypoints.txt"), "waypoint:Cổng:C:1:90:2:4:false:0:gui.xaero_default:false:0:0:false\nwaypoint:hong:x\n");
		Files.writeString(world.resolve("dim%some_mod$deep%place/waypoints.txt"), "waypoint:Sâu:S:1:9:2:4:false:0:gui.xaero_default:false:0:0:false\n");
		helper.assertTrue(world.equals(XaeroPoints.folder(game, "The gioi_1", false)), "Không tìm ra thư mục Xaero");
		helper.assertTrue(XaeroPoints.folder(game, "The gioi 2", false) == null, "Nhận nhầm thế giới");
		List<Waypoints.Waypoint> points = XaeroPoints.read(world);
		helper.assertTrue(points.size() == 4, "Phải đọc ra 4 điểm, có " + points.size());
		Map<String, Waypoints.Waypoint> byName = new HashMap<>();
		points.forEach(point -> byName.put(point.name, point));
		Waypoints.Waypoint home = byName.get("Nhà: chính");
		helper.assertTrue(home != null && home.x == 10 && home.y == 70 && home.z == -20 && home.shown && home.color == 0x55FF55 && home.dimension.equals("minecraft:overworld"), "Sai điểm nhà");
		helper.assertTrue(!byName.get("Mỏ").shown && byName.get("Mỏ").color == 0xFFFFFF, "Sai điểm mỏ");
		helper.assertTrue(byName.get("Cổng").dimension.equals("minecraft:the_nether") && byName.get("Sâu").dimension.equals("some_mod:deep/place"), "Sai chiều không gian");
		helper.succeed();
	}

	// Mùa Thu, Đông tô lại đúng cỏ và chỗ phủ tuyết mùa; đá để trần thì không đổi. Tuyết mùa không được lưu thành màu trắng.
	@GameTest
	public void recolorsBySeason(GameTestHelper helper) throws Exception {
		LevelChunk chunk = helper.getLevel().getChunkAt(helper.absolutePos(new BlockPos(0, 0, 192)));
		BlockPos corner = chunk.getPos().getWorldPosition().offset(0, 200, 0);
		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				helper.getLevel().setBlockAndUpdate(corner.offset(x, 0, z), x < 8 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.STONE.defaultBlockState());
				if (x >= 12) {
					helper.getLevel().setBlockAndUpdate(corner.offset(x, 1, z), Blocks.SNOW.defaultBlockState());
				}
			}
		}
		int cx = chunk.getPos().x();
		int cz = chunk.getPos().z();
		Path folder = Files.createTempDirectory("swiftmap");
		MapWorker worker = new MapWorker();
		int epoch = worker.open(Layer.surface(folder));
		worker.center(cx, cz);
		worker.scan(chunk);
		try {
			int[] plain = waitFor(worker, epoch, cx, cz);
			helper.assertTrue(plain[16 + 9] == plain[16 + 13], "Tuyết mùa bị lưu thành màu trắng");
			worker.season(SeasonColors.AUTUMN);
			int[] autumn = waitFor(worker, epoch, cx, cz);
			helper.assertTrue(autumn[16 + 2] != plain[16 + 2] && autumn[16 + 9] == plain[16 + 9], "Mùa Thu tô sai");
			worker.season(SeasonColors.WINTER);
			int[] winter = waitFor(worker, epoch, cx, cz);
			helper.assertTrue(winter[16 + 13] != plain[16 + 13] && winter[16 + 9] == plain[16 + 9], "Mùa Đông tô sai");
			worker.close(5000);
			worker = new MapWorker();
			epoch = worker.open(Layer.surface(folder));
			worker.season(SeasonColors.NONE);
			worker.center(cx, cz);
			helper.assertTrue(java.util.Arrays.equals(plain, waitFor(worker, epoch, cx, cz)), "Hết mùa không trở lại màu gốc");
		} finally {
			worker.season(SeasonColors.NONE);
			worker.close(5000);
		}
		helper.succeed();
	}

	@GameTest
	public void newWorldWithTheSameName(GameTestHelper helper) throws Exception {
		Path game = Files.createTempDirectory("swiftmap");
		Path map = Files.createDirectories(game.resolve("swiftmap/local_New World"));
		Path points = map.resolve("waypoints.json");
		Path old = game.resolve("swiftmap/old/local_New World/waypoints.json");
		Files.writeString(points, "1");
		// Thế giới có từ trước khi có mã: nhận luôn bản đồ đang có.
		Path world = Files.createDirectories(game.resolve("saves/1"));
		helper.assertFalse(WorldMark.claim(world, map, 90000), "Bản đồ của thế giới cũ không được mất");
		helper.assertFalse(WorldMark.claim(world, map, 90100), "Vào lại vẫn là thế giới đó");
		helper.assertTrue(Files.exists(points), "Mất điểm đánh dấu");
		// Tạo thế giới mới trùng tên.
		Path second = Files.createDirectories(game.resolve("saves/2"));
		helper.assertTrue(WorldMark.claim(second, map, 3), "Thế giới mới phải có bản đồ mới");
		helper.assertFalse(Files.exists(points), "Còn điểm của thế giới trước");
		helper.assertTrue(Files.readString(old).equals("1"), "Bản đồ cũ phải được cất đi");
		Files.writeString(points, "2");
		helper.assertFalse(WorldMark.claim(second, map, 10), "Vào lại ngay vẫn là thế giới đó");
		// Mang thế giới đầu về lại: mã khác nhau.
		helper.assertTrue(WorldMark.claim(world, map, 90200), "Mã khác thì là thế giới khác");
		helper.assertTrue(Files.readString(old).equals("2") && !Files.exists(points), "Chỉ giữ bản cất gần nhất");
		// Chưa từng có bản đồ.
		helper.assertFalse(WorldMark.claim(Files.createDirectories(game.resolve("saves/3")), game.resolve("swiftmap/local_3"), 0), "Không có gì để cất");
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

	// Chế độ 3D: nhìn thẳng xuống, lát cắt ở đâu thì thấy khối ở đó, kể cả quặng nằm kín trong đá; hang thì thấy đáy.
	@GameTest
	public void slicesSolidStone(GameTestHelper helper) {
		LevelChunk chunk = helper.getLevel().getChunkAt(helper.absolutePos(new BlockPos(0, 0, 256)));
		BlockPos corner = chunk.getPos().getWorldPosition();
		for (BlockPos pos : BlockPos.betweenClosed(corner.offset(0, 200, 0), corner.offset(15, 220, 15))) {
			helper.getLevel().setBlockAndUpdate(pos, Blocks.STONE.defaultBlockState());
		}
		helper.getLevel().setBlockAndUpdate(corner.offset(8, 210, 8), Blocks.DIAMOND_ORE.defaultBlockState());
		for (int y = 204; y < 209; y++) {
			helper.getLevel().setBlockAndUpdate(corner.offset(3, y, 3), Blocks.AIR.defaultBlockState());
		}
		int minY = helper.getLevel().getMinY();
		int height = helper.getLevel().getHeight();
		CubeVolume volume = new CubeVolume(minY, height, chunk.getPos().x() - 1, chunk.getPos().z() - 1, 3, false);
		Map<BlockState, CubeKind> kinds = new HashMap<>();
		volume.put(chunk.getPos().x(), chunk.getPos().z(), CubeColumn.of(MapChunk.of(chunk), minY, height,
				state -> state.isAir() ? null : kinds.computeIfAbsent(state, one -> new CubeKind(one, false, null, CubeKind.plain(0x808080), 0, 0, 0, false, false))));
		helper.assertTrue(volume.top() == 220, "Khối cao nhất sai: " + volume.top());
		helper.assertTrue(volume.ground(corner.getX() + 3, corner.getZ() + 3) == 220, "Mặt đất sai");
		check(helper, volume, corner, 8, 8, Integer.MAX_VALUE, 220, Blocks.STONE);
		check(helper, volume, corner, 8, 8, 211, 211, Blocks.STONE);
		check(helper, volume, corner, 8, 8, 210, 210, Blocks.DIAMOND_ORE);
		check(helper, volume, corner, 8, 8, 209, 209, Blocks.STONE);
		check(helper, volume, corner, 3, 3, 209, 209, Blocks.STONE);
		check(helper, volume, corner, 3, 3, 208, 203, Blocks.STONE);
		helper.assertTrue(volume.room(corner.getX() + 3, 202, corner.getZ() + 3).getY() == 204, "Phải dịch chuyển vào hang chứ không kẹt trong đá");
		helper.assertTrue(volume.room(corner.getX() + 8, 211, corner.getZ() + 8).getY() == 221, "Không có hang thì lên mặt đất");
		// Nhìn ngang từ phía nam: mặt bên của khu vực cũng là một lát cắt.
		CubeView side = new CubeView(volume, Integer.MAX_VALUE, false, corner.getX() + 5.5, 212.5, corner.getZ() + 8, 0, 0, 40);
		CubeView.Hit wall = side.pick(100, 100, 200, 200);
		helper.assertTrue(wall != null && wall.z() == corner.getZ() + 15 && wall.x() == corner.getX() + 5 && wall.y() == 212, "Mặt bên sai: " + wall);
		double[] at = side.project(corner.getX() + 5.5, 212.5, corner.getZ() + 8, 200, 200);
		helper.assertTrue(at != null && Math.abs(at[0] - 100) < 0.01 && Math.abs(at[1] - 100) < 0.01, "Chiếu điểm lên màn hình sai");
		for (BlockPos pos : BlockPos.betweenClosed(corner.offset(0, 200, 0), corner.offset(15, 220, 15))) {
			helper.getLevel().setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
		}
		helper.succeed();
	}

	private static void check(GameTestHelper helper, CubeVolume volume, BlockPos corner, int x, int z, int cut, int y, Block block) {
		CubeView.Hit hit = new CubeView(volume, cut, false, corner.getX() + x + 0.5, 200, corner.getZ() + z + 0.5, 0, Math.toRadians(90), 100).pick(100, 100, 200, 200);
		helper.assertTrue(hit != null && hit.x() == corner.getX() + x && hit.z() == corner.getZ() + z && hit.y() == y && hit.kind().state.is(block),
				"Cắt ở " + cut + " phải thấy " + block + " ở Y " + y + ", lại ra " + hit);
	}
}
