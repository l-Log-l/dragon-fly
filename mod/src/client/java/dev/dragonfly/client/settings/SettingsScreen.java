package dev.dragonfly.client.settings;

import dev.dragonfly.DragonFly;
import dev.dragonfly.client.ui.Button;
import dev.dragonfly.client.ui.Column;
import dev.dragonfly.client.ui.Field;
import dev.dragonfly.client.ui.Paint;
import dev.dragonfly.client.ui.Shape;
import dev.dragonfly.client.ui.SheetScreen;
import dev.dragonfly.client.ui.Spring;
import dev.dragonfly.client.ui.Tab;
import dev.dragonfly.settings.Book;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;

/**
 * Настройки Dragon Fly и всех, кто построен на нём. На листе слева разделы, справа — то, что в открытом, а рядом с листом висит живой островок:
 * на нём видно и слышно, что настройка делает. Тесно — островок переезжает в окошко над разделами.
 */
public final class SettingsScreen extends SheetScreen {
	/** Шире этого лист не растёт: длинную карточку неудобно читать. Островку — от стольких до стольких. */
	private static final int SHEET = 562, ISLE = 190, ISLE_MOST = 420;
	private static final int PAD = 6;

	/** Какой раздел был открыт в прошлый раз и где в каждом остановились: экран закрывают, чтобы посмотреть, и открывают снова. */
	private static Identifier lastOpen = DragonFly.id("effects");
	private static final Map<Identifier, Double> PLACES = new HashMap<>();

	private final Stage stage = new Stage();
	private final List<Section> sections = new ArrayList<>();
	private final List<Tab> tabs = new ArrayList<>();
	private final Spring lit = new Spring(26, 0.7);
	private Section open;
	private Column side, content;
	/** Поле, в которое сейчас пишут. */
	private @Nullable Field field;
	/** Лист и столбец разделов на нём. */
	private int left, top, wide, tall, narrow;
	/** Островок. */
	private int isleX, isleY, isleWide, isleTall;

	public SettingsScreen(@Nullable Screen from) {
		super(Component.translatable("screen.dragonfly.settings"), Component.translatable("screen.dragonfly.settings.short"), from);
	}

	/** Сразу с этим разделом. */
	public SettingsScreen(@Nullable Screen from, Identifier section) {
		this(from);
		lastOpen = section;
	}

	Stage stage() {
		return stage;
	}

	@Override
	protected int edge() {
		return roomy() ? Math.max((width - SHEET - ISLE_MOST) / 2, 12) : super.edge();
	}

	@Override
	protected void init() {
		super.init();
		field = null;
		sections.clear();
		Book.pages().forEach(page -> sections.add(new PageSection(page)));
		open = sections.stream().filter(section -> section.id().equals(lastOpen)).findFirst().orElse(sections.getFirst());

		left = edge();
		top = head();
		tall = height - top - (roomy() ? 8 : PAD);
		Button drop = new Button(Component.translatable("screen.dragonfly.drop"), stage::drop).big();
		int list = top + 10;
		if (roomy()) {
			isleWide = Mth.clamp(Math.max(width * 34 / 100, width - left - SHEET - 12), ISLE, ISLE_MOST);
			wide = Math.min(width - left - isleWide, SHEET);
			narrow = Mth.clamp(sections.stream().mapToInt(section -> font.width(section.title())).max().orElse(0) + 42, 100, 132);
			isleX = left + wide;
			isleY = 0;
			isleTall = height;
			drop.setWidth(Math.min(font.width(Paint.block(drop.getMessage())) + 44, isleWide - 20));
			drop.setPosition(isleX + (isleWide - drop.getWidth()) / 2, height - 10 - Button.BIG);
		} else {
			wide = width - 2 * left;
			narrow = Mth.clamp(wide * 3 / 10, 100, 132);
			// картинка — 16:9, но низкому окну нужнее разделы
			isleX = left + PAD;
			isleY = top + PAD;
			isleWide = narrow - PAD;
			isleTall = Math.min(isleWide * 9 / 16, tall * 3 / 10);
			drop.setRectangle(isleWide, Button.BIG, isleX, isleY + isleTall + 4);
			list = drop.getBottom() + PAD;
		}
		addRenderableWidget(drop);
		int room = top + tall - PAD - list;
		side = new Column(getTitle(), menu(room), left + PAD, list, narrow, room).under(this::light);
		addRenderableWidget(side);
		show();
	}

	/** Разделы под именами модов; единственному моду надпись не нужна. Не встают в эту высоту — справа останется место прокрутке. */
	private List<Column.Row> menu(int room) {
		List<Column.Row> rows = new ArrayList<>();
		int spare = sections.size() * (Tab.HEIGHT + 2) + 20 > room ? 2 : Column.BAR - 4;
		tabs.clear();
		Component group = null;
		for (Section section : sections) {
			if (!section.group().equals(group) && (group != null || sections.stream().anyMatch(other -> !other.group().equals(section.group())))) {
				rows.add(new Label(section.group().getString().toUpperCase(Locale.ROOT), group == null ? 0 : 6));
			}
			group = section.group();
			Tab tab = new Tab(section.title(), section.icon(), () -> open == section, () -> open(section));
			tabs.add(tab);
			rows.add(new Place(tab, spare));
		}
		rows.add(new Label(FabricLoader.getInstance().getModContainer(DragonFly.ID).orElseThrow().getMetadata().getVersion().getFriendlyString(), 6));
		return rows;
	}

	/** Подложка под открытым разделом: переезжает к новому, а не перескакивает. */
	private void light(GuiGraphics graphics) {
		Tab tab = tabs.get(sections.indexOf(open));
		// место — от верха столбца: прокрутка не должна её раскачивать
		int off = tabs.getFirst().getY();
		float y = off + Paint.snap(lit.follow(tab.getY() - off));
		new Shape(graphics).plate(tab.getX(), y, tab.getWidth() + 4, Tab.HEIGHT, 2, Paint.LIT).show();
	}

	private void open(Section section) {
		if (open != section) {
			remember();
			open = section;
			lastOpen = section.id();
			removeWidget(content);
			show();
			triggerImmediateNarration(true);
		}
	}

	private void show() {
		open.tick();
		int x = left + narrow + 14;
		content = addRenderableWidget(new Column(open.title(), open.rows(this), x, top + 4, left + wide - x, tall - 6));
		content.jump(PLACES.getOrDefault(open.id(), 0.0));
	}

	private void remember() {
		PLACES.put(open.id(), content.scrollAmount());
	}

	/** Отсюда пишут. */
	void write(Field into) {
		field = into;
		content.setFocused(into);
		setFocused(content);
	}

	@Override
	public void tick() {
		stage.tick();
		if (open.tick()) {
			content.refit();
		}
	}

	@Override
	public void removed() {
		remember();
		// недописанное число — тоже выбор: экран закрывают и не нажав Enter
		if (field != null && field.isFocused()) {
			field.setFocused(false);
		}
		stage.close();
		super.removed();
	}

	@Override
	protected void rebuildWidgets() {
		remember();
		super.rebuildWidgets();
	}

	@Override
	public boolean isPauseScreen() {
		return open == null || open.still();
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean twice) {
		if (field != null && field.isFocused() && !field.isMouseOver(event.x(), event.y())) {
			content.setFocused(null);
		}
		return super.mouseClicked(event, twice);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.isEscape() && field != null && field.isFocused()) {
			field.cancel();
			return true;
		}
		// Ctrl+Tab листает разделы, как вкладки у самой игры
		if (event.isCycleFocus() && event.hasControlDown()) {
			int way = event.hasShiftDown() ? -1 : 1;
			open(sections.get(Math.floorMod(sections.indexOf(open) + way, sections.size())));
			return true;
		}
		return super.keyPressed(event);
	}

	/** В просторном окне вокруг островка небо, и размытый мир под ним не нужен. */
	@Override
	public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float part) {
		if (roomy()) {
			stage.sky(graphics, width, height);
		} else {
			super.renderBackground(graphics, mouseX, mouseY, part);
		}
	}

	@Override
	protected void panel(GuiGraphics graphics, int mouseX, int mouseY) {
		if (roomy()) {
			stage.draw(graphics, isleX, isleY, isleWide, isleTall);
		}
		Paint.sheet(graphics, left, top, wide, tall);
		if (!roomy()) {
			new Shape(graphics).plate(isleX, isleY, isleWide, isleTall, 1, Paint.INK).show();
			stage.sky(graphics, isleX + 1, isleY + 1, isleWide - 2, isleTall - 2);
			stage.draw(graphics, isleX + 1, isleY + 1, isleWide - 2, isleTall - 2);
		}
	}

	/** Приглушённая строка: чьи дальше разделы, какая это сборка. */
	private static final class Label implements Column.Row {
		private final String text;
		private final int above;
		private int x, y;

		Label(String text, int above) {
			this.text = text;
			this.above = above;
		}

		@Override
		public int fit(int width) {
			return above + 12;
		}

		@Override
		public void move(int left, int top) {
			x = left;
			y = top + above;
		}

		@Override
		public void draw(GuiGraphics graphics, int mouseX, int mouseY, float part) {
			graphics.drawString(Minecraft.getInstance().font, text, x + 9, y, Paint.MOSS, false);
		}
	}

	/** @param spare сколько из места прокрутки раздел забирает себе */
	private record Place(Tab tab, int spare) implements Column.Row {
		@Override
		public int fit(int width) {
			tab.setWidth(width + spare);
			return Tab.HEIGHT + 2;
		}

		@Override
		public void move(int x, int y) {
			tab.setPosition(x, y);
		}

		@Override
		public void draw(GuiGraphics graphics, int mouseX, int mouseY, float part) {
			tab.render(graphics, mouseX, mouseY, part);
		}

		@Override
		public List<AbstractWidget> widgets() {
			return List.of(tab);
		}
	}
}
