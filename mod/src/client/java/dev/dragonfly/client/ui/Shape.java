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
 * Фигура из многих граней, отданная экрану одним куском: плашка со срезанными углами, верёвка с витками, облака. По одной игра сверяла бы
 * их между собой, чтобы разложить по слоям, — а верёвка это сотни. Внутри фигуры кто добавлен позже, тот и сверху. Места — дробные: движется
 * всё по точкам экрана, а не меню.
 */
public final class Shape implements GuiElementRenderState {
	private final GuiGraphics graphics;
	private final Matrix3x2f pose;
	private final @Nullable ScreenRectangle scissor;
	/** По четыре угла на грань — левый верхний, левый нижний, правый нижний, правый верхний, — и у каждого свой цвет. */
	private float[] corners = new float[128];
	private int[] colors = new int[64];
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
		return x0 >= x1 || y0 >= y1 ? this : quad(x0, y0, x0, y1, x1, y1, x1, y0, from, to, to, from);
	}

	/** Четырёхугольник, какой угодно, и в каждом углу свой цвет. Обходить против часовой стрелки: левый верхний, левый нижний и дальше. */
	public Shape quad(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3, int color0, int color1, int color2, int color3) {
		if (4 * count == colors.length) {
			corners = Arrays.copyOf(corners, 2 * corners.length);
			colors = Arrays.copyOf(colors, 2 * colors.length);
		}
		corner(4 * count, x0, y0, color0);
		corner(4 * count + 1, x1, y1, color1);
		corner(4 * count + 2, x2, y2, color2);
		corner(4 * count + 3, x3, y3, color3);
		count++;
		return this;
	}

	private void corner(int at, float x, float y, int color) {
		corners[2 * at] = x;
		corners[2 * at + 1] = y;
		colors[at] = color;
		left = Math.min(left, x);
		top = Math.min(top, y);
		right = Math.max(right, x);
		bottom = Math.max(bottom, y);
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
		for (int i = 0; i < 4 * count; i++) {
			to.addVertexWith2DPose(pose, corners[2 * i], corners[2 * i + 1]).setColor(colors[i]);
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
