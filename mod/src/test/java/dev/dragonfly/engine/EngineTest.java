package dev.dragonfly.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.dragonfly.engine.protocol.BodyView;
import dev.dragonfly.engine.protocol.Boxes;
import dev.dragonfly.engine.protocol.CellMasses;
import dev.dragonfly.engine.protocol.CellShapes;
import dev.dragonfly.engine.protocol.Head;
import dev.dragonfly.engine.protocol.Ids;
import dev.dragonfly.engine.protocol.Moved;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.engine.protocol.Settings;
import dev.dragonfly.engine.protocol.Solids;
import dev.dragonfly.engine.protocol.States;
import dev.dragonfly.engine.protocol.Tread;
import dev.dragonfly.engine.protocol.Walker;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import org.joml.Quaterniond;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Движок через настоящую JVM, но без игры. */
class EngineTest {
	private static final int AIR = 0;
	private static final int STONE = 1;
	private static final long BOX = 1L << 32;

	private int rebuilt;
	private EngineWorld world;

	@BeforeAll
	static void start() {
		Engines.start(Path.of("build/engine"));
	}

	@BeforeEach
	void open() {
		Settings settings = new Settings();
		settings.gravity = 9.81f;
		settings.bottom = -4;
		settings.top = 20;
		settings.laws = true;
		settings.threads = 2;
		world = new EngineWorld(settings, () -> rebuilt++);
	}

	@AfterEach
	void close() {
		world.close();
	}

	/** Каменный пол с верхом на y=0 и каменный куб 2×2×2 над ним. */
	private void scene(double height) {
		Orders orders = world.orders();
		orders.state(AIR, Boxes.EMPTY, 0, 0, 0, 0, 0, (byte) 0, (byte) 0, false, false, false, false);
		orders.state(STONE, Boxes.CUBE, 0.7f, 0, 0, 1000, 2400, (byte) 0, (byte) 0, false, true, false, false);
		for (int x = -1; x <= 0; x++) {
			for (int z = -1; z <= 0; z++) {
				orders.terrain(x, -1, z, States.single(STONE), CellShapes.NONE);
				orders.terrain(x, 0, z, States.single(AIR), CellShapes.NONE);
				orders.terrain(x, 1, z, States.single(AIR), CellShapes.NONE);
			}
		}
		long[] words = new long[64];
		for (int cell : new int[] {0, 1, 16, 17, 256, 257, 272, 273}) {
			words[cell >> 6] |= 1L << (cell & 63);
		}
		orders.body(BOX, true, Pose.of(-1, height, -1, new Quaterniond()));
		orders.section(BOX, 0, 0, 0, new States(1, new int[] {AIR, STONE}, words), CellShapes.NONE, CellMasses.NONE);
	}

	private Head step() {
		world.start(0.05f, 0);
		Head head = new Head();
		ByteBuffer report = world.finish();
		head.read(report);
		return head;
	}

	private BodyView box() {
		world.questions().body(BOX);
		ByteBuffer answer = world.ask();
		assertEquals(1, answer.get());
		BodyView view = new BodyView();
		view.read(answer);
		return view;
	}

	@Test
	void a_box_falls_and_rests() {
		scene(3);
		assertNull(world.finish(), "шага не было");
		world.start(0.05f, 0);
		ByteBuffer report = world.finish();
		Head head = new Head();
		head.read(report);
		assertEquals(1, head.awake);
		assertEquals(1, report.getInt());
		Moved moved = new Moved();
		moved.read(report);
		assertEquals(BOX, moved.body);
		assertEquals(-9.81 * 0.05, moved.velocityY, 1e-3);

		for (int i = 0; i < 60; i++) {
			head = step();
			assertEquals(0, head.failed + head.unsolved);
		}
		BodyView view = box();
		assertEquals(8 * 2400, view.mass, 0.1);
		assertEquals(0, Pose.blocks(view.pose.y()), 0.01);
		assertEquals(1, Pose.blocks(view.centerY), 1e-6);
		assertTrue(view.asleep);
	}

	@Test
	void the_engine_changes_under_a_falling_box() {
		scene(3);
		for (int i = 0; i < 5; i++) {
			step();
		}
		BodyView before = box();
		assertFalse(world.follow(), "движок ещё прежний");

		// тот же движок другой сборкой: файл другой, поведение то же
		Path live = Path.of(System.getProperty("dragonfly.engine"), "target/live", System.mapLibraryName("dragonfly_engine"));
		String said = Engines.replaceWith(live);
		assertTrue(said.startsWith("Движок заменён"), said);
		assertTrue(world.follow());
		assertEquals(0, rebuilt);
		BodyView after = box();
		assertEquals(before.pose, after.pose);
		assertEquals(before.velocityY, after.velocityY);
		for (int i = 0; i < 60; i++) {
			assertEquals(0, step().failed);
		}
		assertEquals(0, Pose.blocks(box().pose.y()), 0.01);

		Engines.reload();
		assertTrue(world.follow());
		assertTrue(box().asleep);
	}

	@Test
	void a_wrong_library_leaves_the_old_engine() {
		Path loader = Path.of(System.getProperty("dragonfly.engine"), "target/release", System.mapLibraryName("dragonfly_loader"));
		String why = assertThrows(EngineException.class, () -> Engines.replaceWith(loader)).getMessage();
		assertTrue(why.contains("это не движок"), why);
		assertFalse(world.follow());
		scene(1);
		assertEquals(0, step().failed);
	}

	@Test
	void a_creature_walks_on_the_box() {
		scene(0);
		step();
		Walker walker = new Walker();
		walker.feetX = Pose.fixed(-0.5);
		walker.feetY = Pose.fixed(2.0);
		walker.feetZ = Pose.fixed(0);
		walker.width = 0.6f;
		walker.height = 1.8f;
		walker.step = 0.6f;
		world.questions().walk(walker, 0.2f, -0.08f, 0, 0, 0, 0, new Solids(), Ids.NONE);
		ByteBuffer answer = world.ask();
		Tread tread = new Tread();
		tread.read(answer);
		assertEquals(-0.3, Pose.blocks(tread.feetX), 1e-3);
		assertEquals(2.0, Pose.blocks(tread.feetY), 1e-2);
		assertEquals(2, tread.footing.on);
		assertEquals(BOX, tread.footing.body);
	}

	@Test
	void a_refused_call_says_why() {
		assertTrue(assertThrows(EngineException.class, () -> world.start(5, 0)).getMessage().contains("шаг длиной 5"));
		world.orders().remove(BOX);
		world.start(0.05f, 0);
		ByteBuffer report = world.finish();
		String text = java.nio.charset.StandardCharsets.UTF_8.decode(report).toString();
		assertTrue(text.contains("Remove: такого тела нет"), text);
	}
}
