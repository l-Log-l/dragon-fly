package dev.dragonfly.api.physics;

import dev.dragonfly.Faults;
import dev.dragonfly.api.Construct;
import dev.dragonfly.construct.RopePlan;
import dev.dragonfly.construct.ServerRope;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.Nullable;

/**
 * Верёвка между двумя местами, на конструкциях или в мире. Натянутая тянет, провисшая ничего не весит и никому не мешает, а толкать не умеет
 * вовсе. Блоки она огибает и скользит по их рёбрам, поэтому через балку ею поднимают груз. Только на сервере.
 *
 * <pre>{@code
 * // кран: ящик на двенадцати блоках верёвки, и лебёдка подтягивает его к стреле
 * Rope rope = Rope.tie(Hook.block(boom, Direction.DOWN), Hook.block(crate, Direction.UP)).length(12).add(level);
 * rope.reel(2, 1.5);
 * }</pre>
 *
 * <p>Новая верёвка ложится прямой, а блоки, сквозь которые эта прямая проходит, её не держат. Дальше она живёт сама, как и {@link Joint}:
 * сохраняется вместе с миром, переезжает со своими блоками, а связанные ею конструкции вместе просыпаются и вместе ложатся на диск. Игроки
 * могут подтянуть её руками, отвязать и перерезать.
 */
@ApiStatus.NonExtendable
public interface Rope {
	/** Верёвки больше нет. Оба её конца, если они есть, на месте. */
	Event<Gone> GONE = EventFactory.createArrayBacked(Gone.class, listeners -> (rope, why) -> Faults.each(listeners, one -> one.gone(rope, why)));

	/** Верёвка от одного крючка до другого. Оба могут быть и в мире, и на одной и той же конструкции. */
	static Plan tie(Hook a, Hook b) {
		return new RopePlan(a, b);
	}

	/** По постоянному номеру. {@code null} — такой нет. */
	static @Nullable Rope get(ServerLevel level, UUID uuid) {
		return ServerRope.get(level, uuid);
	}

	/** По номеру, которым её называет игрок: {@link #thread}. {@code null} — такой нет. */
	static @Nullable Rope get(ServerLevel level, int thread) {
		return ServerRope.get(level, thread);
	}

	/** Какие привязаны к этому блоку мира или конструкции. */
	static List<Rope> at(ServerLevel level, BlockPos pos) {
		return ServerRope.at(level, pos);
	}

	/** Какие привязаны к ней хоть одним концом. */
	static List<Rope> of(Construct construct) {
		return ServerRope.of(construct);
	}

	/** Постоянный номер: тот же и после перезапуска. */
	UUID uuid();

	/** Номер, под которым её сейчас знают игроки: по нему её найдёт {@code SeenRope}. После перезапуска он другой. */
	int thread();

	ServerLevel level();

	/** Есть ли она ещё. */
	boolean exists();

	/** Работает ли она сейчас: обе конструкции и мир вдоль неё загружены. */
	boolean works();

	/** За что привязан первый конец. Адрес — нынешний: блок мог переехать. */
	Hook a();

	/** За что привязан второй. */
	Hook b();

	/** Сколько её выдано, блоков. */
	double length();

	/** Выдаёт столько разом, не больше 256 блоков. Короче, чем нужно, чтобы достать до обоих концов, — и она потянет изо всех сил; плавно это делает {@link #reel}. */
	void length(double blocks);

	/** Сколько её нужно, чтобы в обход всех блоков достать от конца до конца. Меньше, чем выдано, — она провисла. */
	double span();

	/** С какой силой она сейчас натянута, Н. Одинаково по всей длине. */
	double tension();

	/** Где она идёт в мире: первый конец, все изгибы по порядку, второй. */
	List<Vec3> path();

	/**
	 * Лебёдка: наматывает или отпускает, пока выданной не останется столько. Тянет она с силой вполовину прочности верёвки; что тяжелее, держит
	 * тормоз.
	 *
	 * @param length сколько должно остаться выданной, блоков
	 * @param speed  блоков в секунду
	 */
	void reel(double length, double speed);

	/** То же, но тянет не сильнее стольких ньютонов. Такую же, какая уже работает, ничто не изменит, поэтому звать можно хоть каждый тик. */
	void reel(double length, double speed, double force);

	/** Останавливает лебёдку: дальше верёвку держит тормоз. */
	void stop();

	/** Перерезает её у этого места мира. Половины упадут, а что должно было выпасть — выпадет. */
	void cut(Vec3 at);

	/** Убирает. Ничего не выпадет: что стало с самой верёвкой, решает тот, кто её убрал. */
	void remove();

	@FunctionalInterface
	interface Gone {
		void gone(Rope rope, Loss why);
	}

	/** Верёвка, которой ещё нет: какая она будет. Появится с {@link #add}. */
	@ApiStatus.NonExtendable
	interface Plan {
		/** Сколько её выдать, блоков, не больше 256. Сначала — чуть больше, чем между концами: она слегка провиснет. */
		Plan length(double blocks);

		/** Рвётся, когда натянута сильнее. Сначала не рвётся ни от чего. Обычная порвётся, растянувшись на десятую долю. */
		Plan strength(double most);

		/** Что выпадет, когда её порвут, перережут или пропадёт блок, за который она привязана. Сначала — ничего. */
		Plan drops(ItemStack stack);

		/** Закреплена намертво: игроки её не отвяжут, не подтянут и не перережут, и огонь её не берёт. Порваться она всё равно может. */
		Plan fixed();

		/**
		 * Как она выглядит: рисует её тот, кто у игрока назвался этим именем, — {@code RopeLook.register}. Сначала — обычная пеньковая.
		 */
		Plan look(Identifier look);

		/**
		 * Привязывает.
		 *
		 * @return если привязать не к чему — блока уже нет или место не загружено, — то верёвка, которой нет: {@link Rope#exists} ответит «нет»
		 */
		Rope add(ServerLevel level);
	}
}
