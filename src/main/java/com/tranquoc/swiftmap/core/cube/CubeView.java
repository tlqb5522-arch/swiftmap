package com.tranquoc.swiftmap.core.cube;

import org.jspecify.annotations.Nullable;

// Một góc nhìn 3D và cách dò tia cho nó. Khối cao hơn cut bị bỏ đi, từ cut trở xuống giữ nguyên cả đá đặc.
public final class CubeView {
	public static final double FOV = Math.toRadians(45);
	private static final double SPREAD = Math.tan(FOV / 2);
	private static final int TOP_SKY = 0x1C2634;
	private static final int LOW_SKY = 0x0C0F14;

	// Thứ con trỏ chỉ vào.
	public record Hit(int x, int y, int z, CubeKind kind) {}

	private final CubeVolume volume;
	private final int cut;
	private final boolean ores;
	// Chỗ đặt mắt và ba hướng nhìn, tính trong hệ của khu vực.
	private final double eyeX;
	private final double eyeY;
	private final double eyeZ;
	private final double[] ahead;
	private final double[] right;
	private final double[] up;

	// Nhìn vào điểm (x, y, z) của thế giới từ khoảng cách distance. yaw 0 = nhìn về bắc, pitch dương = nhìn xuống.
	public CubeView(CubeVolume volume, int cut, boolean ores, double x, double y, double z, double yaw, double pitch, double distance) {
		this.volume = volume;
		this.cut = Math.min(cut, volume.top()) - volume.minY;
		this.ores = ores;
		double cos = Math.cos(pitch);
		ahead = new double[] {Math.sin(yaw) * cos, -Math.sin(pitch), -Math.cos(yaw) * cos};
		right = new double[] {Math.cos(yaw), 0, Math.sin(yaw)};
		up = new double[] {right[1] * ahead[2] - right[2] * ahead[1], right[2] * ahead[0] - right[0] * ahead[2], right[0] * ahead[1] - right[1] * ahead[0]};
		eyeX = x - (volume.chunkX << 4) - ahead[0] * distance;
		eyeY = y - volume.minY - ahead[1] * distance;
		eyeZ = z - (volume.chunkZ << 4) - ahead[2] * distance;
	}

	// Chỗ của một điểm trong thế giới trên màn hình rộng width, cao height; null = ở sau lưng.
	public double @Nullable [] project(double x, double y, double z, double width, double height) {
		double dx = x - (volume.chunkX << 4) - eyeX;
		double dy = y - volume.minY - eyeY;
		double dz = z - (volume.chunkZ << 4) - eyeZ;
		double depth = dx * ahead[0] + dy * ahead[1] + dz * ahead[2];
		if (depth < 0.5) {
			return null;
		}
		double scale = height / 2 / SPREAD / depth;
		return new double[] {width / 2 + (dx * right[0] + dy * right[1] + dz * right[2]) * scale, height / 2 - (dx * up[0] + dy * up[1] + dz * up[2]) * scale};
	}

	public @Nullable Hit pick(double px, double py, double width, double height) {
		Hit[] hit = new Hit[1];
		color(px, py, width, height, hit);
		return hit[0];
	}

	// Màu RGB của điểm (px, py) trên màn hình rộng width, cao height.
	public int color(double px, double py, double width, double height) {
		return color(px, py, width, height, null);
	}

	private int color(double px, double py, double width, double height, Hit @Nullable [] hit) {
		double sx = (px - width / 2) / (height / 2) * SPREAD;
		double sy = (height / 2 - py) / (height / 2) * SPREAD;
		double dx = ahead[0] + right[0] * sx + up[0] * sy;
		double dy = ahead[1] + right[1] * sx + up[1] * sy;
		double dz = ahead[2] + right[2] * sx + up[2] * sy;
		return trace(near(dx), near(dy), near(dz), SPREAD * 2 / height * 16, mix(TOP_SKY, LOW_SKY, (float) Math.clamp(py / height, 0, 1)), hit);
	}

	// Tránh chia cho 0 khi tia đi đúng theo một trục.
	private static double near(double value) {
		return Math.abs(value) < 1e-7 ? 1e-7 : value;
	}

	// texels: mỗi khối khoảng cách thì một điểm ảnh rộng thêm chừng này điểm của ảnh khối.
	private int trace(double dx, double dy, double dz, double texels, int sky, Hit @Nullable [] hit) {
		int side = volume.size << 4;
		int top = cut + 1;
		double ix = 1 / dx;
		double iy = 1 / dy;
		double iz = 1 / dz;
		// Vào hộp của khu vực.
		double nearX = (dx > 0 ? -eyeX : side - eyeX) * ix;
		double nearY = (dy > 0 ? -eyeY : top - eyeY) * iy;
		double nearZ = (dz > 0 ? -eyeZ : side - eyeZ) * iz;
		double end = Math.min((dx > 0 ? side - eyeX : -eyeX) * ix, Math.min((dy > 0 ? top - eyeY : -eyeY) * iy, (dz > 0 ? side - eyeZ : -eyeZ) * iz));
		double t = Math.max(0, Math.max(nearX, Math.max(nearY, nearZ)));
		if (t >= end) {
			return sky;
		}
		int axis = t == nearX ? 0 : t == nearZ ? 2 : 1;
		int x = Math.clamp((int) Math.floor(eyeX + dx * t), 0, side - 1);
		int y = Math.clamp((int) Math.floor(eyeY + dy * t), 0, top - 1);
		int z = Math.clamp((int) Math.floor(eyeZ + dz * t), 0, side - 1);
		if (axis == 0) {
			x = dx > 0 ? 0 : side - 1;
		} else if (axis == 1) {
			y = dy > 0 ? 0 : top - 1;
		} else {
			z = dz > 0 ? 0 : side - 1;
		}
		int stepX = dx > 0 ? 1 : -1;
		int stepY = dy > 0 ? 1 : -1;
		int stepZ = dz > 0 ? 1 : -1;
		double wideX = Math.abs(ix);
		double wideY = Math.abs(iy);
		double wideZ = Math.abs(iz);
		double nextX = ((dx > 0 ? x + 1 : x) - eyeX) * ix;
		double nextY = ((dy > 0 ? y + 1 : y) - eyeY) * iy;
		double nextZ = ((dz > 0 ? z + 1 : z) - eyeZ) * iz;
		double waterAt = -1;
		double waterLong = 0;
		int waterColor = 0;
		CubeKind before = null;
		while (true) {
			CubeColumn column = volume.column(x, z);
			CubeColumn.Part part = column == null ? null : column.parts[y >> 4];
			if (part == null) {
				// Đoạn trống: nhảy thẳng ra khỏi nó.
				if (waterAt >= 0) {
					waterLong += t - waterAt;
					waterAt = -1;
				}
				before = null;
				int bx = x >> 4 << 4;
				int bz = z >> 4 << 4;
				int low = column == null ? 0 : y >> 4 << 4;
				int high = column == null ? top : Math.min(low + 16, top);
				double outX = ((dx > 0 ? bx + 16 : bx) - eyeX) * ix;
				double outY = ((dy > 0 ? high : low) - eyeY) * iy;
				double outZ = ((dz > 0 ? bz + 16 : bz) - eyeZ) * iz;
				if (outX <= outY && outX <= outZ) {
					axis = 0;
					t = outX;
					x = dx > 0 ? bx + 16 : bx - 1;
					y = Math.clamp((int) Math.floor(eyeY + dy * t), low, high - 1);
					z = Math.clamp((int) Math.floor(eyeZ + dz * t), bz, bz + 15);
				} else if (outZ <= outY) {
					axis = 2;
					t = outZ;
					z = dz > 0 ? bz + 16 : bz - 1;
					x = Math.clamp((int) Math.floor(eyeX + dx * t), bx, bx + 15);
					y = Math.clamp((int) Math.floor(eyeY + dy * t), low, high - 1);
				} else {
					axis = 1;
					t = outY;
					y = dy > 0 ? high : low - 1;
					x = Math.clamp((int) Math.floor(eyeX + dx * t), bx, bx + 15);
					z = Math.clamp((int) Math.floor(eyeZ + dz * t), bz, bz + 15);
				}
				if (x < 0 || y < 0 || z < 0 || x >= side || y >= top || z >= side) {
					break;
				}
				nextX = ((dx > 0 ? x + 1 : x) - eyeX) * ix;
				nextY = ((dy > 0 ? y + 1 : y) - eyeY) * iy;
				nextZ = ((dz > 0 ? z + 1 : z) - eyeZ) * iz;
				continue;
			}
			CubeKind kind = part.at(x & 15, y & 15, z & 15);
			if (kind != null && kind.water) {
				if (waterAt < 0) {
					waterAt = t;
					if (waterColor == 0) {
						waterColor = 0xFF000000 | scale(column.water(x, z), 0.9f * dim(x, y, z, axis, stepX, stepY, stepZ));
						if (hit != null) {
							hit[0] = new Hit(x + (volume.chunkX << 4), y + volume.minY, z + (volume.chunkZ << 4), kind);
						}
					}
				}
			} else {
				if (waterAt >= 0) {
					waterLong += t - waterAt;
					waterAt = -1;
				}
				if (kind != null) {
					int color = kind.boxes == null ? kind == before && !kind.leaves ? 0 : full(column, kind, x, y, z, axis, stepX, stepY, stepZ, t, dx, dy, dz, texels)
							: boxed(column, kind, x, y, z, axis, dx, dy, dz, ix, iy, iz, texels);
					if (color != 0) {
						if (hit != null && (hit[0] == null || waterLong < 6)) {
							hit[0] = new Hit(x + (volume.chunkX << 4), y + volume.minY, z + (volume.chunkZ << 4), kind);
						}
						return waterColor == 0 ? color & 0xFFFFFF : mix(color, waterColor, thick(waterLong));
					}
				}
			}
			before = kind;
			if (nextX <= nextY && nextX <= nextZ) {
				axis = 0;
				t = nextX;
				nextX += wideX;
				x += stepX;
				if (x < 0 || x >= side) {
					break;
				}
			} else if (nextZ <= nextY) {
				axis = 2;
				t = nextZ;
				nextZ += wideZ;
				z += stepZ;
				if (z < 0 || z >= side) {
					break;
				}
			} else {
				axis = 1;
				t = nextY;
				nextY += wideY;
				y += stepY;
				if (y < 0 || y >= top) {
					break;
				}
			}
		}
		if (waterAt >= 0) {
			waterLong += t - waterAt;
		}
		return waterColor == 0 ? sky : mix(sky, waterColor, thick(waterLong));
	}

	private static float thick(double blocks) {
		return (float) Math.min(0.93, 0.42 + blocks * 0.05);
	}

	private int full(CubeColumn column, CubeKind kind, int x, int y, int z, int axis, int stepX, int stepY, int stepZ, double t, double dx, double dy, double dz, double texels) {
		float hx = (float) Math.clamp(eyeX + dx * t - x, 0, 0.9999);
		float hy = (float) Math.clamp(eyeY + dy * t - y, 0, 0.9999);
		float hz = (float) Math.clamp(eyeZ + dz * t - z, 0, 0.9999);
		int face = axis == 0 ? stepX > 0 ? 4 : 5 : axis == 1 ? stepY > 0 ? 0 : 1 : stepZ > 0 ? 2 : 3;
		float u = axis == 0 ? hz : hx;
		float v = axis == 1 ? hz : 1 - hy;
		int texel = texel(kind, face, u, v, t * texels);
		if (texel == 0) {
			return 0;
		}
		float light = kind.glow > 0 ? 1 : dim(x, y, z, axis, stepX, stepY, stepZ) * corners(x, y, z, axis, stepX, stepY, stepZ, u, axis == 1 ? hz : hy);
		return paint(column, kind, texel, face, light, x, y, z);
	}

	private int boxed(CubeColumn column, CubeKind kind, int x, int y, int z, int axis, double dx, double dy, double dz, double ix, double iy, double iz, double texels) {
		float[] boxes = kind.boxes;
		double best = Double.MAX_VALUE;
		int bestAxis = 0;
		for (int i = 0; i < boxes.length; i += 6) {
			double ax = (x + (dx > 0 ? boxes[i] : boxes[i + 3]) - eyeX) * ix;
			double ay = (y + (dy > 0 ? boxes[i + 1] : boxes[i + 4]) - eyeY) * iy;
			double az = (z + (dz > 0 ? boxes[i + 2] : boxes[i + 5]) - eyeZ) * iz;
			double in = Math.max(ax, Math.max(ay, az));
			double out = Math.min((x + (dx > 0 ? boxes[i + 3] : boxes[i]) - eyeX) * ix,
					Math.min((y + (dy > 0 ? boxes[i + 4] : boxes[i + 1]) - eyeY) * iy, (z + (dz > 0 ? boxes[i + 5] : boxes[i + 2]) - eyeZ) * iz));
			if (in < out && in > 0 && in < best) {
				best = in;
				bestAxis = in == ax ? 0 : in == az ? 2 : 1;
			}
		}
		if (best == Double.MAX_VALUE) {
			return 0;
		}
		float hx = (float) Math.clamp(eyeX + dx * best - x, 0, 0.9999);
		float hy = (float) Math.clamp(eyeY + dy * best - y, 0, 0.9999);
		float hz = (float) Math.clamp(eyeZ + dz * best - z, 0, 0.9999);
		int face = bestAxis == 0 ? dx > 0 ? 4 : 5 : bestAxis == 1 ? dy > 0 ? 0 : 1 : dz > 0 ? 2 : 3;
		int texel = texel(kind, face, bestAxis == 0 ? hz : hx, bestAxis == 1 ? hz : 1 - hy, best * texels);
		return texel == 0 ? 0 : paint(column, kind, texel, face, kind.glow > 0 ? 1 : dim(x, y, z, 1, 1, -1, 1), x, y, z);
	}

	private static int texel(CubeKind kind, int face, float u, float v, double wide) {
		int mip = wide < 1.4 ? 0 : wide < 2.8 ? 1 : wide < 5.6 ? 2 : wide < 11.2 ? 3 : 4;
		int size = 16 >> mip;
		return kind.faces[face][CubeKind.MIP_AT[mip] + (int) (v * size) * size + (int) (u * size)];
	}

	// Chỗ nằm dưới mặt đất (hoặc dưới lát cắt) càng sâu càng tối, nhờ vậy hang lộ ra thành hố tối.
	private float dim(int x, int y, int z, int axis, int stepX, int stepY, int stepZ) {
		if (axis == 0) {
			x -= stepX;
		} else if (axis == 1) {
			y -= stepY;
		} else {
			z -= stepZ;
		}
		CubeColumn column = volume.column(x, z);
		if (column == null) {
			return 1;
		}
		int deep = Math.min(cut, column.ground[(z & 15) << 4 | x & 15]) - y;
		return deep < 0 ? 1 : volume.ceiling ? Math.max(0.5f, 0.95f - deep * 0.01f) : Math.max(0.3f, 0.84f - deep * 0.024f);
	}

	private int blocked(int x, int y, int z) {
		if (y > cut) {
			return 0;
		}
		CubeKind kind = volume.cell(x, y, z);
		return kind != null && kind.solid ? 1 : 0;
	}

	// Góc tường tối hơn, như ánh sáng mượt của game. u, v: chỗ trên mặt khối theo hai trục còn lại.
	private float corners(int x, int y, int z, int axis, int stepX, int stepY, int stepZ, float u, float v) {
		int ux = axis == 0 ? 0 : 1;
		int uz = axis == 0 ? 1 : 0;
		int vy = axis == 1 ? 0 : 1;
		int vz = axis == 1 ? 1 : 0;
		if (axis == 0) {
			x -= stepX;
		} else if (axis == 1) {
			y -= stepY;
		} else {
			z -= stepZ;
		}
		int left = blocked(x - ux, y, z - uz);
		int right = blocked(x + ux, y, z + uz);
		int low = blocked(x, y - vy, z - vz);
		int high = blocked(x, y + vy, z + vz);
		float a = corner(left, low, blocked(x - ux, y - vy, z - uz - vz));
		float b = corner(right, low, blocked(x + ux, y - vy, z + uz - vz));
		float c = corner(left, high, blocked(x - ux, y + vy, z - uz + vz));
		float d = corner(right, high, blocked(x + ux, y + vy, z + uz + vz));
		return (a * (1 - u) + b * u) * (1 - v) + (c * (1 - u) + d * u) * v;
	}

	private static float corner(int one, int two, int between) {
		return 1 - 0.17f * (one + two == 2 ? 3 : one + two + between);
	}

	private int paint(CubeColumn column, CubeKind kind, int texel, int face, float light, int x, int y, int z) {
		int color = texel & 0xFFFFFF;
		int amount = texel >>> 24 & 127;
		if (amount > 0) {
			int tint = column.tint(kind, x + (volume.chunkX << 4), y + volume.minY, z + (volume.chunkZ << 4));
			int tinted = (color >> 16 & 255) * (tint >> 16 & 255) / 255 << 16 | (color >> 8 & 255) * (tint >> 8 & 255) / 255 << 8 | (color & 255) * (tint & 255) / 255;
			color = amount == 127 ? tinted : mix(color, tinted, amount / 127f);
		}
		float shade = face == 1 ? 1 : face == 0 ? 0.55f : face < 4 ? 0.82f : 0.68f;
		if (ores) {
			if (kind.ore) {
				return 0xFF000000 | scale(mix(color, kind.oreColor, 0.55f), (0.75f + 0.25f * light) * (0.6f + 0.4f * shade) * 1.45f);
			}
			int gray = ((color >> 16 & 255) * 77 + (color >> 8 & 255) * 150 + (color & 255) * 29) >> 8;
			color = mix(color, gray << 16 | gray << 8 | gray, 0.65f);
			light = 0.1f + light * 0.42f;
		}
		return 0xFF000000 | scale(color, light * (kind.glow > 0 ? 0.6f + 0.4f * shade : shade));
	}

	static int mix(int from, int to, float amount) {
		int part = (int) (amount * 256);
		int r = (from >> 16 & 255) * (256 - part) + (to >> 16 & 255) * part >> 8;
		int g = (from >> 8 & 255) * (256 - part) + (to >> 8 & 255) * part >> 8;
		int b = (from & 255) * (256 - part) + (to & 255) * part >> 8;
		return r << 16 | g << 8 | b;
	}

	private static int scale(int rgb, float light) {
		int part = (int) (light * 256);
		return Math.min(255, (rgb >> 16 & 255) * part >> 8) << 16 | Math.min(255, (rgb >> 8 & 255) * part >> 8) << 8 | Math.min(255, (rgb & 255) * part >> 8);
	}
}
