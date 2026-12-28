package dev.dragonfly.client.ore;

import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jspecify.annotations.Nullable;

/**
 * Экран в виде новых меню Bedrock: светлая шапка с кнопкой «назад», под ней — своё.
 *
 * <p>У игры меню на весь экран бывает таким крупным, что две колонки не встают. Пока открыт этот экран, увеличение ровно такое, чтобы встали, но
 * не больше выбранного игроком; закрылся — возвращается прежнее. В настройках игры ничего не меняется.
 */
public abstract class OreScreen extends Screen {
	/** На меньшем две колонки тесны. */
	private static final int WIDE = 560, HIGH = 315;
	/** Мельче, чем в две точки экрана, буквы не читаются. */
	private static final int LEAST = 2;
	/** Высота шапки вместе с кромкой. */
	protected static final int HEAD = 24;

	private final @Nullable Screen from;

	protected OreScreen(Component title, @Nullable Screen from) {
		super(title);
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

	@Override
	public void added() {
		zoom();
	}

	@Override
	public void removed() {
		OreHint.forget();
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
		addRenderableWidget(new Back());
	}

	@Override
	public void render(GuiGraphics graphics, int mouseX, int mouseY, float part) {
		panel(graphics, mouseX, mouseY);
		graphics.fill(0, 0, width, HEAD - 3, Ore.HEAD);
		graphics.fill(0, HEAD - 3, width, HEAD - 1, Ore.DIM);
		graphics.fill(0, HEAD - 1, width, HEAD, Ore.INK);
		Component name = OreButton.clip(Ore.block(getTitle()), width - 2 * HEAD - 8);
		graphics.drawString(font, name, (width - font.width(name)) / 2, (HEAD - 3 - 8) / 2 + 1, Ore.INK, false);
		super.render(graphics, mouseX, mouseY, part);
		over(graphics, mouseX, mouseY, part);
		OreHint.draw(graphics, font, width, height);
	}

	/** Панели под кнопками. */
	protected abstract void panel(GuiGraphics graphics, int mouseX, int mouseY);

	/** То, что поверх кнопок. */
	protected void over(GuiGraphics graphics, int mouseX, int mouseY, float part) {
	}

	/** «Назад» — в левом углу шапки. */
	private final class Back extends OreControl {
		Back() {
			super(HEAD, HEAD - 3, CommonComponents.GUI_BACK);
		}

		@Override
		protected void paint(GuiGraphics graphics, int mouseX, int mouseY, boolean off) {
			if (isHovered()) {
				graphics.fill(getX(), getY(), getRight(), getBottom(), held() ? Ore.PALE : 0xFFF4F6F9);
			}
			graphics.fill(getRight() - 1, getY(), getRight(), getBottom(), Ore.DIM);
			graphics.fill(getRight(), getY(), getRight() + 1, getBottom(), Ore.WHITE);
			graphics.drawString(font, Icon.BACK.text, getX() + 8, getY() + 7, Ore.INK, false);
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
