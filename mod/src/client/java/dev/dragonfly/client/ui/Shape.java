package dev.dragonfly.client.ui;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Arrays;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.state.GuiElementRenderState;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.util.Mth;
import org.joml.Matrix3x2f;
import org.jspecify.annotations.Nullable;

/**
 * Фигура из многих прямоугольников, отданная экрану одним куском: плашка со срезанными углами, верёвка с витками. По одному игра сверяла бы
 * их между собой, чтобы разложить по слоям, — а верёвка это сотни. Внутри фигуры кто добавлен позже, тот и сверху. Места — дробные: движется
 * всё по точкам экрана, а не меню.
 */
public final class Shape implements GuiElementRenderState {
	private final GuiGraphics graphics;
	private final Matrix3x2f pose;
	private final @Nullable ScreenRectangle scissor;
	/** По четыре края и по два цвета, верхний и нижний, на прямоугольник. */
	private float[] edges = new float[64];
	private int[] colors = new int[32];
	private int count;
	private float left = Float.MAX_VALUE, top = Float.MAX_VALUE, right = -Float.MAX_VALUE, bottom = -Float.MAX_VALUE;
	private @Nullable ScreenRectangle bounds;

	public Shape(GuiGraphics graphics) {
		this.graphics = graphics;
		pose = new Matrix3x2f(graphics.pose());
		scissor = graphics.scissorStack.peek();
	}

	public Shape rect(float x0, float y0, float x1, float y1, int color) {
		return fade(x0, y0, x1, y1, color, color);
	}

	/** Сверху вниз один цвет переходит в другой. */
	public Shape fade(float x0, float y0, float x1, float y1, int from, int to) {
		if (x0 >= x1 || y0 >= y1) {
			return this;
		}
		if (4 * count == edges.length) {
			edges = Arrays.copyOf(edges, 2 * edges.length);
			colors = Arrays.copyOf(colors, 2 * colors.length);
		}
		int at = 4 * count;
		edges[at] = x0;
		edges[at + 1] = y0;
		edges[at + 2] = x1;
		edges[at + 3] = y1;
		colors[2 * count] = from;
		colors[2 * count++ + 1] = to;
		left = Math.min(left, x0);
		top = Math.min(top, y0);
		right = Math.max(right, x1);
		bottom = Math.max(bottom, y1);
		return this;
	}

	/** Плашка, углы которой срезаны лесенкой в столько точек. */
	public Shape plate(float x, float y, float width, float height, int cut, int color) {
		for (int i = 0; i < cut; i++) {
			rect(x + cut - i, y + i, x + width - cut + i, y + i + 1, color);
			rect(x + cut - i, y + height - i - 1, x + width - cut + i, y + height - i, color);
		}
		return rect(x, y + cut, x + width, y + height - cut, color);
	}

	/** Рисунок точками меню: в строке любая буква, кроме точки, — закрашено. */
	public Shape dots(float x, float y, int color, String... rows) {
		for (int row = 0; row < rows.length; row++) {
			String line = rows[row];
			for (int from = 0; from < line.length(); from++) {
				int to = from;
				while (to < line.length() && line.charAt(to) != '.') {
					to++;
				}
				rect(x + from, y + row, x + to, y + row + 1, color);
				from = to;
			}
		}
		return this;
	}

	/** Готова: на экран. */
	public void show() {
		if (count > 0) {
			int x = Mth.floor(left), y = Mth.floor(top);
			ScreenRectangle all = new ScreenRectangle(x, y, Mth.ceil(right) - x, Mth.ceil(bottom) - y).transformMaxBounds(pose);
			bounds = scissor == null ? all : scissor.intersection(all);
			graphics.guiRenderState.submitGuiElement(this);
		}
	}

	@Override
	public void buildVertices(VertexConsumer to) {
		for (int i = 0; i < count; i++) {
			float x0 = edges[4 * i], y0 = edges[4 * i + 1], x1 = edges[4 * i + 2], y1 = edges[4 * i + 3];
			int from = colors[2 * i], low = colors[2 * i + 1];
			to.addVertexWith2DPose(pose, x0, y0).setColor(from);
			to.addVertexWith2DPose(pose, x0, y1).setColor(low);
			to.addVertexWith2DPose(pose, x1, y1).setColor(low);
			to.addVertexWith2DPose(pose, x1, y0).setColor(from);
		}
	}

	@Override
	public RenderPipeline pipeline() {
		return RenderPipelines.GUI;
	}

	@Override
	public TextureSetup textureSetup() {
		return TextureSetup.noTexture();
	}

	@Override
	public @Nullable ScreenRectangle scissorArea() {
		return scissor;
	}

	@Override
	public @Nullable ScreenRectangle bounds() {
		return bounds;
	}
}
