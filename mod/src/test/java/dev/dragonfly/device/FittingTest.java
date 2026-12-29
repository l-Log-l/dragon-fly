package dev.dragonfly.device;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.dragonfly.api.device.Device;
import dev.dragonfly.api.device.Ballast;
import dev.dragonfly.api.device.Gyro;
import dev.dragonfly.api.device.Helm;
import dev.dragonfly.api.device.Thrust;
import dev.dragonfly.api.device.Wing;
import dev.dragonfly.engine.protocol.Orders;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** Устройства, пока до движка дело не дошло: ошибка видна сразу, одинаковые равны, а приказ говорит то же, что и слова. */
class FittingTest {
	private static void wrong(Class<? extends RuntimeException> what, Executable... calls) {
		for (int i = 0; i < calls.length; i++) {
			RuntimeException thrown = assertThrows(what, calls[i], "вызов " + i);
			assertTrue(thrown.getMessage().length() > 10, "ошибка ничего не объясняет: " + thrown.getMessage());
		}
	}

	private static Thrust east() {
		return Thrust.along(Direction.EAST);
	}

	@Test
	void nonsense_is_refused_at_once() {
		wrong(IllegalArgumentException.class,
				() -> Thrust.along(Vec3.ZERO),
				() -> Thrust.along(new Vec3(Double.NaN, 0, 0)),
				() -> Thrust.around(Vec3.ZERO),
				() -> east().newtons(Double.NaN),
				() -> east().newtons(1e13),
				() -> east().newtons(2000, 5),
				() -> east().fades(Double.POSITIVE_INFINITY),
				() -> east().power(Double.NaN),
				() -> east().steered(1, -1),
				() -> east().at(0, 1e6, 0),
				() -> east().twist(1e4),
				() -> Wing.across(Vec3.ZERO),
				() -> Wing.across(Direction.UP).area(-1),
				() -> Wing.across(Direction.UP).aspect(0),
				() -> Wing.across(Direction.UP).rudder(-5),
				() -> Gyro.of(-1),
				() -> Ballast.kilograms(-1),
				() -> Ballast.kilograms(Double.NaN),
				() -> Ballast.kilograms(1).size(1, -1, 1),
				() -> Gyro.of(Double.NaN),
				() -> Helm.facing(Direction.UP),
				() -> Helm.facing(Direction.NORTH).forward(Double.NaN),
				() -> Helm.facing(Direction.NORTH).turn(1e6),
				() -> Helm.facing(Direction.NORTH).lean(Vec3.ZERO),
				() -> Helm.facing(Direction.NORTH).pace(-1),
				() -> Device.all(new Device() {
				}),
				() -> Device.all(Collections.nCopies(256, Gyro.of(1)).toArray(Device[]::new)));
		wrong(IllegalArgumentException.class, () -> {
			Thrust many = east();
			for (int speed = 0; speed <= 16; speed++) {
				many = many.newtons(speed, 1);
			}
		});
	}

	@Test
	void a_force_is_named_one_way() {
		wrong(IllegalStateException.class,
				() -> east().kilograms(5).newtons(3, 5),
				() -> Thrust.around(Direction.UP).newtons(5).twist(1),
				() -> DeviceBook.fittings(east()),
				() -> DeviceBook.fittings(Device.all(Gyro.of(1), Thrust.up().inAir())));
		// нуль — он нуль и в килограммах, поэтому порядок слов не важен
		assertEquals(east().fades(30).kilograms(5), east().kilograms(5).fades(30));
		assertEquals(east().newtons(0).kilograms(5), east().kilograms(5));
		// а сказанное о той же скорости заново — это поправка
		assertEquals(east().newtons(5).kilograms(5), east().kilograms(5));
	}

	/** Описание — это то, что сказано, а не то, в каком порядке. */
	@Test
	void equal_words_are_equal() {
		assertEquals(east().newtons(20, 1).newtons(0, 3).newtons(10, 2), Thrust.along(new Vec3(5, 0, 0)).newtons(3).newtons(10, 7).newtons(10, 2).newtons(20, 1));
		assertEquals(east().newtons(5).power(3), east().power(1).newtons(5));
		assertEquals(east().newtons(5).steered(), east().newtons(5).steered(0, 1));
		assertEquals(Helm.facing(Direction.WEST).level(), Helm.facing(Direction.WEST).lean(new Vec3(0, 9, 0)));
		assertEquals(Device.all(Gyro.of(1), Device.all(null, Gyro.of(2))), Device.all(Gyro.of(1), null, Gyro.of(2)));
		assertEquals(Arrays.asList(Gyro.of(1), null, Gyro.of(2)), DeviceBook.fittings(Device.all(Gyro.of(1), Device.all(null, Gyro.of(2)))));
		assertEquals(List.of(), DeviceBook.fittings(null));
		assertEquals(List.of(), DeviceBook.fittings(Device.all(null, null)));
	}

	private static boolean idle(Device device) {
		return ((Fitting) device).idle();
	}

	/** Кто ничего не делает, о том движку и не говорят. */
	@Test
	void who_does_nothing_is_idle() {
		for (Device device : List.of(east().newtons(0), east().newtons(5).power(0), east().newtons(5).steered(0, 0), Wing.across(Direction.UP).area(0), Gyro.of(0))) {
			assertTrue(idle(device), device.toString());
		}
		for (Device device : List.of(east().newtons(5), east().newtons(5).steered(), east().newtons(5).power(0).steered(-1, 0), east().fades(5).newtons(-5, 1), Wing.across(Direction.UP), Gyro.of(1),
				Helm.facing(Direction.EAST))) {
			assertFalse(idle(device), device.toString());
		}
	}

	/** Приказ, который ушёл бы движку: содержимое, без заголовка, тела, клетки и номера. */
	private static ByteBuffer order(Device device, double gravity) {
		Orders orders = new Orders();
		((Fitting) device).fit(orders, 7, new Vec3i(1, 2, 3), 4, gravity);
		ByteBuffer bytes = orders.buffer().duplicate().order(ByteOrder.LITTLE_ENDIAN).flip();
		bytes.getInt();
		assertEquals(7, bytes.getLong());
		assertEquals(new Vec3i(1, 2, 3), new Vec3i(bytes.getInt(), bytes.getInt(), bytes.getInt()));
		assertEquals(4, bytes.get());
		return bytes;
	}

	private static float[] floats(ByteBuffer bytes, int count) {
		float[] all = new float[count];
		for (int i = 0; i < count; i++) {
			all[i] = bytes.getFloat() + 0f;
		}
		return all;
	}

	/** Штурвал у движка: что велено, скорости вдоль осей корабля, вращения вокруг них, верх. */
	private record Told(int given, float[] way, float[] spin, float[] up, float pace) {
		static Told of(Helm helm) {
			ByteBuffer bytes = order(helm, 10);
			return new Told(bytes.get(), floats(bytes, 3), floats(bytes, 3), floats(bytes, 3), bytes.getFloat());
		}
	}

	/** Смотрим сверху, нос на север (−z): справа — восток (+x). Поворот вправо — это против счёта углов вокруг +y. */
	@Test
	void the_helm_speaks_from_the_bow() {
		float rad = (float) Math.toRadians(10);
		Helm all = Helm.facing(Direction.NORTH).forward(1).right(2).up(3).turn(10).pitch(20).roll(30).pace(7);
		Told north = Told.of(all);
		assertEquals(0b0111111, north.given);
		assertArrayEquals(new float[] {2, 3, -1}, north.way, 1e-6f);
		assertArrayEquals(new float[] {2 * rad, -rad, -3 * rad}, north.spin, 1e-6f);
		assertEquals(7, north.pace);
		// нос на восток (+x): справа юг (+z)
		Told east = Told.of(Helm.facing(Direction.EAST).forward(1).right(2).up(3).turn(10).pitch(20).roll(30));
		assertArrayEquals(new float[] {1, 3, 2}, east.way, 1e-6f);
		assertArrayEquals(new float[] {3 * rad, -rad, 2 * rad}, east.spin, 1e-6f);
		// нос на юг (+z): справа запад (−x)
		Told south = Told.of(Helm.facing(Direction.SOUTH).forward(1).right(2).roll(30));
		assertArrayEquals(new float[] {-2, 0, 1}, south.way, 1e-6f);
		assertArrayEquals(new float[] {0, 0, 3 * rad}, south.spin, 1e-6f);
	}

	/** Чего не сказали, о том движок и не узнает, а пустых чисел ему не дают. */
	@Test
	void the_helm_says_only_what_was_said() {
		Told none = Told.of(Helm.facing(Direction.WEST));
		assertEquals(0, none.given);
		assertArrayEquals(new float[3], none.way);
		assertArrayEquals(new float[3], none.spin);
		assertEquals(5, none.pace);
		assertEquals(0b0000001, Told.of(Helm.facing(Direction.WEST).forward(0)).given, "нос на запад — это ось x");
		assertEquals(0b0000100, Told.of(Helm.facing(Direction.WEST).right(0)).given);
		assertEquals(0b0010000, Told.of(Helm.facing(Direction.WEST).turn(0)).given);
		assertEquals(0b0001000, Told.of(Helm.facing(Direction.NORTH).pitch(0)).given);
		Told lean = Told.of(Helm.facing(Direction.WEST).lean(new Vec3(0, 3, 4)));
		assertEquals(0b1000000, lean.given);
		assertArrayEquals(new float[] {0, 0.6f, 0.8f}, lean.up, 1e-6f);
	}

	@Test
	void keys_make_a_course() {
		Helm calm = Helm.facing(Direction.NORTH);
		assertEquals(calm.level().forward(0).right(0).turn(0).up(0), calm.keys(new Input(false, false, false, false, false, false, false), 12, 5, 45));
		assertEquals(calm.level().forward(12).right(0).turn(45).up(5), calm.keys(new Input(true, false, false, true, true, false, false), 12, 5, 45));
		assertEquals(calm.level().forward(-6).right(0).turn(-45).up(-5), calm.keys(new Input(false, true, true, false, false, false, true), 12, 5, 45));
		assertEquals(calm.level().forward(0).right(0).turn(0).up(0), calm.keys(new Input(true, true, true, true, true, false, true), 12, 5, 45));
	}

	/** Килограммы движку говорят в ньютонах, градусы маховика — в радианах, а место — в долях блока от нуля тела. */
	@Test
	void a_thrust_is_told_in_the_units_of_the_engine() {
		ByteBuffer bytes = order(Thrust.up().kilograms(100).fades(10).at(0.5, 1, 0.25).inAir(), 5);
		assertEquals((long) (1.5 * (1L << 32)), bytes.getLong());
		assertEquals(3L << 32, bytes.getLong());
		assertEquals((long) (3.25 * (1L << 32)), bytes.getLong());
		assertArrayEquals(new float[] {0, 1, 0, 0, 0, 0}, floats(bytes, 6));
		assertEquals(1, bytes.get(), "к небу");
		assertEquals(1, bytes.get(), "за воздух");
		assertEquals(2, bytes.getInt());
		assertArrayEquals(new float[] {0, 500, 10, 0}, floats(bytes, 4));
		assertEquals(1, bytes.getFloat());
		assertEquals(0, bytes.get(), "штурвал не указ");

		ByteBuffer wheel = order(Thrust.around(Direction.UP).newtons(180, 30).steered(-0.5, 1), 5);
		wheel.position(wheel.position() + 24);
		assertArrayEquals(new float[] {0, 0, 0, 0, 1, 0}, floats(wheel, 6));
		assertEquals(0, wheel.getShort());
		assertEquals(1, wheel.getInt());
		assertArrayEquals(new float[] {(float) Math.PI, 30}, floats(wheel, 2), 1e-6f);
		assertEquals(0, wheel.getFloat(), "без штурвала молчит");
		assertEquals(1, wheel.get());
		assertArrayEquals(new float[] {-0.5f, 1}, floats(wheel, 2));
	}

	private static @Nullable Double own(Thrust thrust) {
		ByteBuffer bytes = order(thrust.newtons(1), 5);
		bytes.position(bytes.position() + 24 + 24 + 2 + 4 + 8);
		return (double) bytes.getFloat();
	}

	/** Сколько тянет без штурвала: всё, если его не ждёт, ничего, если ждёт, — или сколько сказали. */
	@Test
	void without_a_helm() {
		assertEquals(1.0, own(east()));
		assertEquals(0.25, own(east().power(0.25)));
		assertEquals(-1.0, own(east().power(-7)));
		assertEquals(0.0, own(east().steered()));
		assertEquals(0.5, own(east().steered().power(0.5)));
		assertEquals(0.5, own(east().power(0.5).steered(-1, 1)));
	}
}
