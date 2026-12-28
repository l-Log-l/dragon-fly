package dev.dragonfly.construct;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.serialization.JsonOps;
import dev.dragonfly.api.physics.Hook;
import dev.dragonfly.api.physics.Joint;
import dev.dragonfly.api.physics.Motor;
import dev.dragonfly.api.physics.Way;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** Соединение, которое только задумали: опечатку в нём мод увидит сразу, а на диске оно не меняется. */
class JointPlanTest {
	private static final Hook POST = Hook.block(new BlockPos(1, 2, 3)), LEAF = Hook.block(new BlockPos(2, 2, 3)), NAIL = Hook.air(new Vec3(5, 6, 7));

	/** Назвали грани — крючок на них: одна — середина грани, две — ребро, три — угол. */
	@Test
	void a_hook_goes_where_it_is_told() {
		BlockPos pos = new BlockPos(-3, 64, 10);
		assertEquals(new Vec3(-2.5, 64.5, 10.5), Hook.block(pos).at());
		assertEquals(new Vec3(-2.5, 65, 10.5), Hook.block(pos, Direction.UP).at());
		assertEquals(new Vec3(-2, 64.5, 10), Hook.block(pos, Direction.EAST, Direction.NORTH).at());
		assertEquals(new Vec3(-3, 64, 11), Hook.block(pos, Direction.WEST, Direction.DOWN, Direction.SOUTH).at());
		assertEquals(pos, Hook.at(pos, new Vec3(0, 100, 0)).pos());
		assertNull(NAIL.pos());
	}

	/** Мод мог двигать тот же самый {@code MutableBlockPos} дальше. */
	@Test
	void a_hook_keeps_its_own_place() {
		BlockPos.MutableBlockPos moving = new BlockPos.MutableBlockPos(1, 2, 3);
		Hook hook = Hook.block(moving);
		moving.set(7, 7, 7);
		assertEquals(new BlockPos(1, 2, 3), hook.pos());
	}

	private static void wrong(Class<? extends RuntimeException> what, Executable... calls) {
		for (int i = 0; i < calls.length; i++) {
			RuntimeException thrown = assertThrows(what, calls[i], "вызов " + i);
			assertTrue(thrown.getMessage().length() > 10, "ошибка ничего не объясняет: " + thrown.getMessage());
		}
	}

	/** Такого не бывает никогда. */
	@Test
	void nonsense_is_refused_at_once() {
		wrong(IllegalArgumentException.class,
				() -> Joint.weld(NAIL, NAIL),
				() -> Joint.hinge(POST, LEAF, Vec3.ZERO),
				() -> Joint.slider(POST, LEAF, new Vec3(Double.NaN, 0, 1)),
				() -> Hook.air(new Vec3(0, Double.POSITIVE_INFINITY, 0)),
				() -> Hook.at(BlockPos.ZERO, new Vec3(0, 1e300, 0)),
				() -> Joint.hinge(POST, LEAF, Direction.UP).range(10, -10),
				() -> Joint.hinge(POST, LEAF, Direction.UP).range(Double.NaN, 10),
				() -> Joint.weld(POST, LEAF).strength(-1),
				() -> Joint.weld(POST, LEAF).strength(1, Double.NaN),
				() -> Motor.speed(Double.NaN),
				() -> Motor.speed(Double.POSITIVE_INFINITY),
				() -> Motor.reach(90, -1),
				() -> Motor.spring(0, -1, 0),
				() -> Motor.speed(1).strength(-5),
				() -> Motor.speed(1).weights(Double.NaN));
	}

	/** Такого хода у этого соединения нет — или их несколько, и надо сказать, какой. */
	@Test
	void a_way_must_be_there() {
		wrong(IllegalStateException.class,
				() -> Joint.weld(POST, LEAF).motor(Motor.OFF),
				() -> Joint.weld(POST, LEAF).free(Way.X),
				() -> Joint.weld(POST, LEAF).range(0, 1),
				() -> Joint.hinge(POST, LEAF, Direction.UP).range(Way.TURN_Y, 0, 90),
				() -> Joint.slider(POST, LEAF, Direction.UP).motor(Way.Y, Motor.speed(1)),
				() -> Joint.ball(POST, LEAF).motor(Motor.speed(1)),
				() -> Joint.ball(POST, LEAF).range(Way.X, 0, 1),
				() -> Joint.custom(POST, LEAF).motor(Motor.speed(1)),
				() -> Joint.custom(POST, LEAF).free(Way.X, Way.Y).range(0, 1));
		assertDoesNotThrow(() -> {
			Joint.custom(POST, LEAF).free(Way.X).range(0, 1).motor(Motor.speed(1));
			Joint.custom(POST, LEAF).range(Way.X, 0, 1).motor(Way.TURN_X, Motor.speed(90)).free(Way.TURN_X);
			Joint.ball(POST, NAIL).range(Way.TURN_Y, -10, 10).motor(Way.TURN_Y, Motor.spring(0, 2, 1)).strength(Double.POSITIVE_INFINITY).collide(true);
			Joint.hinge(POST, LEAF, new Vec3(1, 1, 0)).range(Double.NEGATIVE_INFINITY, 0).motor(Motor.speed(90).weights(2));
			Joint.weld(POST, LEAF).strength(1e30, Double.POSITIVE_INFINITY);
		});
	}

	/** Одинаковые моторы равны: о том, что и так известно, движку не говорят. Выключенному сила не нужна. */
	@Test
	void the_same_motor_is_the_same() {
		assertEquals(Motor.reach(90, 120).weights(4), Motor.reach(90, 120));
		assertSame(Motor.OFF, Motor.OFF.strength(5));
	}

	private static ServerJoint joint() {
		Anchor a = new Anchor(new BlockPos(30_003_300, 70, 5), new Vec3(0.5, 0, -0.5), new Quaterniond().rotateY(0.3), false, new BoundingBox(1, -2, 3, 40, 50, 60));
		Anchor b = Anchor.of(new BlockPos(-7, 3, 9), new Vec3(-7, 3, 9), new Quaterniond(), true);
		return new ServerJoint(new UUID(1, 2), ServerJoint.Kind.CUSTOM, a, b,
				Map.of(Way.X, ServerJoint.Span.FREE, Way.TURN_Z, new ServerJoint.Span(-10, Double.POSITIVE_INFINITY)),
				Map.of(Way.X, (Servo) Motor.reach(3, 1).strength(500), Way.TURN_Z, (Servo) Motor.spring(5, 2, 0.5)),
				1000, Float.MAX_VALUE, Optional.of(false), List.of(0.5f, 0f, 0f, 0f, 0f, -12.75f));
	}

	/** Что легло на диск, то с него и встанет: и в мире, и если кто-то откроет файл как текст. */
	@Test
	void a_joint_survives_the_disk() {
		var tag = ServerJoint.CODEC.encodeStart(NbtOps.INSTANCE, joint()).getOrThrow();
		assertEquals(tag, ServerJoint.CODEC.encodeStart(NbtOps.INSTANCE, ServerJoint.CODEC.parse(NbtOps.INSTANCE, tag).getOrThrow()).getOrThrow());
		var text = ServerJoint.CODEC.encodeStart(JsonOps.INSTANCE, joint()).getOrThrow();
		assertEquals(text, ServerJoint.CODEC.encodeStart(JsonOps.INSTANCE, ServerJoint.CODEC.parse(JsonOps.INSTANCE, text).getOrThrow()).getOrThrow());
		assertTrue(text.toString().contains("\"turn_z\""), text.toString());
	}

	/** Переехал и вернулся — встал ровно туда же, а в пути точка и оси поворачиваются вместе с блоком. */
	@Test
	void an_anchor_rides_its_block() {
		for (Rotation turn : Rotation.values()) {
			Placement there = new Placement(new Vec3i(10, 0, 10), turn, new Vec3i(-5, 64, 7));
			Anchor anchor = new Anchor(new BlockPos(12, 1, 9), new Vec3(0.5, 0, 0.5), new Quaterniond().rotateX(0.7), false, null), moved = anchor.moved(there, null), back = moved.moved(there.back(), null);
			assertEquals(there.of(anchor.cell()), moved.cell());
			assertEquals(anchor.cell(), back.cell());
			assertTrue(anchor.off().distanceTo(back.off()) < 1e-12, turn + ": " + back.off());
			assertTrue(Math.abs(new Quaterniond(anchor.turn()).dot(new Quaterniond(back.turn()))) > 1 - 1e-12, turn + ": " + back.turn());
		}
		// блок повернули на четверть по часовой, если смотреть сверху: что смотрело на юго-восток, смотрит на юго-запад
		Anchor turned = new Anchor(BlockPos.ZERO, new Vec3(0.5, 0, 0.5), new Quaterniond(), false, null).moved(new Placement(Vec3i.ZERO, Rotation.CLOCKWISE_90, Vec3i.ZERO), null);
		assertTrue(turned.off().distanceTo(new Vec3(-0.5, 0, 0.5)) < 1e-12, "точка " + turned.off());
	}
}
