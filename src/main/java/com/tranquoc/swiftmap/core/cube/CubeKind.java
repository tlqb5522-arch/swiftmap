package com.tranquoc.swiftmap.core.cube;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

// Mọi thứ cần biết để vẽ một trạng thái khối trong chế độ 3D. Khối không hiện (không khí, cỏ dại, hoa) thì không có CubeKind.
public final class CubeKind {
	// Ảnh mỗi mặt: 16x16 rồi các bản thu nhỏ 8, 4, 2, 1 nối đuôi nhau.
	public static final int TEXELS = 256 + 64 + 16 + 4 + 1;
	static final int[] MIP_AT = {0, 256, 320, 336, 340};

	public static final int TINT_NONE = 0;
	public static final int TINT_FIXED = 1;
	public static final int TINT_GRASS = 2;
	public static final int TINT_FOLIAGE = 3;
	public static final int TINT_DRY = 4;
	public static final int TINT_WATER = 5;

	private static final TagKey<Block> ORES = TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath("c", "ores"));

	public final BlockState state;
	public final boolean water;
	// Không phải khối đầy: mỗi hộp 6 số x0 y0 z0 x1 y1 z1. null = khối đầy.
	final float @Nullable [] boxes;
	// Theo thứ tự Direction. Mỗi điểm: bit cao nhất = có màu, 7 bit sau = phần nhuộm theo quần xã, còn lại RGB.
	final int[][] faces;
	final int tint;
	final int tintColor;
	final int season;
	final boolean leaves;
	// Che kín ô của nó (để đổ bóng ở góc).
	final boolean solid;
	// Tính là mặt đất: đầy khối, không phải lá hay thân cây.
	final boolean ground;
	final float glow;
	final boolean ore;
	final int oreColor;

	public CubeKind(BlockState state, boolean water, float @Nullable [] boxes, int[][] faces, int tint, int tintColor, int season, boolean leaves, boolean log) {
		this.state = state;
		this.water = water;
		this.boxes = boxes;
		this.faces = faces;
		this.tint = tint;
		this.tintColor = tintColor;
		this.season = season;
		this.leaves = leaves;
		boolean holes = false;
		for (int i = 0; i < 256 && !water; i++) {
			holes |= faces[1][i] == 0;
		}
		this.solid = !water && boxes == null && (leaves || !holes);
		this.ground = solid && !leaves && !log;
		this.glow = state.getLightEmission() >= 10 ? state.getLightEmission() / 15f : 0;
		this.ore = isOre(state);
		this.oreColor = ore ? oreColor(faces[1]) : 0;
	}

	public static boolean isOre(BlockState state) {
		if (state.is(ORES) || state.is(Blocks.ANCIENT_DEBRIS)) {
			return true;
		}
		String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
		return name.endsWith("_ore") || name.startsWith("raw_") && name.endsWith("_block");
	}

	// Hạt quặng là những điểm khác màu nền đá nhất.
	private static int oreColor(int[] face) {
		int[] r = new int[256];
		int[] g = new int[256];
		int[] b = new int[256];
		for (int i = 0; i < 256; i++) {
			r[i] = face[i] >> 16 & 255;
			g[i] = face[i] >> 8 & 255;
			b[i] = face[i] & 255;
		}
		int[] sr = r.clone();
		int[] sg = g.clone();
		int[] sb = b.clone();
		java.util.Arrays.sort(sr);
		java.util.Arrays.sort(sg);
		java.util.Arrays.sort(sb);
		long[] far = new long[256];
		for (int i = 0; i < 256; i++) {
			// Chênh sắc quan trọng hơn chênh sáng tối, vì đá cũng có chỗ sáng chỗ tối.
			int dr = r[i] - sr[128];
			int dg = g[i] - sg[128];
			int db = b[i] - sb[128];
			int hue = Math.abs(dr - dg) + Math.abs(dg - db) + Math.abs(db - dr);
			far[i] = (long) (hue * 3 + Math.abs(dr + dg + db)) << 8 | i;
		}
		java.util.Arrays.sort(far);
		int red = 0;
		int green = 0;
		int blue = 0;
		int count = 40;
		for (int i = 256 - count; i < 256; i++) {
			int at = (int) (far[i] & 255);
			red += r[at];
			green += g[at];
			blue += b[at];
		}
		return red / count << 16 | green / count << 8 | blue / count;
	}

	// Điền các bản thu nhỏ từ 256 điểm đầu.
	public static void shrink(int[] face) {
		for (int mip = 1; mip < MIP_AT.length; mip++) {
			int size = 16 >> mip;
			for (int y = 0; y < size; y++) {
				for (int x = 0; x < size; x++) {
					int a = 0;
					int r = 0;
					int g = 0;
					int b = 0;
					int count = 0;
					for (int i = 0; i < 4; i++) {
						int from = face[MIP_AT[mip - 1] + (y * 2 + (i >> 1)) * size * 2 + x * 2 + (i & 1)];
						if (from != 0) {
							count++;
							a += from >>> 24 & 127;
							r += from >> 16 & 255;
							g += from >> 8 & 255;
							b += from & 255;
						}
					}
					face[MIP_AT[mip] + y * size + x] = count < 2 ? 0 : (0x80 | a / count) << 24 | r / count << 16 | g / count << 8 | b / count;
				}
			}
		}
	}

	// Một màu phẳng cho cả sáu mặt.
	public static int[][] plain(int rgb) {
		int[] face = new int[TEXELS];
		java.util.Arrays.fill(face, 0x80000000 | rgb & 0xFFFFFF);
		return new int[][] {face, face, face, face, face, face};
	}
}
