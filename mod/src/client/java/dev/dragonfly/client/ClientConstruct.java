package dev.dragonfly.client;

import dev.dragonfly.block.BlockBook;
import dev.dragonfly.client.light.OwnLight;
import dev.dragonfly.client.render.ConstructModel;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.engine.protocol.Orders;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.function.BiConsumer;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Конструкция у игрока: позы приходят с сервера, а показывается она плавно, между двумя известными. */
public final class ClientConstruct extends Construct {
	private record Moment(int step, Frame frame) {
	}

	private final ClientConstructs home;
	/** Известные позы: от той, что показывают сейчас, до последней пришедшей. */
	private final ArrayDeque<Moment> moments = new ArrayDeque<>();
	/** Поза этого тика, пока рисуется кадр между тиками. */
	private @Nullable Frame exact;
	/** Поза в последнем нарисованном кадре. */
	private Frame shown;
	/** Двигалась ли она в прошлом тике. */
	private boolean moved;
	private double pace = 1;
	/** Последний её путь: из какой позы в какую и за сколько тиков сервера. */
	private Frame from, to;
	private double took = 1;
	private Vec3 velocity = Vec3.ZERO, spin = Vec3.ZERO;
	/** Сколько её чанков обещал сервер. */
	private final int chunks;
	/** Есть ли её тело в движке клиента. */
	private boolean embodied;
	public final ConstructModel model;
	public final OwnLight light = new OwnLight(this);

	ClientConstruct(ClientConstructs home, long id, int plot, int step, int chunks, Frame frame) {
		super(home.level(), id, plot, frame);
		this.home = home;
		this.chunks = chunks;
		moments.add(new Moment(step, frame));
		from = to = shown = frame;
		model = new ConstructModel(this);
	}

	/** Она только что отвалилась от той и до этого мига летела с ней: игрок видит её там же, где видел эти блоки. */
	void parted(ClientConstruct whole) {
		Moment born = moments.getFirst();
		moments.clear();
		moments.addAll(whole.moments);
		heard(born.step, born.frame, whole.velocity, whole.spin);
		velocity = whole.velocity;
		spin = whole.spin;
		advance(whole.before());
		advance(whole.frame());
		shown = whole.shown;
		moved = whole.moved;
		pace = whole.pace;
		from = whole.from;
		to = whole.to;
		took = whole.took;
	}

	@Override
	public @Nullable LevelChunk chunk(int x, int z) {
		return home.chunk(x, z);
	}

	/** Скорость центра масс, блоков в секунду. */
	public Vec3 velocity() {
		return velocity;
	}

	/** Угловая скорость, радиан в секунду, в осях мира. */
	public Vec3 spin() {
		return spin;
	}

	void heard(int step, Frame frame, Vec3 velocity, Vec3 spin) {
		Moment last = moments.getLast();
		if (step <= last.step) {
			return;
		}
		if (step > last.step + 1) {
			// между ними она стояла: о тех, кто не двигался, сервер молчит
			moments.add(new Moment(step - 1, last.frame));
		}
		moments.add(new Moment(step, frame));
		this.velocity = velocity;
		this.spin = spin;
	}

	/** Новый тик: встаёт туда, где была на сервере в миг {@code now}; прошлый тик показывал миг {@code was}. */
	void advance(double was, double now) {
		int last = moments.getLast().step;
		pace = Math.max(Math.min(now, last) - Math.min(was, last), 0);
		advance(at(now));
		boolean rests = velocity.equals(Vec3.ZERO) && spin.equals(Vec3.ZERO);
		if (pace > 0 || rests) {
			// иначе её пакеты опоздали: на экране она замерла, но скорость у неё прежняя
			from = before();
			to = frame();
			took = pace = pace > 0 ? pace : 1;
		}
	}

	@Override
	public double pace() {
		return pace;
	}

	@Override
	public Vec3 speed(Vec3 at) {
		return speed(at, from, to, took);
	}

	@Override
	public Frame known() {
		return moments.getLast().frame;
	}

	private Frame at(double now) {
		while (moments.size() > 1) {
			Iterator<Moment> known = moments.iterator();
			Moment from = known.next(), to = known.next();
			if (now < to.step) {
				return from.frame.toward(to.frame, (now - from.step) / (to.step - from.step), middle());
			}
			moments.removeFirst();
		}
		return moments.getFirst().frame;
	}

	private Vec3 middle() {
		return box().getCenter();
	}

	/** Начался кадр: она встаёт туда, где её видно, — между прошлым тиком и нынешним, как и существа. */
	void show(float part) {
		if (moving()) {
			exact = frame();
			place(before().toward(exact, part, middle()));
		}
		shown = frame();
	}

	/** Кадр нарисован. */
	void hide() {
		if (exact != null) {
			place(exact);
			exact = null;
		}
	}

	/** Она встала сюда и больше не сдвинется. */
	void settle(Frame goal) {
		Moment last = moments.getLast();
		moments.clear();
		moments.add(new Moment(last.step, goal));
		velocity = spin = Vec3.ZERO;
		advance(goal);
		advance(goal);
		shown = from = to = goal;
	}

	/** Где игрок сейчас видит эту точку двора. */
	public Vec3 shown(double x, double y, double z) {
		return shown.out(x - zero.getX(), y - zero.getY(), z - zero.getZ());
	}

	/** Поза этого тика, даже пока рисуется кадр. */
	Frame exact() {
		return exact == null ? frame() : exact;
	}

	@Override
	public boolean moving() {
		return before() != exact();
	}

	@Override
	public void changed(long section) {
		super.changed(section);
		light.changed();
	}

	@Override
	protected void changedColumn(int chunkX, int chunkZ) {
		super.changedColumn(chunkX, chunkZ);
		light.changed();
	}

	/** Перебирает её секции, где есть блоки; номера — от нуля. */
	public void blocks(BiConsumer<SectionPos, LevelChunkSection> each) {
		for (LevelChunk chunk : home.chunksOf(plot)) {
			for (int i = 0; i < chunk.getSectionsCount(); i++) {
				if (!chunk.getSection(i).hasOnlyAir()) {
					each.accept(section(SectionPos.of(chunk.getPos(), chunk.getSectionYFromSectionIndex(i))), chunk.getSection(i));
				}
			}
		}
	}

	/** Куда она перешла в этом тике. Раз в тик: по двум позам движок судит о скорости. */
	void move(Orders orders) {
		if (!embodied) {
			orders.body(id, false, before().pose());
			embodied = true;
			moved = false;
		}
		if (moving() || moved) {
			// остановилась — сказать и об этом: иначе движок вёз бы стоящих на ней и дальше
			orders.move(id, frame().pose());
		}
		moved = moving();
	}

	@Override
	protected void tell(Orders orders, BlockBook book) {
		if (embodied && hasNews()) {
			super.tell(orders, book);
		}
	}

	/** Пришла ли она целиком: на неё можно ступить. */
	boolean whole() {
		return embodied && home.chunksOf(plot).size() >= chunks;
	}

	/** Движок сменился: рассказать ему всё заново. */
	void disembody() {
		embodied = false;
		forgetBlocks();
	}
}
