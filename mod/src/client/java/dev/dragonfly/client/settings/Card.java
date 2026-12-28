package dev.dragonfly.client.settings;

import dev.dragonfly.client.ui.Choice;
import dev.dragonfly.client.ui.Column;
import dev.dragonfly.client.ui.Field;
import dev.dragonfly.client.ui.Glyph;
import dev.dragonfly.client.ui.Icon;
import dev.dragonfly.client.ui.Paint;
import dev.dragonfly.client.ui.Rope;
import dev.dragonfly.client.ui.Switch;
import dev.dragonfly.client.ui.Value;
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
abstract class Card<T> implements Column.Row {
	/** Сколько пустоты по краям и между карточками, сколько места слева от имени у замка. */
	private static final int PAD = 8, GAP = 4, LOCK = 12;

	protected final SettingsScreen screen;
	protected final Entry<T> entry;
	protected final Component name;
	private final @Nullable Component about;
	private final List<AbstractWidget> widgets = new ArrayList<>();
	private final Glyph reset;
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
		reset = new Glyph(Icon.RESET, Component.translatable("screen.dragonfly.usual", entry.said(entry.usual())), () -> choose(entry.usual()));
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

	/** Не то, что обычно. */
	protected final boolean own() {
		return !shown().equals(entry.usual());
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
		int room = wide - 2 * PAD, free = room - beside() - Glyph.SIDE - 4;
		title = font.split(name, Math.min(free - LOCK, Paint.TEXT));
		lines = about == null ? List.of() : font.split(about, Math.min(aside() ? free : room, Paint.TEXT));
		height = PAD - 1 + high() + under(room) + PAD - 2;
		return height + GAP;
	}

	/** Сколько занимают имя и пояснение. */
	private int high() {
		return title.size() * Paint.STEP + (lines.isEmpty() ? 0 : 1 + lines.size() * Paint.STEP);
	}

	@Override
	public final void move(int left, int top) {
		x = left;
		y = top;
		int right = x + width - PAD;
		place(right, y + PAD - 1 + high());
		reset.setPosition(right - taken() - Glyph.SIDE, y + 4);
	}

	@Override
	public void draw(GuiGraphics graphics, int mouseX, int mouseY, float part) {
		Font font = Minecraft.getInstance().font;
		boolean locked = Desk.lock(entry) != Desk.Lock.OPEN;
		boolean over = mouseX >= x && mouseX < x + width && mouseY >= y && mouseY < y + height;
		if (over) {
			screen.stage().look(entry);
		}
		reset.visible = !locked && own();
		Paint.card(graphics, x, y, width, height, over);
		int left = x + PAD, at = y + PAD - 1;
		if (locked) {
			graphics.drawString(font, Icon.LOCK.text, left, at, Paint.SAGE, false);
		}
		for (FormattedCharSequence line : title) {
			graphics.drawString(font, line, locked ? left + LOCK : left, at, locked ? Paint.SAGE : Paint.CREAM, false);
			at += Paint.STEP;
		}
		for (FormattedCharSequence line : lines) {
			graphics.drawString(font, line, left, at + 1, locked ? 0xFF93A99A : Paint.SAGE, false);
			at += Paint.STEP;
		}
		for (AbstractWidget widget : widgets) {
			widget.render(graphics, mouseX, mouseY, part);
		}
	}

	/** Да или нет. */
	private static final class Flip extends Card<Boolean> {
		private final Switch flip;

		Flip(SettingsScreen screen, Entry<Boolean> entry) {
			super(screen, entry);
			flip = add(new Switch(name, this::shown, this::own, () -> choose(!shown())));
			flip.lock(() -> Desk.why(entry));
		}

		@Override
		int beside() {
			return Switch.WIDTH + 4;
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
			flip.setPosition(right - Switch.WIDTH, y + 5);
		}
	}

	/** Число или доля: груз на верёвке, а точное — от руки. */
	private static final class Slide<T> extends Card<T> {
		private static final int VALUE = 64;

		private final Function<T, String> write;
		private final Function<String, @Nullable T> read;
		private final Rope rope;
		private final Value value;
		private final Field field;

		/** @param range что можно вписать, словами */
		Slide(SettingsScreen screen, Entry<T> entry, String range, int last, ToDoubleFunction<T> at, IntFunction<T> stop, Function<T, String> write,
				Function<String, @Nullable T> read) {
			super(screen, entry);
			this.write = write;
			this.read = read;
			value = add(new Value(name, () -> entry.said(shown()), this::own, this::edit));
			field = add(new Field(name, 12).done(this::written));
			field.visible = false;
			rope = add(new Rope(name, last, at.applyAsDouble(entry.usual()), () -> at.applyAsDouble(shown()), step -> feel(stop.apply(step)), () -> choose(shown()),
					() -> entry.said(shown())));
			rope.lock(() -> Desk.why(entry));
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
			rope.setWidth(wide);
			return 2 + Rope.HEIGHT - 3;
		}

		@Override
		void place(int right, int low) {
			value.place(right + 3, y + PAD - 3);
			field.place(right - VALUE + 3, y + 3, VALUE);
			rope.setPosition(x + PAD, low + 2);
		}
	}

	/** Одно из нескольких. */
	private static final class Pick<E extends Enum<E>> extends Card<E> {
		private final Choice choice;

		Pick(SettingsScreen screen, Entry<E> entry, Kind.Choice<E> kind) {
			super(screen, entry);
			List<E> all = List.of(kind.all().getEnumConstants());
			choice = add(new Choice(name, all.stream().map(entry::said).toList(), () -> all.indexOf(shown()), this::own, at -> choose(all.get(at))));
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
			return 5 + choice.fit(wide);
		}

		@Override
		void place(int right, int low) {
			choice.setPosition(x + PAD, low + 5);
		}
	}
}
