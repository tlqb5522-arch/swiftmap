package com.tranquoc.swiftmap.client;

import com.tranquoc.swiftmap.client.mc.McDraw;
import com.tranquoc.swiftmap.core.cube.CubeView;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.jspecify.annotations.Nullable;

// Vẽ góc nhìn 3D bằng các luồng nền rồi đưa lên màn hình như một tấm ảnh, nên không đụng gì tới shader hay thế giới đang vẽ.
// Đang xoay thì vẽ thưa cho kịp tay; đứng yên thì vẽ đủ điểm rồi làm mịn dần cạnh khối.
final class CubeRenderer implements AutoCloseable {
	private static final int THREADS = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, 1, 4);
	private static final int SMOOTH = 4;
	private static final long QUICK = 28_000_000;
	// Dùng chung với bộ nạp chunk; để không vài giây thì luồng tự tắt.
	static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(THREADS, THREADS, 5, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), work -> {
		Thread thread = new Thread(work, "Swift Map 3D");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY + 1);
		return thread;
	});

	static {
		WORKERS.allowCoreThreadTimeOut(true);
	}

	private static final double[] SHIFT_X = {0.5, 0.125, 0.875, 0.375};
	private static final double[] SHIFT_Y = {0.5, 0.375, 0.125, 0.875};

	private final class Job implements Runnable {
		final CubeView view;
		final int step;
		final int pass;
		final int wide;
		final int tall;
		final AtomicInteger row = new AtomicInteger();
		final AtomicInteger working = new AtomicInteger(THREADS);
		final long start = System.nanoTime();
		volatile boolean cancelled;
		volatile long took = -1;

		Job(CubeView view, int step, int pass) {
			this.view = view;
			this.step = step;
			this.pass = pass;
			this.wide = (width + step - 1) / step;
			this.tall = (height + step - 1) / step;
		}

		@Override
		public void run() {
			try {
				for (int y = row.getAndIncrement(); y < tall && !cancelled; y = row.getAndIncrement()) {
					line(y);
				}
			} catch (RuntimeException problem) {
				SwiftMapClient.LOGGER.warn("Cannot draw 3D map", problem);
				cancelled = true;
			}
			if (working.decrementAndGet() == 0) {
				took = System.nanoTime() - start;
			}
		}

		private void line(int y) {
			double shiftX = step == 1 ? SHIFT_X[pass] : step / 2.0;
			double shiftY = step == 1 ? SHIFT_Y[pass] : step / 2.0;
			for (int x = 0; x < wide; x++) {
				int color = view.color(x * step + shiftX, y * step + shiftY, width, height);
				int r = color >> 16 & 255;
				int g = color >> 8 & 255;
				int b = color & 255;
				if (step == 1) {
					int at = y * width + x;
					r = red[at] = (short) (pass == 0 ? r : red[at] + r);
					g = green[at] = (short) (pass == 0 ? g : green[at] + g);
					b = blue[at] = (short) (pass == 0 ? b : blue[at] + b);
					int count = pass + 1;
					r /= count;
					g /= count;
					b /= count;
				}
				pixels[y * wide + x] = 0xFF000000 | b << 16 | g << 8 | r;
			}
		}
	}

	private final int width;
	private final int height;
	private final int[] pixels;
	private final short[] red;
	private final short[] green;
	private final short[] blue;
	// Hai ảnh thay nhau: ghi vào ảnh không hiện.
	private final GpuMap[] images;
	private int shown = -1;
	private int shownStep = 1;
	private @Nullable Job job;
	private double perRay = 400;
	// Lượt vẽ kỹ kế tiếp cho góc nhìn này; -1 = cần vẽ nhanh trước.
	private int nextPass = -1;

	// Kích thước theo điểm ảnh thật của cửa sổ.
	CubeRenderer(int width, int height) {
		this.width = width;
		this.height = height;
		pixels = new int[width * height];
		red = new short[width * height];
		green = new short[width * height];
		blue = new short[width * height];
		images = new GpuMap[] {new GpuMap("Swift Map 3D A", width, height), new GpuMap("Swift Map 3D B", width, height)};
	}

	boolean fits(int width, int height) {
		return width == this.width && height == this.height;
	}

	// Gọi mỗi khung hình. changed: góc nhìn hoặc khối đã khác lần trước.
	void update(CubeView view, boolean changed) {
		if (changed) {
			nextPass = -1;
			if (job != null && job.step == 1) {
				job.cancelled = true;
			}
		}
		if (job != null) {
			if (job.took < 0) {
				return;
			}
			if (!job.cancelled) {
				perRay = perRay * 0.7 + 0.3 * job.took / ((double) job.wide * job.tall);
				int to = shown == 0 ? 1 : 0;
				images[to].write(pixels, job.wide, job.tall);
				shown = to;
				shownStep = job.step;
			}
			job = null;
		}
		if (nextPass >= SMOOTH) {
			return;
		}
		int step = 1;
		if (nextPass < 0) {
			step = 2;
			while (step < 6 && perRay * width * height / (step * step) > QUICK) {
				step++;
			}
		}
		job = new Job(view, step, Math.max(nextPass, 0));
		nextPass++;
		for (int i = 0; i < THREADS; i++) {
			WORKERS.execute(job);
		}
	}

	boolean sharp() {
		return nextPass >= SMOOTH && job == null;
	}

	void draw(GuiGraphicsExtractor graphics, int guiWidth, int guiHeight) {
		if (shown < 0) {
			return;
		}
		// Ảnh thưa chỉ chiếm góc trên bên trái của ảnh.
		float right = (float) width / shownStep / width;
		float bottom = (float) height / shownStep / height;
		McDraw.shape(graphics, images[shown].view(), GpuMap.edgeSampler(shownStep > 1),
				new float[] {0, 0, 0, 0, 0, guiHeight, 0, bottom, guiWidth, guiHeight, right, bottom, guiWidth, 0, right, 0}, 0, 0, guiWidth, guiHeight);
	}

	@Override
	public void close() {
		if (job != null) {
			job.cancelled = true;
		}
		images[0].close();
		images[1].close();
	}
}
