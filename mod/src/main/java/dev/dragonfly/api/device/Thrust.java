package dev.dragonfly.api.device;

import dev.dragonfly.device.Thruster;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.ApiStatus;

/**
 * Тяга: винт, ракета, шар с газом, маховик.
 *
 * <pre>{@code
 * Thrust.along(facing).newtons(40_000).fades(30).inAir()   // винт: у стоящего корабля 40 кН, на тридцати блоках в секунду — ничего
 * Thrust.up().kilograms(250).inAir()                       // шар: несёт четверть тонны, а чем выше, тем меньше
 * Thrust.along(facing).newtons(60_000).steered(-0.5, 1)    // двигатель корабля: слушается штурвала, назад — вполсилы
 * }</pre>
 *
 * <p>Сколько это, легко прикинуть по весу: тонна весит почти 10 000 Н, а в ней неполных полтора блока досок. Чтобы корабль взлетел, тяги вверх нужно
 * больше, чем он весит.
 *
 * <p>Направления — на самом корабле, какими их видит блок: {@code FACING} годится как есть.
 */
@ApiStatus.NonExtendable
public interface Thrust extends Device {
	/** Толкает корабль в эту сторону. */
	static Thrust along(Direction way) {
		return Thruster.along(way.getUnitVec3());
	}

	/** То же наискось. Длина стрелки не важна. */
	static Thrust along(Vec3 way) {
		return Thruster.along(way);
	}

	/** Тянет вверх, к небу, как бы корабль ни накренился: шар, гелий, магия. */
	static Thrust up() {
		return Thruster.up();
	}

	/**
	 * Не толкает, а вращает вокруг этой оси: маховик, ротор. Сила тогда — момент, Н·м, а скорость — градусов в секунду. В какую сторону: если смотреть
	 * навстречу оси, то против часовой стрелки.
	 */
	static Thrust around(Direction axis) {
		return Thruster.around(axis.getUnitVec3());
	}

	/** То же вокруг наклонной оси. */
	static Thrust around(Vec3 axis) {
		return Thruster.around(axis);
	}

	/** С такой силой, Н, на любой скорости. */
	Thrust newtons(double force);

	/**
	 * На такой скорости — такая сила, а между названными она меняется плавно. Скорость — вдоль тяги, блоков в секунду; меньше нуля — корабль несёт
	 * назад. Точек до шестнадцати, порядок не важен.
	 *
	 * <pre>{@code Thrust.along(facing).newtons(0, 40_000).newtons(20, 30_000).newtons(35, 0)}</pre>
	 */
	Thrust newtons(double speed, double force);

	/** К этой скорости сила сойдёт на нет: быстрее своей струи винт корабль не разгонит. */
	Thrust fades(double speed);

	/** Поднимает столько килограммов: то же, что сила в их вес. Стало тяготение слабее — слабее и подъём, как у настоящего шара. */
	Thrust kilograms(double mass);

	/** Тянет не за середину блока, а за это место, от его нижнего угла: {@code (0.5, 1, 0.5)} — середина верха. Может быть и вне блока. */
	Thrust at(double x, double y, double z);

	/** Ещё и закручивает вокруг своей оси, столько ньютон-метров на каждый ньютон: одинокий винт вертит корабль в обратную сторону. */
	Thrust twist(double metres);

	/** Держится за воздух: чем он реже, тем слабее, а скорость считается по ветру. */
	Thrust inAir();

	/** Держится за воду: тянет, только пока в ней, а скорость считается по течению. */
	Thrust inWater();

	/** Тянет этой долей своей силы, от −1 до 1; меньше нуля — задний ход. Что дальше, обрежется. */
	Thrust power(double share);

	/** Сколько тянуть, решает {@link Helm штурвал}, от нуля до полной силы. Нет штурвала — молчит, если не сказать {@link #power}, как быть без него. */
	Thrust steered();

	/** То же, но от такой доли до такой: {@code steered(-0.5, 1)} — умеет и назад, вполсилы. */
	Thrust steered(double least, double most);
}
