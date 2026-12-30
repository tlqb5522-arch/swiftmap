package com.tranquoc.swiftmap.core.cube;

import com.tranquoc.swiftmap.core.MapChunk;
import com.tranquoc.swiftmap.core.SeasonColors;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Function;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.jspecify.annotations.Nullable;

// Một chunk đã chuyển sang dạng gọn để dò tia: mỗi khối một byte, đoạn chỉ có một loại khối thì không tốn gì.
public final class CubeColumn {
	// cells null = cả đoạn là kinds[0]. Đoạn trống thì không có Part.
	record Part(byte @Nullable [] cells, @Nullable CubeKind[] kinds) {
		@Nullable CubeKind at(int x, int y, int z) {
			return cells == null ? kinds[0] : kinds[cells[y << 8 | z << 4 | x] & 255];
		}
	}

	final @Nullable Part[] parts;
	// Khối mặt đất cao nhất, đếm từ đáy thế giới; -1 = cột trống.
	final short[] ground = new short[256];
	// Màu quần xã theo ô 4x4 khối, lấy ở mặt đất.
	private final int[] grass = new int[16];
	private final int[] foliage = new int[16];
	private final int[] dry = new int[16];
	private final int[] water = new int[16];
	private final boolean[] cold = new boolean[16];

	private CubeColumn(int count) {
		parts = new Part[count];
	}

	public static CubeColumn of(MapChunk chunk, int minY, int height, Function<BlockState, @Nullable CubeKind> look) {
		CubeColumn column = new CubeColumn(height >> 4);
		Map<BlockState, Integer> ids = new IdentityHashMap<>();
		for (int i = 0; i < column.parts.length; i++) {
			LevelChunkSection section = chunk.section(i);
			if (section != null && !section.hasOnlyAir()) {
				column.parts[i] = part(section.getStates(), ids, look);
			}
		}
		Arrays.fill(column.ground, (short) -1);
		for (int i = 0; i < 256; i++) {
			search:
			for (int p = column.parts.length - 1; p >= 0; p--) {
				Part part = column.parts[p];
				for (int y = 15; part != null && y >= 0; y--) {
					CubeKind kind = part.at(i & 15, y, i >> 4);
					if (kind != null && kind.ground) {
						column.ground[i] = (short) (p << 4 | y);
						break search;
					}
				}
			}
		}
		for (int i = 0; i < 16; i++) {
			int x = (chunk.x() << 4) + (i & 3) * 4 + 1;
			int z = (chunk.z() << 4) + (i >> 2) * 4 + 1;
			Biome biome = chunk.biome(x, minY + Math.max(0, column.ground[(z & 15) << 4 | x & 15]) + 1, z);
			column.grass[i] = biome.getGrassColor(x, z);
			column.foliage[i] = biome.getFoliageColor();
			column.dry[i] = biome.getDryFoliageColor();
			column.water[i] = biome.getWaterColor();
			column.cold[i] = SeasonColors.coldInWinter(biome);
		}
		return column;
	}

	private static @Nullable Part part(PalettedContainer<BlockState> states, Map<BlockState, Integer> ids, Function<BlockState, @Nullable CubeKind> look) {
		ids.clear();
		byte[] cells = new byte[4096];
		CubeKind[] kinds = new CubeKind[256];
		int count = 0;
		boolean any = false;
		BlockState last = null;
		int lastId = 0;
		for (int i = 0; i < 4096; i++) {
			BlockState state = states.get(i & 15, i >> 8, i >> 4 & 15);
			if (state != last) {
				Integer id = ids.get(state);
				if (id == null) {
					// Hơn 256 loại trong một đoạn là chuyện của thế giới thử khối; phần thừa dùng chung ô cuối.
					id = Math.min(count, 255);
					kinds[id] = look.apply(state);
					any |= kinds[id] != null;
					ids.put(state, id);
					count++;
				}
				last = state;
				lastId = id;
			}
			cells[i] = (byte) lastId;
		}
		return !any ? null : new Part(count == 1 ? null : cells, Arrays.copyOf(kinds, Math.min(count, 256)));
	}

	int tint(CubeKind kind, int x, int y, int z) {
		int cell = (z & 15) >> 2 << 2 | (x & 15) >> 2;
		int color = switch (kind.tint) {
			case CubeKind.TINT_GRASS -> grass[cell];
			case CubeKind.TINT_FOLIAGE -> foliage[cell];
			case CubeKind.TINT_DRY -> dry[cell];
			case CubeKind.TINT_WATER -> water[cell];
			default -> kind.tintColor;
		};
		return SeasonColors.tint(color, kind.season, cold[cell], x, y, z);
	}

	int water(int x, int z) {
		return water[(z & 15) >> 2 << 2 | (x & 15) >> 2];
	}

	// Khối cao nhất đếm từ đáy thế giới, -1 = chunk trống.
	int highest() {
		for (int p = parts.length - 1; p >= 0; p--) {
			for (int i = 4095; parts[p] != null && i >= 0; i--) {
				if (parts[p].at(i & 15, i >> 8, i >> 4 & 15) != null) {
					return p << 4 | i >> 8;
				}
			}
		}
		return -1;
	}
}
