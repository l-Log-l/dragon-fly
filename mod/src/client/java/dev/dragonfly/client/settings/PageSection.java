package dev.dragonfly.client.settings;

import dev.dragonfly.client.ore.Icon;
import dev.dragonfly.client.ore.Ore;
import dev.dragonfly.client.ore.OreButton;
import dev.dragonfly.client.ore.OreNote;
import dev.dragonfly.client.ore.OreScroll;
import dev.dragonfly.client.ore.OreTitle;
import dev.dragonfly.settings.Entry;
import dev.dragonfly.settings.Page;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/** Страница настроек — своя или аддона. */
final class PageSection implements Section {
	private final Page page;
	private final ItemStack icon;
	private @Nullable Component told;

	PageSection(Page page) {
		this.page = page;
		icon = new ItemStack(page.icon);
	}

	@Override
	public Identifier id() {
		return page.id;
	}

	@Override
	public Component title() {
		return page.title();
	}

	@Override
	public ItemStack icon() {
		return icon;
	}

	@Override
	public Component group() {
		return Component.literal(page.mod);
	}

	/** Почему что-то здесь не сменить. На сам замок ещё надо навести, а это видно сразу. */
	private @Nullable Component note() {
		return page.rows().stream().map(row -> row instanceof Entry<?> entry ? Desk.note(entry) : null).filter(text -> text != null).findFirst().orElse(null);
	}

	@Override
	public boolean tick() {
		Component now = note();
		boolean other = now == null ? told != null : !now.equals(told);
		told = now;
		return other;
	}

	@Override
	public List<OreScroll.Row> rows(SettingsScreen screen) {
		List<OreScroll.Row> rows = new ArrayList<>();
		rows.add(new OreTitle(page.title(), page.about(), 14));
		rows.add(new OreNote(Icon.LOCK, Ore.BLUE, this::note));
		for (Page.Row row : page.rows()) {
			rows.add(switch (row) {
				case Page.Heading heading -> new OreTitle(heading.title(), null, 14);
				case Entry<?> entry -> Card.of(screen, entry);
			});
		}
		rows.add(new Renew());
		return rows;
	}

	/** Сменено ли здесь что-то, что можно вернуть. */
	private boolean changed() {
		return page.rows().stream().anyMatch(row -> row instanceof Entry<?> entry && Desk.lock(entry) == Desk.Lock.OPEN && !Desk.shown(entry).equals(entry.usual()));
	}

	private static <T> void renew(Entry<T> entry) {
		Desk.choose(entry, entry.usual());
	}

	/** «Вернуть обычные» под последней карточкой. Срабатывает со второго нажатия: первым её задевают и случайно. */
	private final class Renew implements OreScroll.Row {
		private static final long SURE = 4000;

		private final OreButton button = new OreButton(Component.translatable("screen.dragonfly.renew"), this::press);
		private long asked = -SURE;

		private void press() {
			if (sure()) {
				page.rows().forEach(row -> {
					if (row instanceof Entry<?> entry) {
						renew(entry);
					}
				});
				asked = -SURE;
			} else {
				asked = Util.getMillis();
			}
		}

		private boolean sure() {
			return Util.getMillis() - asked < SURE;
		}

		@Override
		public int fit(int width) {
			button.setWidth(Math.min(width - 2 * Ore.PAD, 220));
			return OreButton.HEIGHT + 2 * Ore.PAD;
		}

		@Override
		public void move(int x, int y) {
			button.setPosition(x + Ore.PAD, y + Ore.PAD);
		}

		@Override
		public void draw(GuiGraphics graphics, int mouseX, int mouseY, float part) {
			button.visible = changed();
			button.skin(sure() ? Ore.Skin.RED : Ore.Skin.LIGHT).setMessage(Component.translatable(sure() ? "screen.dragonfly.renew.sure" : "screen.dragonfly.renew"));
			button.render(graphics, mouseX, mouseY, part);
		}

		@Override
		public List<AbstractWidget> widgets() {
			return List.of(button);
		}
	}
}
