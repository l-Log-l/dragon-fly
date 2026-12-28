package dev.dragonfly.client.ui;

import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jspecify.annotations.Nullable;

/**
 * Экран Dragon Fly: сверху «назад», имя мода и чей это экран, ниже — лист со своим.
 *
 * <p>У игры меню на весь экран бывает таким крупным, что две колонки не встают. Пока открыт этот экран, увеличение ровно такое, чтобы встали, но
 * не больше выбранного игроком; закрылся — возвращается прежнее. В настройках игры ничего не меняется.
 */
public abstract class SheetScreen extends Screen {
	/** На меньшем рядом с листом ничего не помещается. */
	private static final int WIDE = 560, HIGH = 315;
	/** Мельче, чем в две точки экрана, буквы не читаются. */
	private static final int LEAST = 2;
	private static final int SHADE = 0xFF12302F;
	private static final Component NAME = Paint.block("DRAGON FLY");

	private final @Nullable Screen from;
	private final Component sub;

	/** @param sub чей это экран, одним словом: оно мелко стоит рядом с именем мода */
	protected SheetScreen(Component title, Component sub, @Nullable Screen from) {
		super(title);
		this.sub = sub;
		this.from = from;
	}

	private int usual() {
		return minecraft.getWindow().calculateScale(minecraft.options.guiScale().get(), minecraft.isEnforceUnicode());
	}

	private void zoom() {
		Window window = minecraft.getWindow();
		int fits = Math.min(window.getWidth() / WIDE, window.getHeight() / HIGH);
		window.setGuiScale(Math.min(usual(), Math.max(fits, LEAST)));
	}

	/** Хватает ли места, чтобы рядом с листом было что-то ещё. */
	protected final boolean roomy() {
		return width >= WIDE;
	}

	/** Где кончается шапка. */
	protected final int head() {
		return roomy() ? 40 : 30;
	}

	/** Поле у левого края. */
	protected int edge() {
		return roomy() ? 12 : 6;
	}

	@Override
	public void added() {
		zoom();
	}

	@Override
	public void removed() {
		Hint.forget();
		minecraft.getWindow().setGuiScale(usual());
	}

	@Override
	public void resize(int width, int height) {
		zoom();
		super.resize(minecraft.getWindow().getGuiScaledWidth(), minecraft.getWindow().getGuiScaledHeight());
	}

	@Override
	public void onClose() {
		minecraft.setScreen(from);
	}

	@Override
	protected void init() {
		Back back = new Back();
		back.setPosition(edge(), head() / 2 - 12 + (roomy() ? 0 : 3));
		addRenderableWidget(back);
	}

	@Override
	public void render(GuiGraphics graphics, int mouseX, int mouseY, float part) {
		panel(graphics, mouseX, mouseY);
		int x = edge() + 28, y = head() / 2 - 9 + (roomy() ? 0 : 1);
		graphics.pose().pushMatrix();
		graphics.pose().translate(x, y);
		graphics.pose().scale(2);
		graphics.drawString(font, NAME, 1, 1, SHADE, false);
		graphics.drawString(font, NAME, 0, 0, Paint.CREAM, false);
		graphics.pose().popMatrix();
		x += 2 * font.width(NAME) + 6;
		graphics.drawString(font, sub, x + 1, y + 9, SHADE, false);
		graphics.drawString(font, sub, x, y + 8, 0xFFD9ECDF, false);
		super.render(graphics, mouseX, mouseY, part);
		over(graphics, mouseX, mouseY, part);
		Hint.draw(graphics, font, width, height);
	}

	/** То, что под кнопками. */
	protected abstract void panel(GuiGraphics graphics, int mouseX, int mouseY);

	/** То, что поверх них. */
	protected void over(GuiGraphics graphics, int mouseX, int mouseY, float part) {
	}

	/** «Назад» — в левом углу. */
	private final class Back extends Control {
		private final Spring slide = new Spring(40, 0.45);

		Back() {
			super(18, 18, CommonComponents.GUI_BACK);
		}

		@Override
		protected void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off) {
			new Shape(graphics).plate(getX(), getY(), 18, 18, 2, isHovered() ? held() ? Paint.DEEP : Paint.LIT : Paint.SHEET).show();
			graphics.pose().pushMatrix();
			graphics.pose().translate(Paint.snap(slide.follow(isHovered() ? -1 : 0)), 0);
			graphics.drawString(font, Icon.BACK.text, getX() + 6, getY() + 6, Paint.CREAM, false);
			graphics.pose().popMatrix();
		}

		@Override
		protected void press(double x, double y) {
			onClose();
		}

		@Override
		protected MutableComponent createNarrationMessage() {
			return wrapDefaultNarrationMessage(getMessage());
		}
	}
}
