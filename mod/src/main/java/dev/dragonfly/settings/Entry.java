package dev.dragonfly.settings;

import com.mojang.logging.LogUtils;
import dev.dragonfly.api.settings.Setting;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Util;
import net.minecraft.world.level.gamerules.GameRule;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/** Настройка изнутри: где лежит, что действует сейчас и как её назвать на экране. */
public final class Entry<T> implements Setting<T>, Page.Row {
	private static final Logger LOGGER = LogUtils.getLogger();

	public final Keeper keeper;
	public final Kind<T> kind;
	/** Правило игры — у той, что хранит мир. */
	public final @Nullable GameRule<T> rule;
	private final Identifier id;
	private final T usual;
	/** Файл — у той, что лежит на этой машине. */
	private final @Nullable Store store;
	private final List<Consumer<T>> works = new CopyOnWriteArrayList<>();
	/** Что выбрано на этой машине: к нему возвращаются из чужого мира. */
	private T own;
	private volatile T value;

	Entry(Identifier id, Keeper keeper, Kind<T> kind, T usual, @Nullable GameRule<T> rule, @Nullable Store store) {
		this.id = id;
		this.keeper = keeper;
		this.kind = kind;
		this.usual = usual;
		this.rule = rule;
		this.store = store;
		own = usual;
		String text = store == null ? null : store.get(id.getPath());
		if (text != null) {
			T read = kind.read(text);
			own = read == null ? usual : kind.fit(read);
			if (!own.equals(read)) {
				LOGGER.warn("{}: {}={} не годится, нужно {}. Беру {}", store.file, id.getPath(), text, kind.range(), kind.write(own));
			}
		}
		value = own;
	}

	@Override
	public Identifier id() {
		return id;
	}

	@Override
	public T get() {
		return value;
	}

	@Override
	public T usual() {
		return usual;
	}

	@Override
	public Setting<T> then(Consumer<T> work) {
		works.add(work);
		return this;
	}

	/** Теперь действует это. */
	void arrive(T now) {
		if (Objects.equals(value, now)) {
			return;
		}
		value = now;
		for (Consumer<T> work : works) {
			try {
				work.accept(now);
			} catch (RuntimeException broken) {
				// одна чужая ошибка не должна ни ронять сервер, ни оставлять без вести остальных
				LOGGER.error("Настройка {}: перемена на {} не удалась", id, kind.write(now), broken);
			}
		}
	}

	/** То же, но словами; непонятное пропускает: его прислала другая сборка. */
	public void arrive(String text) {
		T read = kind.read(text);
		if (read != null) {
			arrive(kind.fit(read));
		}
	}

	/** Чужой мир остался позади: снова действует своё. */
	public void leave() {
		arrive(own);
	}

	/** Действует, но в файл не ложится: ползунок ещё тянут. */
	public void feel(T now) {
		arrive(kind.fit(now));
	}

	/** Выбрано на этой машине: действует и ложится в файл. */
	public void choose(T now) {
		own = kind.fit(now);
		arrive(own);
		if (store != null) {
			store.set(id.getPath(), kind.write(own), note());
			store.save();
		}
	}

	/** Кладёт в файл и то, чего там ещё нет: чтобы человеку было что править. */
	boolean note(Store to) {
		if (store != to || to.get(id.getPath()) != null) {
			return false;
		}
		to.set(id.getPath(), kind.write(own), note());
		return true;
	}

	/** Пояснение для файла. */
	private List<String> note() {
		List<String> note = new ArrayList<>();
		note.add(title().getString());
		if (about() != null) {
			note.add(about().getString());
		}
		note.add(kind.range() + " (" + kind.write(usual) + ")");
		return note;
	}

	// как это назвать

	private String key() {
		return rule != null ? rule.getDescriptionId() : Util.makeDescriptionId("setting", id);
	}

	public Component title() {
		return Component.translatable(key());
	}

	/** {@code null} — пояснять нечего. */
	public @Nullable Component about() {
		String key = key() + ".description";
		return Language.getInstance().has(key) ? Component.translatable(key) : null;
	}

	/** Значение словами: «Авто», «35%», «Все». */
	public Component said(T value) {
		String key = key() + ".value", one = key + "." + kind.write(value);
		if (kind instanceof Kind.Toggle) {
			return (Boolean) value ? CommonComponents.OPTION_ON : CommonComponents.OPTION_OFF;
		}
		if (kind instanceof Kind.Choice || Language.getInstance().has(one)) {
			return Component.translatable(one);
		}
		String number = kind instanceof Kind.Part ? Math.round((Double) value * 100) + "%" : grouped((Integer) value);
		return Language.getInstance().has(key) ? Component.translatable(key, number) : Component.literal(number);
	}

	/** Длинное число легче читать по три цифры: 32 768. */
	private static String grouped(int number) {
		String all = Integer.toString(number);
		StringBuilder out = new StringBuilder(all);
		for (int at = all.length() - 3; Math.abs(number) >= 10_000 && at > (number < 0 ? 1 : 0); at -= 3) {
			out.insert(at, ' ');
		}
		return out.toString();
	}
}
