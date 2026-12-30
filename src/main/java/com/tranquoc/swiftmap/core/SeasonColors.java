package com.tranquoc.swiftmap.core;

import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

// Màu theo mùa của Soulfellow Extras trên bản đồ, cùng công thức với cỏ, lá trong game (SeasonTint).
// Bản đồ chỉ lưu màu gốc, loại cây ghi vào kênh alpha; sang mùa thì tô lại lúc vẽ, kể cả chỗ ở xa không ghé lại.
public final class SeasonColors {
	public static final int NONE = 0;
	public static final int SPRING = 1;
	public static final int AUTUMN = 2;
	public static final int WINTER = 3;
	// Đông nhưng cấu hình tắt tuyết theo mùa.
	public static final int WINTER_BARE = 4;

	// Kênh alpha: 0xFF = màu cố định (cả bản đồ cũ), còn lại 0x80 | COLD | loại.
	static final int KNOWN = 0x80;
	// Mùa Đông có tuyết phủ.
	static final int COLD = 0x10;
	public static final int PLAIN = 0;
	public static final int GRASS = 1;
	public static final int DAPPLED_GRASS = 2;
	public static final int BROADLEAF = 3;
	public static final int BIRCH = 4;
	public static final int SPRUCE = 5;
	public static final int WARM = 6;
	public static final int MANGROVE = 7;
	// Mặt nước chỉ đóng băng vào mùa Đông.
	static final int FROZEN = 8;

	private static final int SEA = 63;
	private static final float LEAF_LIGHT = 0.62f;
	private static final float GRASS_LIGHT = 0.72f;
	private static final float SNOW_LIGHT = 0.86f;

	// Mùa đang tô, luồng bản đồ đặt.
	static volatile int current = NONE;

	private SeasonColors() {}

	public static int leafKind(Block block) {
		return block == Blocks.OAK_LEAVES || block == Blocks.DARK_OAK_LEAVES ? BROADLEAF : block == Blocks.BIRCH_LEAVES ? BIRCH : block == Blocks.SPRUCE_LEAVES ? SPRUCE
				: block == Blocks.JUNGLE_LEAVES || block == Blocks.ACACIA_LEAVES ? WARM : block == Blocks.MANGROVE_LEAVES ? MANGROVE : PLAIN;
	}

	// Lạnh quanh năm, không cần tới mùa Đông. Nhiệt độ game trả về đã cộng mùa nên tính từ số gốc; lên cao thì lạnh dần.
	static boolean alwaysCold(Biome biome, int y) {
		return biome.getBaseTemperature() - Math.max(0, y - SEA - 17) * 0.00125f < 0.15f;
	}

	// Mùa Đông (trừ 0,75) thì có tuyết. Xét ở mực nước biển như SeasonTint.
	public static boolean coldInWinter(Biome biome) {
		return biome.hasPrecipitation() && biome.getBaseTemperature() - 0.75f < 0.15f;
	}

	static int tag(int color, int kind, boolean cold) {
		return color & 0xFFFFFF | (KNOWN | (cold ? COLD : 0) | kind) << 24;
	}

	// Trả về màu RGB để vẽ.
	static int paint(int stored, int x, int y, int z, int season) {
		int tag = stored >>> 24;
		if (season == NONE || tag == 0xFF) {
			return stored;
		}
		int kind = tag & 15;
		boolean snow = (tag & COLD) != 0 && season == WINTER;
		if (kind == FROZEN) {
			return snow ? target(0xA0A0FF, SNOW_LIGHT) : stored;
		}
		if (kind == PLAIN) {
			return snow ? mix(stored, target(0xFFFFFF, SNOW_LIGHT), 0.85f) : stored;
		}
		boolean grass = kind == GRASS || kind == DAPPLED_GRASS;
		float light = grass ? GRASS_LIGHT : LEAF_LIGHT;
		return switch (season) {
			case SPRING -> mix(stored, target(0x7CD04B, light), grass ? 0.18f : 0.22f);
			case AUTUMN -> switch (kind) {
				case GRASS -> mix(stored, target(0xC8913E, light), 0.5f);
				case BROADLEAF -> mix(stored, target(autumnLeaf(blend(x, y, z)), light), 0.85f);
				case BIRCH -> mix(stored, target(autumnLeaf(0.65f + 0.35f * blend(x, y, z)), light), 0.85f);
				case WARM -> mix(stored, target(autumnLeaf(0.5f + 0.5f * blend(x, y, z)), light), 0.7f);
				case MANGROVE -> mix(stored, target(0xD9741E, light), 0.35f);
				case SPRUCE -> mix(stored, target(0x7A6E3A, light), 0.2f);
				default -> stored;
			};
			// Trong game cỏ mùa Đông còn có lớp tuyết mỏng phủ lên nên ở đây trắng hơn màu cỏ.
			default -> snow ? mix(stored, target(grass ? 0xFFFFFF : 0xF0F4F4, SNOW_LIGHT), grass ? 0.85f : 0.7f)
					: kind == SPRUCE ? stored : mix(stored, target(0x8A8C72, light), 0.35f);
		};
	}

	// Màu cỏ, lá của quần xã đổi theo mùa đang tô, để nhân với ảnh của khối (dùng cho chế độ 3D).
	public static int tint(int rgb, int kind, boolean cold, int x, int y, int z) {
		int season = current;
		if (season == NONE || kind == PLAIN) {
			return rgb;
		}
		float light = kind == GRASS || kind == DAPPLED_GRASS ? GRASS_LIGHT : LEAF_LIGHT;
		return ChunkScanner.shade(paint(tag(ChunkScanner.shade(rgb, light), kind, cold), x, y, z, season), 1 / light);
	}

	private static int target(int rgb, float light) {
		return ChunkScanner.shade(rgb, light);
	}

	private static int mix(int from, int to, float amount) {
		return ChunkScanner.mix(from, to, amount);
	}

	private static int autumnLeaf(float t) {
		return t < 0.5f ? mix(0xB83A26, 0xD9741E, t * 2) : mix(0xD9741E, 0xE3B23C, (t - 0.5f) * 2);
	}

	// Giống hệt SeasonTint để mảng đỏ, cam, vàng trên bản đồ trùng với cây thật.
	private static float blend(int x, int y, int z) {
		float big = noise(x + y * 0.35f, z - y * 0.25f, 7, 0);
		float small = noise(x, z + y, 2.5f, 1);
		return Math.clamp(big * 0.8f + small * 0.2f, 0, 1);
	}

	private static float noise(float x, float z, float scale, int seed) {
		float fx = x / scale;
		float fz = z / scale;
		int x0 = (int) Math.floor(fx);
		int z0 = (int) Math.floor(fz);
		float tx = smooth(fx - x0);
		float tz = smooth(fz - z0);
		float top = corner(x0, z0, seed) * (1 - tx) + corner(x0 + 1, z0, seed) * tx;
		float bottom = corner(x0, z0 + 1, seed) * (1 - tx) + corner(x0 + 1, z0 + 1, seed) * tx;
		return top + (bottom - top) * tz;
	}

	private static float smooth(float t) {
		return t * t * (3 - 2 * t);
	}

	private static float corner(int x, int z, int seed) {
		int h = x * 73856093 ^ z * 19349663 ^ seed * 83492791;
		h ^= h >>> 13;
		h *= 0x5bd1e995;
		h ^= h >>> 15;
		return (h & 0xFFFF) / 65535f;
	}
}
