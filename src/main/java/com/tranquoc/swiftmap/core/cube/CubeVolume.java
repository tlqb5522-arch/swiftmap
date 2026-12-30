package com.tranquoc.swiftmap.core.cube;

import net.minecraft.core.BlockPos;
import org.jspecify.annotations.Nullable;

// Khu vực đang xem ở chế độ 3D: một ô vuông các chunk. Luồng game thêm chunk vào, các luồng vẽ chỉ đọc.
public final class CubeVolume {
	public final int minY;
	public final int height;
	// Chunk góc tây bắc và số chunk mỗi cạnh.
	public final int chunkX;
	public final int chunkZ;
	public final int size;
	// Chiều có trần đá như Nether: cả thế giới nằm dưới trần nên đừng tô tối như hang.
	final boolean ceiling;
	private final @Nullable CubeColumn[] columns;
	private int highest = -1;

	public CubeVolume(int minY, int height, int chunkX, int chunkZ, int size, boolean ceiling) {
		this.minY = minY;
		this.height = height;
		this.chunkX = chunkX;
		this.chunkZ = chunkZ;
		this.size = size;
		this.ceiling = ceiling;
		this.columns = new CubeColumn[size * size];
	}

	public void put(int x, int z, @Nullable CubeColumn column) {
		if (x >= chunkX && z >= chunkZ && x < chunkX + size && z < chunkZ + size && column != null) {
			columns[(z - chunkZ) * size + x - chunkX] = column;
			highest = Math.max(highest, column.highest());
		}
	}

	// Y của khối cao nhất đã nạp.
	public int top() {
		return highest < 0 ? minY : minY + highest;
	}

	// Ô tính từ góc khu vực và từ đáy thế giới.
	@Nullable CubeColumn column(int x, int z) {
		return x < 0 || z < 0 || x >= size << 4 || z >= size << 4 ? null : columns[(z >> 4) * size + (x >> 4)];
	}

	@Nullable CubeKind cell(int x, int y, int z) {
		CubeColumn column = column(x, z);
		CubeColumn.Part part = column == null || y < 0 || y >= height ? null : column.parts[y >> 4];
		return part == null ? null : part.at(x & 15, y & 15, z & 15);
	}

	// Khối ở tọa độ thế giới; null = trống hoặc chưa đọc.
	public @Nullable CubeKind at(int x, int y, int z) {
		return cell(x - (chunkX << 4), y - minY, z - (chunkZ << 4));
	}

	// Y của mặt đất, null = chưa biết.
	public @Nullable Integer ground(int x, int z) {
		CubeColumn column = column(x - (chunkX << 4), z - (chunkZ << 4));
		int ground = column == null ? -1 : column.ground[(z & 15) << 4 | x & 15];
		return ground < 0 ? null : minY + ground;
	}

	// Chỗ trống cao hai khối đầu tiên từ (x, y, z) trở lên, để dịch chuyển tới mà không kẹt trong đá.
	public BlockPos room(int x, int y, int z) {
		int at = y;
		while (at < top() + 1 && (at(x, at, z) != null || at(x, at + 1, z) != null)) {
			at++;
		}
		return new BlockPos(x, at, z);
	}
}
