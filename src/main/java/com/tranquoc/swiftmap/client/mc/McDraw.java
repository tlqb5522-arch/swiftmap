package com.tranquoc.swiftmap.client.mc;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;

// Chỗ khác nhau giữa 26.3 và 26.4 (mỗi nhánh giữ bản riêng, xem .gitattributes).
public final class McDraw {
	private McDraw() {}

	// points: x, y, u, v cho từng đỉnh, 4 đỉnh một mảnh, xếp theo chiều trái trên, trái dưới, phải dưới, phải trên.
	private record Shape(RenderPipeline pipeline, TextureSetup textureSetup, Matrix3x2fc pose, float[] points, ScreenRectangle scissorArea, ScreenRectangle bounds)
			implements GuiElementRenderState {
		@Override
		public void buildVertices(VertexConsumer out) {
			for (int i = 0; i < points.length; i += 4) {
				out.addVertexWith2DPose(pose, points[i], points[i + 1]).setUv(points[i + 2], points[i + 3]).setColor(-1);
			}
		}
	}

	public static void shape(GuiGraphicsExtractor graphics, GpuTextureView texture, GpuSampler sampler, float[] points, int x0, int y0, int x1, int y1) {
		Matrix3x2f pose = new Matrix3x2f(graphics.pose());
		ScreenRectangle scissor = graphics.scissorStack.peek();
		ScreenRectangle bounds = new ScreenRectangle(x0, y0, x1 - x0, y1 - y0).transformMaxBounds(pose);
		if (scissor != null) {
			bounds = scissor.intersection(bounds);
		}
		if (bounds != null) {
			graphics.guiRenderState.addGuiElement(new Shape(RenderPipelines.GUI_TEXTURED, TextureSetup.singleTexture(texture, sampler), pose, points, scissor, bounds));
		}
	}

	public static void image(GuiGraphicsExtractor graphics, Identifier image, int x, int y, int size, int imageSize, int color) {
		graphics.blit(RenderPipelines.GUI_TEXTURED, image, x, y, 0, 0, size, size, imageSize, imageSize, imageSize, imageSize, color);
	}
}
