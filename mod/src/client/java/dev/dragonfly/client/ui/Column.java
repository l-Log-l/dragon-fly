package dev.dragonfly.client.ui;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractContainerWidget;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.navigation.ScreenDirection;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import org.jspecify.annotations.Nullable;

/** Столбец строк, который прокручивается, — плавно и с точностью до точки экрана. Рисуются только строки, которые видны. */
public class Column extends AbstractContainerWidget {
	/** Строка: сама считает свою высоту и сама ставит свои кнопки. */
	public interface Row {
		/** Подгоняет себя под ширину и говорит, сколько займёт в высоту — вместе с пустотой до следующей. */
		int fit(int width);

		/** Встаёт сюда — всякий раз, когда столбец сдвинулся. */
		void move(int x, int y);

		void draw(GuiGraphics graphics, int mouseX, int mouseY, float part);

		default List<? extends AbstractWidget> widgets() {
			return List.of();
		}
	}

	/** Сколько у правого края оставлено прокрутке. */
	public static final int BAR = 12;
	private static final int THUMB = 3, SHADE = 12;
	/** Как быстро догоняет колесо, в долях за секунду. */
	private static final float CHASE = 24;

	private final List<? extends Row> rows;
	private final List<AbstractWidget> widgets = new ArrayList<>();
	/** Где начинается строка, если считать от верха первой; последнее число — где кончаются все. */
	private final int[] tops;
	private Consumer<GuiGraphics> under = graphics -> {
	};
	private double shown;
	private long last = Util.getMillis();

	public Column(Component name, List<? extends Row> rows, int x, int y, int width, int height) {
		super(x, y, width, height, name);
		this.rows = rows;
		tops = new int[rows.size() + 1];
		rows.forEach(row -> widgets.addAll(row.widgets()));
		refit();
	}

	/** Что нарисовать под строками: оно ездит вместе с ними. */
	public Column under(Consumer<GuiGraphics> work) {
		under = work;
		return this;
	}

	/** Строка стала другой высоты: пересчитать все. */
	public final void refit() {
		for (int i = 0; i < rows.size(); i++) {
			tops[i + 1] = tops[i] + rows.get(i).fit(width - BAR);
		}
		refreshScrollAmount();
		place();
	}

	private void place() {
		int off = getY() - Mth.floor(shown);
		for (int i = 0; i < rows.size(); i++) {
			rows.get(i).move(getX(), off + tops[i]);
		}
	}

	/** Сразу сюда, без плавности: экран только что открыт или пересобран. */
	public void jump(double amount) {
		setScrollAmount(amount);
		shown = scrollAmount();
		place();
	}

	@Override
	protected int contentHeight() {
		return tops[rows.size()];
	}

	@Override
	protected double scrollRate() {
		return 36;
	}

	@Override
	protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float part) {
		long now = Util.getMillis();
		double left = scrollAmount() - shown;
		shown = Math.abs(left) < 0.2 ? scrollAmount() : shown + left * (1 - Math.exp(-CHASE * Math.min(now - last, 100) / 1000.0));
		last = now;
		place();

		graphics.enableScissor(getX(), getY(), getRight(), getBottom());
		graphics.pose().pushMatrix();
		// кнопки стоят на целых точках меню, а едет столбец по точкам экрана
		int fine = Minecraft.getInstance().getWindow().getGuiScale();
		graphics.pose().translate(0, -(float) Math.floor(Mth.frac(shown) * fine) / fine);
		under.accept(graphics);
		boolean inside = isHovered() && !over(mouseX, mouseY);
		for (int i = 0; i < rows.size(); i++) {
			int top = getY() - Mth.floor(shown) + tops[i];
			if (top + tops[i + 1] - tops[i] >= getY() && top <= getBottom()) {
				rows.get(i).draw(graphics, inside ? mouseX : -1, inside ? mouseY : -1, part);
			}
		}
		graphics.pose().popMatrix();
		// у края, за которым есть ещё, строки уходят в тень листа
		int above = shade(shown), below = shade(maxScrollAmount() - shown), right = getRight() - BAR;
		new Shape(graphics).fade(getX(), getY(), right, getY() + SHADE, above, Paint.SHEET & 0xFFFFFF)
				.fade(getX(), getBottom() - SHADE, right, getBottom(), Paint.SHEET & 0xFFFFFF, below).show();
		graphics.disableScissor();
		renderScrollbar(graphics, mouseX, mouseY);
	}

	/** @param left сколько ещё прокручивать в эту сторону */
	private static int shade(double left) {
		return (int) (Math.clamp(left / SHADE, 0, 1) * 0xD0) << 24 | Paint.SHEET & 0xFFFFFF;
	}

	private boolean over(double x, double y) {
		return scrollbarVisible() && isOverScrollbar(x, y);
	}

	@Override
	protected boolean isOverScrollbar(double x, double y) {
		return x >= getRight() - BAR + 2 && x < getRight() && y >= getY() && y < getBottom();
	}

	@Override
	protected void renderScrollbar(GuiGraphics graphics, int mouseX, int mouseY) {
		if (!scrollbarVisible()) {
			return;
		}
		boolean over = isHovered() && over(mouseX, mouseY);
		int x = getRight() - 4 - THUMB, high = scrollerHeight();
		float y = getY() + Paint.snap(shown / maxScrollAmount() * (height - high));
		new Shape(graphics).rect(x, getY(), x + THUMB, getBottom(), 0xC007100E).rect(x, y, x + THUMB, y + high, over ? 0xFF7FD3B5 : 0xFF5FB79A).show();
		if (over) {
			graphics.requestCursor(CursorTypes.POINTING_HAND);
		}
	}

	@Override
	protected int scrollerHeight() {
		return Mth.clamp(height * height / Math.max(1, contentHeight()), 24, Math.max(24, height - 8));
	}

	/** Выбранное с клавиатуры въезжает на экран само. */
	@Override
	public void setFocused(@Nullable GuiEventListener focused) {
		super.setFocused(focused);
		if (focused != null && Minecraft.getInstance().getLastInputType().isKeyboard()) {
			ScreenRectangle there = focused.getRectangle();
			int above = there.top() - getY() - 34, below = there.bottom() - getBottom() + 24;
			if (above < 0) {
				setScrollAmount(shown + above);
			} else if (below > 0) {
				setScrollAmount(shown + below);
			}
		}
	}

	/** Стрелками сюда заходят с любого места: столбец целиком выше экрана. */
	@Override
	public ScreenRectangle getBorderForArrowNavigation(ScreenDirection from) {
		return new ScreenRectangle(getX(), getY(), width, Math.max(height, contentHeight()));
	}

	@Override
	public List<? extends GuiEventListener> children() {
		return widgets;
	}

	@Override
	public List<AbstractWidget> getNarratables() {
		return widgets;
	}

	@Override
	protected void updateWidgetNarration(NarrationElementOutput output) {
	}
}
