package dev.dragonfly.client.settings;

import dev.dragonfly.DragonFly;
import dev.dragonfly.client.ore.Ore;
import dev.dragonfly.client.ore.OreButton;
import dev.dragonfly.client.ore.OreField;
import dev.dragonfly.client.ore.OreScreen;
import dev.dragonfly.client.ore.OreScroll;
import dev.dragonfly.client.ore.OreTab;
import dev.dragonfly.settings.Book;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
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

/** Настройки Dragon Fly и всех, кто построен на нём: слева живой пример и разделы, справа — то, что в открытом. */
public final class SettingsScreen extends OreScreen {
	/** Шире этого панель не растёт: по краям остаётся виден мир. */
	private static final int MOST = 800;
	private static final int GAP = 8;

	/** Какой раздел был открыт в прошлый раз и где в каждом остановились: экран закрывают, чтобы посмотреть, и открывают снова. */
	private static Identifier lastOpen = DragonFly.id("effects");
	private static final Map<Identifier, Double> PLACES = new HashMap<>();

	private final Stage stage = new Stage();
	private final List<Section> sections = new ArrayList<>();
	private Section open;
	private OreScroll side, content;
	/** Поле, в которое сейчас пишут. */
	private @Nullable OreField field;
	private int left, wide, narrow;
	private int tall;

	public SettingsScreen(@Nullable Screen from) {
		super(Component.translatable("screen.dragonfly.settings"), from);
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
	protected void init() {
		super.init();
		field = null;
		sections.clear();
		Book.pages().forEach(page -> sections.add(new PageSection(page)));
		open = sections.stream().filter(section -> section.id().equals(lastOpen)).findFirst().orElse(sections.getFirst());

		wide = Math.min(width, MOST);
		left = (width - wide) / 2;
		narrow = Mth.clamp(wide * 3 / 10, 112, 200);
		// картинка — как у нового мира в Bedrock, 16:9, но низкому окну нужнее разделы
		tall = Math.min((narrow - 2 * GAP) * 9 / 16, (height - HEAD) * 3 / 10);
		OreButton drop = new OreButton(Component.translatable("screen.dragonfly.drop"), stage::drop).skin(Ore.Skin.GREEN).big();
		drop.setRectangle(narrow - 2 * GAP, OreButton.BIG, left + GAP, HEAD + GAP + tall + 4);
		addRenderableWidget(drop);

		int top = drop.getBottom() + GAP;
		side = new OreScroll(getTitle(), menu(), left, top, narrow, height - top);
		addRenderableWidget(side);
		show();
	}

	/** Разделы под именами модов; единственному моду надпись не нужна. */
	private List<OreScroll.Row> menu() {
		List<OreScroll.Row> rows = new ArrayList<>();
		Component group = null;
		for (Section section : sections) {
			if (!section.group().equals(group) && (group != null || sections.stream().anyMatch(other -> !other.group().equals(section.group())))) {
				rows.add(new Group(section.group()));
			}
			group = section.group();
			rows.add(new Tab(new OreTab(section.title(), section.icon(), () -> open == section, () -> open(section))));
		}
		return rows;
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
		content = addRenderableWidget(new OreScroll(open.title(), open.rows(this), left + narrow, HEAD, wide - narrow, height - HEAD));
		content.jump(PLACES.getOrDefault(open.id(), 0.0));
	}

	private void remember() {
		PLACES.put(open.id(), content.scrollAmount());
	}

	/** Отсюда пишут. */
	void write(OreField into) {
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

	@Override
	protected void panel(GuiGraphics graphics, int mouseX, int mouseY) {
		int right = left + wide, split = left + narrow;
		graphics.fill(left, HEAD, split, height, Ore.FLOOR);
		graphics.fill(split, HEAD, right, height, Ore.SLAB);
		graphics.fill(split - 1, HEAD, split, height, Ore.INK);
		if (left > 0) {
			graphics.fill(left - 1, HEAD, left, height, Ore.INK);
			graphics.fill(right, HEAD, right + 1, height, Ore.INK);
		}
		int x = left + GAP, y = HEAD + GAP;
		graphics.fill(x, y, x + narrow - 2 * GAP, y + tall, Ore.INK);
		stage.draw(graphics, x + 1, y + 1, narrow - 2 * GAP - 2, tall - 2);
		graphics.fill(left, side.getY() - 1, split - 1, side.getY(), Ore.INK);
	}

	@Override
	protected void over(GuiGraphics graphics, int mouseX, int mouseY, float part) {
		String version = FabricLoader.getInstance().getModContainer(DragonFly.ID).orElseThrow().getMetadata().getVersion().getFriendlyString();
		if (width > 420) {
			graphics.drawString(font, version, width - font.width(version) - 8, 7, 0xFF6E7073, false);
		}
	}

	/** Чьи дальше разделы. */
	private record Group(Component name, int[] place) implements OreScroll.Row {
		Group(Component name) {
			this(name, new int[2]);
		}

		@Override
		public int fit(int width) {
			return 18;
		}

		@Override
		public void move(int x, int y) {
			place[0] = x;
			place[1] = y;
		}

		@Override
		public void draw(GuiGraphics graphics, int mouseX, int mouseY, float part) {
			graphics.drawString(Minecraft.getInstance().font, name, place[0] + 9, place[1] + 7, Ore.FAINT, false);
		}
	}

	private record Tab(OreTab tab) implements OreScroll.Row {
		@Override
		public int fit(int width) {
			// полоса прокрутки поверх: разделу нужен весь столбец
			tab.setWidth(width + OreScroll.BAR - 1);
			return OreTab.HEIGHT;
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
