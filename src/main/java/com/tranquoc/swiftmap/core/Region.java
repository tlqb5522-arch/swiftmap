package com.tranquoc.swiftmap.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

// Một vùng 512x512 khối: màu gốc + độ cao. Bóng đổ tính lúc vẽ nên không lưu vào tệp.
public final class Region {
	public static final int SIZE = 512;
	public static final int THUMB = 128;
	private static final int MAGIC = 0x53574D31;

	final int[] colors = new int[SIZE * SIZE];
	final short[] heights = new short[SIZE * SIZE];
	boolean dirty;
	long lastUse;

	Region() {
		java.util.Arrays.fill(heights, Short.MIN_VALUE);
	}

	// Ghi một chunk; trả về true nếu có gì đổi.
	boolean put(int chunkX, int chunkZ, int[] newColors, short[] newHeights) {
		int start = (chunkZ & 31) * 16 * SIZE + (chunkX & 31) * 16;
		boolean changed = false;
		for (int z = 0; z < 16; z++) {
			int row = start + z * SIZE;
			for (int x = 0; x < 16; x++) {
				int from = z * 16 + x;
				if (colors[row + x] != newColors[from] || heights[row + x] != newHeights[from]) {
					colors[row + x] = newColors[from];
					heights[row + x] = newHeights[from];
					changed = true;
				}
			}
		}
		dirty |= changed;
		return changed;
	}

	// Chunk có ít nhất một cột đã vẽ.
	boolean known(int chunkX, int chunkZ) {
		int start = (chunkZ & 31) * 16 * SIZE + (chunkX & 31) * 16;
		for (int i = 0; i < 256; i++) {
			if (heights[start + (i >> 4) * SIZE + (i & 15)] != Short.MIN_VALUE) {
				return true;
			}
		}
		return false;
	}

	// Màu đã đổ bóng theo độ cao khối phía bắc, dạng ABGR để đưa thẳng lên card đồ họa. north = vùng phía bắc (có thể null).
	int shaded(int x, int z, Region north) {
		int color = colors[z * SIZE + x];
		if (color == 0) {
			return 0;
		}
		int height = heights[z * SIZE + x];
		int behind = z > 0 ? heights[(z - 1) * SIZE + x] : north != null ? north.heights[(SIZE - 1) * SIZE + x] : height;
		int light = behind == Short.MIN_VALUE || behind == height ? 236 : height > behind ? 255 : 196;
		int r = (color >> 16 & 255) * light / 236;
		int g = (color >> 8 & 255) * light / 236;
		int b = (color & 255) * light / 236;
		return 0xFF000000 | Math.min(b, 255) << 16 | Math.min(g, 255) << 8 | Math.min(r, 255);
	}

	// Thu nhỏ 4 lần, lấy trung bình các điểm đã biết.
	int[] thumbnail(Region north) {
		int[] thumb = new int[THUMB * THUMB];
		for (int tz = 0; tz < THUMB; tz++) {
			for (int tx = 0; tx < THUMB; tx++) {
				int r = 0;
				int g = 0;
				int b = 0;
				int known = 0;
				for (int i = 0; i < 16; i++) {
					int color = shaded(tx * 4 + (i & 3), tz * 4 + (i >> 2), north);
					if (color != 0) {
						r += color & 255;
						g += color >> 8 & 255;
						b += color >> 16 & 255;
						known++;
					}
				}
				thumb[tz * THUMB + tx] = known == 0 ? 0 : 0xFF000000 | b / known << 16 | g / known << 8 | r / known;
			}
		}
		return thumb;
	}

	// Tệp: ảnh thu nhỏ đứng trước để bản đồ lớn chỉ cần đọc phần đầu. Ghi ra tệp tạm rồi đổi tên, tắt ngang cũng không hỏng.
	void save(Path file, Region north) throws IOException {
		Files.createDirectories(file.getParent());
		Path temp = file.resolveSibling(file.getFileName() + ".tmp");
		try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(temp))) {
			out.writeInt(MAGIC);
			ByteBuffer thumb = ByteBuffer.allocate(THUMB * THUMB * 4);
			thumb.asIntBuffer().put(thumbnail(north));
			writePacked(out, thumb.array());
			ByteBuffer body = ByteBuffer.allocate(SIZE * SIZE * 6);
			body.asIntBuffer().put(colors);
			body.position(SIZE * SIZE * 4).slice().asShortBuffer().put(heights);
			writePacked(out, body.array());
		}
		Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
		dirty = false;
	}

	static Region load(Path file) throws IOException {
		try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(file)))) {
			checkMagic(in);
			in.skipNBytes(in.readInt());
			ByteBuffer body = ByteBuffer.wrap(readPacked(in, SIZE * SIZE * 6));
			Region region = new Region();
			body.asIntBuffer().get(region.colors);
			body.position(SIZE * SIZE * 4).slice().asShortBuffer().get(region.heights);
			return region;
		}
	}

	static int[] loadThumbnail(Path file) throws IOException {
		try (DataInputStream in = new DataInputStream(Files.newInputStream(file))) {
			checkMagic(in);
			int[] thumb = new int[THUMB * THUMB];
			ByteBuffer.wrap(readPacked(in, THUMB * THUMB * 4)).asIntBuffer().get(thumb);
			return thumb;
		}
	}

	private static void checkMagic(DataInputStream in) throws IOException {
		if (in.readInt() != MAGIC) {
			throw new IOException("Not a Swift Map region");
		}
	}

	private static void writePacked(DataOutputStream out, byte[] raw) throws IOException {
		ByteArrayOutputStream packed = new ByteArrayOutputStream(raw.length / 4);
		Deflater deflater = new Deflater(Deflater.BEST_SPEED);
		try (DeflaterOutputStream stream = new DeflaterOutputStream(packed, deflater, 8192)) {
			stream.write(raw);
		} finally {
			deflater.end();
		}
		out.writeInt(packed.size());
		packed.writeTo(out);
	}

	private static byte[] readPacked(DataInputStream in, int size) throws IOException {
		int length = in.readInt();
		if (length < 0 || length > size * 2 + 1024) {
			throw new IOException("Damaged Swift Map region");
		}
		try (InflaterInputStream stream = new InflaterInputStream(new ByteArrayInputStream(in.readNBytes(length)), new java.util.zip.Inflater(), 8192)) {
			byte[] raw = stream.readNBytes(size);
			if (raw.length != size) {
				throw new IOException("Damaged Swift Map region");
			}
			return raw;
		}
	}
}
