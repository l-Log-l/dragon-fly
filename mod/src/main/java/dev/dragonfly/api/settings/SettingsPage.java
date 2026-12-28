package dev.dragonfly.api.settings;

import dev.dragonfly.settings.Book;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ItemLike;

/**
 * Страница в настройках Dragon Fly: своя у каждого мода, со значком и названием в левом столбце.
 *
 * <pre>{@code
 * public final class WormSettings {
 * 	private static final SettingsPage PAGE = SettingsPage.create(Identifier.fromNamespaceAndPath("disasters", "worm"), Items.BONE);
 * 	public static final Setting<Double> ROAR = PAGE.player().part("roar", 1);
 * 	public static final Setting<Boolean> WORMS = PAGE.world().toggle("worms", true);
 * 	public static final Setting<Integer> METEORS = PAGE.world().number("meteors", 3, 0, 20);
 *
 * 	public static void init() {
 * 	}
 * }
 * }</pre>
 *
 * <p>Остальное готово: переключатель, ползунок или ряд кнопок, подсказка, замок у того, кому менять нельзя, сохранение, сеть, запись в журнал
 * сервера. На странице всё стоит в том порядке, в каком описано. Описывать — в {@code onInitialize}, общем для игрока и сервера: потом реестры
 * закрыты.
 *
 * <p>Названия — в языковых файлах:
 * <ul>
 * <li>страница — {@code settings.disasters.worm}, заголовок на ней — {@code settings.disasters.worm.ИМЯ};
 * <li>настройка игрока и сервера — {@code setting.disasters.roar}, пояснение — с {@code .description} на конце;
 * <li>настройка мира — {@code gamerule.disasters.worms}: её же видно среди правил игры;
 * <li>значение, если число говорит мало, — {@code .value} со вставкой {@code %s}, а для одного особого — {@code .value.0};
 * <li>каждое из перечисления — {@code .value.имя}, строчными буквами.
 * </ul>
 */
public interface SettingsPage {
	/** @param id пространство имён — мода, путь — страницы; имена настроек живут в том же пространстве и повторяться в нём не могут */
	static SettingsPage create(Identifier id, ItemLike icon) {
		return Book.open(id, icon);
	}

	/** У каждого игрока своя: громкость, картинка, управление. Лежит в {@code config/мод.properties}. На сервере без игрока всегда обычная. */
	Shelf player();

	/**
	 * Одна на мир: законы, пределы, запреты. Это настоящее правило игры, поэтому работают {@code /gamerule}, командные блоки и экран создания мира,
	 * а сохраняется она вместе с миром. Меняют её операторы и хозяин своего мира.
	 */
	Shelf world();

	/** Свойство машины, на которой идёт мир: сколько ей считать, что запоминать. Лежит в {@code config/мод-server.properties}, меняет её администратор. */
	Shelf server();

	/** Заголовок: всё, что описано после него, стоит под ним. */
	SettingsPage heading(String name);

	/** Описывает настройки. Имя — строчными буквами через подчёркивание. */
	interface Shelf {
		Setting<Boolean> toggle(String name, boolean usual);

		/** Целое число. Далёкие друг от друга пределы — не беда: ползунок ходит по круглым числам, а точное можно вписать. */
		Setting<Integer> number(String name, int usual, int least, int most);

		/** Доля от 0 до 1; игрок видит проценты. */
		Setting<Double> part(String name, double usual);

		/** Одно из перечисления, все его значения стоят в ряд. */
		<E extends Enum<E>> Setting<E> choice(String name, E usual);
	}
}
