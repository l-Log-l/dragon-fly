package dev.dragonfly.client.settings;

import dev.dragonfly.client.ore.Icon;
import dev.dragonfly.client.ore.Ore;
import dev.dragonfly.client.ore.OreChoice;
import dev.dragonfly.client.ore.OreField;
import dev.dragonfly.client.ore.OreGlyph;
import dev.dragonfly.client.ore.OreScroll;
import dev.dragonfly.client.ore.OreSlider;
import dev.dragonfly.client.ore.OreSwitch;
import dev.dragonfly.client.ore.OreValue;
import dev.dragonfly.settings.Entry;
import dev.dragonfly.settings.Kind;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.ToDoubleFunction;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import org.jspecify.annotations.Nullable;

/** Карточка настройки: имя, пояснение, чем её менять и как вернуть обычное. */
abstract class Card<T> implements OreScroll.Row {
	/** Сколько места слева от имени у замка, пустоты сверху и снизу. */
	private static final int LOCK = 12, EDGE = 8;

	protected final SettingsScreen screen;
	protected final Entry<T> entry;
	protected final Component name;
	private final @Nullable Component about;
	private final List<AbstractWidget> widgets = new ArrayList<>();
	private final OreGlyph reset;
	private List<FormattedCharSequence> title = List.of(), lines = List.of();
	protected int x, y, width;
	private int height;
	/** Куда стянут ползунок общей настройки, пока его не отпустили: на сервер уйдёт только итог. */
	private @Nullable T draft;

	private Card(SettingsScreen screen, Entry<T> entry) {
		this.screen = screen;
		this.entry = entry;
		name = entry.title();
		about = entry.about();
		reset = new OreGlyph(Icon.RESET, Component.translatable("screen.dragonfly.usual", entry.said(entry.usual())), () -> choose(entry.usual()));
		widgets.add(reset);
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	static Card<?> of(SettingsScreen screen, Entry<?> entry) {
		return switch (entry.kind) {
			case Kind.Toggle ignored -> new Flip(screen, (Entry<Boolean>) entry);
			case Kind.Number kind -> {
				Stops stops = Stops.of(kind.least(), kind.most(), (Integer) entry.usual());
				yield new Slide<>(screen, (Entry<Integer>) entry, kind.range(), stops.last(), value -> stops.at(value), stop -> stops.all()[stop], String::valueOf, kind::read);
			}
			// доля на экране — в процентах: так её и вписывают
			case Kind.Part kind -> new Slide<>(screen, (Entry<Double>) entry, "0…100", 100, value -> value * 100, stop -> stop / 100.0,
					value -> String.valueOf(Math.round(value * 100)), text -> {
						Double percents = kind.read("0".equals(text) ? text : text + "e-2");
						return percents == null ? null : kind.fit(percents);
					});
			case Kind.Choice<?> kind -> new Pick(screen, entry, kind);
		};
	}

	protected final T shown() {
		return draft != null ? draft : Desk.shown(entry);
	}

	protected final void choose(T value) {
		draft = null;
		Desk.choose(entry, value);
		screen.stage().chosen(entry);
	}

	protected final void feel(T value) {
		if (!Desk.feel(entry, value)) {
			draft = value;
		}
		screen.stage().felt(entry);
	}

	protected final <W extends AbstractWidget> W add(W widget) {
		widgets.add(widget);
		return widget;
	}

	@Override
	public final List<AbstractWidget> widgets() {
		return widgets;
	}

	/** Сколько справа от имени оставлено своему. */
	abstract int beside();

	/** Сколько из этого занято сейчас: значок «вернуть» встаёт вплотную. */
	int taken() {
		return beside();
	}

	/** Мешает ли это и пояснению тоже. */
	abstract boolean aside();

	/** Подгоняет то, что под пояснением, и говорит, сколько оно займёт. */
	abstract int under(int wide);

	/** Ставит своё: справа — от этого края, снизу — с этой высоты. */
	abstract void place(int right, int low);

	@Override
	public final int fit(int wide) {
		Font font = Minecraft.getInstance().font;
		width = wide;
		int room = wide - 2 * Ore.PAD, free = room - beside() - OreGlyph.SIDE - 8;
		title = font.split(name, Math.min(free - LOCK, Ore.TEXT));
		lines = about == null ? List.of() : font.split(about, Math.min(aside() ? free : room, Ore.TEXT));
		height = EDGE + high() + under(room) + EDGE - 1;
		return height;
	}

	/** Сколько занимают имя и пояснение. */
	private int high() {
		return title.size() * Ore.LINE + (lines.isEmpty() ? 0 : 2 + lines.size() * Ore.LINE);
	}

	@Override
	public final void move(int left, int top) {
		x = left;
		y = top;
		int right = x + width - Ore.PAD;
		place(right, y + EDGE + high());
		reset.setPosition(right - taken() - OreGlyph.SIDE, y + EDGE - 4);
	}

	@Override
	public void draw(GuiGraphics graphics, int mouseX, int mouseY, float part) {
		Font font = Minecraft.getInstance().font;
		boolean locked = Desk.lock(entry) != Desk.Lock.OPEN;
		reset.visible = !locked && !shown().equals(entry.usual());
		Ore.slab(graphics, x, y, width, height);
		int left = x + Ore.PAD, at = y + EDGE;
		if (locked) {
			graphics.drawString(font, Icon.LOCK.text, left, at, Ore.DIM, false);
		}
		for (FormattedCharSequence line : title) {
			graphics.drawString(font, line, locked ? left + LOCK : left, at, locked ? Ore.DIM : Ore.WHITE, false);
			at += Ore.LINE;
		}
		for (FormattedCharSequence line : lines) {
			graphics.drawString(font, line, left, at + 2, locked ? 0xFFA1A3A5 : Ore.DIM, false);
			at += Ore.LINE;
		}
		if (mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height) {
			screen.stage().look(entry);
		}
		for (AbstractWidget widget : widgets) {
			widget.render(graphics, mouseX, mouseY, part);
		}
	}

	/** Да или нет. */
	private static final class Flip extends Card<Boolean> {
		private final OreSwitch flip;

		Flip(SettingsScreen screen, Entry<Boolean> entry) {
			super(screen, entry);
			flip = add(new OreSwitch(name, this::shown, () -> choose(!shown())));
			flip.lock(() -> Desk.why(entry));
		}

		@Override
		int beside() {
			return OreSwitch.WIDTH + 6;
		}

		@Override
		boolean aside() {
			return true;
		}

		@Override
		int under(int wide) {
			return 0;
		}

		@Override
		void place(int right, int low) {
			flip.setPosition(right - OreSwitch.WIDTH, y + 5);
		}
	}

	/** Число или доля: ползунок, а точное — от руки. */
	private static final class Slide<T> extends Card<T> {
		private static final int VALUE = 64;

		private final Function<T, String> write;
		private final Function<String, @Nullable T> read;
		private final OreSlider slider;
		private final OreValue value;
		private final OreField field;

		/** @param range что можно вписать, словами */
		Slide(SettingsScreen screen, Entry<T> entry, String range, int last, ToDoubleFunction<T> at, IntFunction<T> stop, Function<T, String> write,
				Function<String, @Nullable T> read) {
			super(screen, entry);
			this.write = write;
			this.read = read;
			value = add(new OreValue(name, () -> entry.said(shown()), this::edit));
			field = add(new OreField(name, 12).done(this::written));
			field.visible = false;
			slider = add(new OreSlider(name, last, () -> at.applyAsDouble(shown()), step -> feel(stop.apply(step)), () -> choose(shown()), () -> entry.said(shown())));
			slider.lock(() -> Desk.why(entry));
			value.lock(() -> Desk.why(entry));
			value.hint(Component.translatable("screen.dragonfly.write", range));
		}

		private void edit() {
			value.visible = false;
			field.visible = true;
			field.setValue(write.apply(shown()));
			field.moveCursorToStart(false);
			field.moveCursorToEnd(true);
			screen.write(field);
		}

		/** Непонятное не берёт: остаётся то, что было. */
		private void written() {
			field.visible = false;
			value.visible = true;
			T now = read.apply(field.getValue().strip().replace(',', '.').replace("%", "").replace(" ", ""));
			if (now != null) {
				choose(entry.kind.fit(now));
			}
		}

		@Override
		int beside() {
			return VALUE;
		}

		@Override
		int taken() {
			return field.visible ? VALUE + 2 : value.getWidth();
		}

		@Override
		boolean aside() {
			return false;
		}

		@Override
		int under(int wide) {
			slider.setWidth(wide);
			return 6 + OreSlider.HEIGHT;
		}

		@Override
		void place(int right, int low) {
			value.place(right + 4, y + EDGE - 2);
			field.place(right - VALUE, y + EDGE - 5, VALUE);
			slider.setPosition(x + Ore.PAD, low + 6);
		}
	}

	/** Одно из нескольких. */
	private static final class Pick<E extends Enum<E>> extends Card<E> {
		private final OreChoice choice;

		Pick(SettingsScreen screen, Entry<E> entry, Kind.Choice<E> kind) {
			super(screen, entry);
			List<E> all = List.of(kind.all().getEnumConstants());
			choice = add(new OreChoice(name, all.stream().map(entry::said).toList(), () -> all.indexOf(shown()), at -> choose(all.get(at))));
			choice.lock(() -> Desk.why(entry));
		}

		@Override
		int beside() {
			return 0;
		}

		@Override
		boolean aside() {
			return false;
		}

		@Override
		int under(int wide) {
			return 6 + choice.fit(wide);
		}

		@Override
		void place(int right, int low) {
			choice.setPosition(x + Ore.PAD, low + 6);
		}
	}
}
