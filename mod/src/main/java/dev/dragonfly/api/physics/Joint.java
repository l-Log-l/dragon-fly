package dev.dragonfly.api.physics;

import dev.dragonfly.Faults;
import dev.dragonfly.api.Construct;
import dev.dragonfly.construct.JointPlan;
import dev.dragonfly.construct.ServerJoint;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.ApiStatus;
import org.joml.Quaterniondc;
import org.jspecify.annotations.Nullable;

/**
 * Соединение двух конструкций или конструкции с миром: петля, ползун, шар, сварка. Оно держит две половины вместе и позволяет им двигаться
 * только так, как задумано, а {@link Motor мотор} двигает их сам. Только на сервере.
 *
 * <pre>{@code
 * // дверь на столбе: открывается наружу на девяносто градусов
 * Joint door = Joint.hinge(Hook.block(post, Direction.EAST, Direction.NORTH), Hook.block(leaf), Direction.UP)
 * 		.range(0, 90)
 * 		.motor(Motor.reach(0, 120))
 * 		.add(level);
 * door.motor(Motor.reach(90, 120));   // открыть
 * }</pre>
 *
 * <p>Ось проходит через точку первого крючка. Второй говорит только, за какой блок держаться: где бы он ни был, половины останутся там, где
 * стояли, и это место считается нулём. Дальше соединение живёт само: сохраняется вместе с миром, переезжает со своими блоками, а соединённые
 * конструкции вместе просыпаются и вместе ложатся на диск.
 *
 * <p>Если оба конца сейчас в мире или на одной и той же конструкции, двигаться нечему, и соединение ждёт ({@link #works}). Половины разошлись —
 * заработало.
 */
@ApiStatus.NonExtendable
public interface Joint {
	/** Соединения больше нет. Обе половины, если они есть, на месте. */
	Event<Gone> GONE = EventFactory.createArrayBacked(Gone.class, listeners -> (joint, why) -> Faults.each(listeners, one -> one.gone(joint, why)));

	// соединить

	/** Намертво: две конструкции движутся как одна, но остаются собой. */
	static Plan weld(Hook a, Hook b) {
		return JointPlan.weld(a, b);
	}

	/**
	 * Петля или подшипник: второй вертится вокруг оси.
	 *
	 * @param axis ось — направление мира, а если первый крючок на конструкции, то её собственное: {@code UP} — вверх от её палубы. В какую сторону
	 *             поворот больше нуля: если смотреть навстречу оси, то против часовой стрелки
	 */
	static Plan hinge(Hook a, Hook b, Direction axis) {
		return JointPlan.hinge(a, b, axis.getUnitVec3());
	}

	/** То же вокруг наклонной оси. */
	static Plan hinge(Hook a, Hook b, Vec3 axis) {
		return JointPlan.hinge(a, b, axis);
	}

	/** Ползун, лифт, поршень: второй ездит вдоль оси и не поворачивается. */
	static Plan slider(Hook a, Hook b, Direction axis) {
		return JointPlan.slider(a, b, axis.getUnitVec3());
	}

	/** То же вдоль наклонной оси. */
	static Plan slider(Hook a, Hook b, Vec3 axis) {
		return JointPlan.slider(a, b, axis);
	}

	/** Шар: второй поворачивается как угодно, но не отходит от этой точки. */
	static Plan ball(Hook a, Hook b) {
		return JointPlan.ball(a, b);
	}

	/** Своё: сначала заперто всё, а что отпустить, скажут {@link Plan#free}, {@link Plan#range} и {@link Plan#motor}. */
	static Plan custom(Hook a, Hook b) {
		return JointPlan.custom(a, b);
	}

	// найти

	/** По постоянному номеру. {@code null} — такого нет. */
	static @Nullable Joint get(ServerLevel level, UUID uuid) {
		return ServerJoint.get(level, uuid);
	}

	/** Кто держится за этот блок мира или конструкции. */
	static List<Joint> at(ServerLevel level, BlockPos pos) {
		return ServerJoint.at(level, pos);
	}

	/** Кто держится за неё. С кем она соединена, скажет {@link Construct#connected}. */
	static List<Joint> of(Construct construct) {
		return ServerJoint.of(construct);
	}

	// какое оно

	/** Постоянный номер: тот же и после перезапуска. */
	UUID uuid();

	ServerLevel level();

	/** Есть ли оно ещё. */
	boolean exists();

	/** Работает ли оно сейчас: обе половины загружены и могут двигаться друг относительно друга. */
	boolean works();

	/** За что держится первый конец. Адрес — нынешний: блок мог переехать. */
	Hook a();

	/** За что держится второй. */
	Hook b();

	/**
	 * Как далеко ушла вторая половина: блоков или градусов от места, где соединяли. Полные обороты в счёт: колесо, сделавшее два круга, стоит на 720.
	 *
	 * @throws IllegalStateException ход у него не один, и надо {@linkplain #position(Way) сказать, какой}, — или двигаться ему некуда
	 */
	double position();

	/** То же для этого хода. У шара поворот один на все три оси, и здесь — его доля вокруг этой. */
	double position(Way way);

	/** С какой силой оно сейчас держит половины вместе, Н: годится и вместо весов. */
	double force();

	/** С каким моментом, Н·м. */
	double torque();

	/** Меняет мотор. Такой же, какой уже стоит, ничего не изменит, поэтому звать можно хоть каждый тик. */
	void motor(Motor motor);

	/** То же для этого хода. */
	void motor(Way way, Motor motor);

	/** Разъединяет. */
	void remove();

	@FunctionalInterface
	interface Gone {
		void gone(Joint joint, Loss why);
	}

	/** Соединение, которого ещё нет: какое оно будет. Появится с {@link #add}. */
	@ApiStatus.NonExtendable
	interface Plan {
		/** Отпускает эти ходы. */
		Plan free(Way... ways);

		/** Пускает не дальше: от {@code low} до {@code high} блоков или градусов от нынешнего места. */
		Plan range(double low, double high);

		/** То же для этого хода; если он был заперт — отпускает. */
		Plan range(Way way, double low, double high);

		/** Ставит мотор. */
		Plan motor(Motor motor);

		/** То же на этот ход; если он был заперт — отпускает. */
		Plan motor(Way way, Motor motor);

		/** Рвётся, когда сила за тик в среднем больше стольких ньютонов или момент — ньютон-метров. Сначала не рвётся ни от чего. */
		Plan strength(double most);

		/** То же порознь. */
		Plan strength(double force, double torque);

		/**
		 * Сталкиваются ли половины друг с другом. Сначала две конструкции — нет, а конструкция с миром — да: дверь упрётся в стену, маятник
		 * ударится о пол. У самой оси вращения, ближе трёх четвертей блока, половины не задевают друг друга никогда, поэтому о косяк, на котором
		 * дверь висит, она не заклинит. {@code collide(false)} с миром пропустит её и сквозь дальний косяк, но тогда и сквозь всю остальную землю.
		 * А когда садится одна из двух соединённых конструкций, для другой ничего не меняется: блоков севшей она по-прежнему не замечает.
		 */
		Plan collide(boolean collide);

		/**
		 * Говорит, как стоят оси у каждой половины, в её собственных осях. Тогда нуль — не там, где всё стояло, а там, где сойдутся и крючки, и оси: соединение
		 * само стянет туда половины. Без этого нуль — нынешнее место, и рывка не бывает.
		 *
		 * @param a повёрнуты ли оси относительно осей того, на чём первый крючок; {@code null} — никак
		 * @param b то же для второго
		 */
		Plan axes(@Nullable Quaterniondc a, @Nullable Quaterniondc b);

		/**
		 * Не записывать на диск: после перезапуска его не будет. Для того, что ваш блок или предмет ведёт сам и сам же заводит заново: рука, посох, стыковка.
		 */
		Plan passing();

		/**
		 * Соединяет.
		 *
		 * @return если держаться не за что — блока уже нет или место не загружено, — то соединение, которого нет: {@link Joint#exists} ответит «нет»
		 */
		Joint add(ServerLevel level);
	}
}
