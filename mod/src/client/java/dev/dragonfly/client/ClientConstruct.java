package dev.dragonfly.client;

import dev.dragonfly.block.BlockBook;
import dev.dragonfly.client.light.OwnLight;
import dev.dragonfly.client.render.ConstructModel;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.Rooms;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.net.RoomsPayload;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Конструкция у игрока: позы приходят с сервера, а показывается она плавно, между двумя известными. */
public final class ClientConstruct extends Construct {
	/** @param fills что было налито в её отсеки */
	private record Moment(int step, Frame frame, List<Rooms.Fill> fills) {
	}

	private final ClientConstructs home;
	/** Известные позы: от той, что показывают сейчас, до последней пришедшей. */
	private final ArrayDeque<Moment> moments = new ArrayDeque<>();
	/** Поза этого тика, пока рисуется кадр между тиками. */
	private @Nullable Frame exact;
	/** Налитое в прошлом тике и в нынешнем. */
	private List<Rooms.Fill> were = List.of(), are = List.of();
	/** Корпус, части которого ещё приходят. */
	private @Nullable Long2ObjectOpenHashMap<char[]> draft;
	/** Поза в последнем нарисованном кадре. */
	private Frame shown;
	/** До какого шага сервера её путь уже показан. */
	private double reached;
	/** До этого шага она стояла: пока вестей не было, показывать было нечего. */
	private int stood;
	/** Двигалась ли она в прошлом тике. */
	private boolean moved;
	private double pace = 1;
	/** Последний её путь: из какой позы в какую и за сколько тиков сервера. */
	private Frame from, to;
	private double took = 1;
	private Vec3 velocity = Vec3.ZERO, spin = Vec3.ZERO;
	/** Сколько её чанков обещал сервер. */
	private final int chunks;
	/** Есть ли её тело в движке клиента и рассказано ли ему о ней всё. */
	private boolean embodied, whole;
	/** Волна, которая сейчас по ней идёт. */
	private @Nullable Ripple ripple;
	public final ConstructModel model;
	public final OwnLight light = new OwnLight(this);
	public final Tint tint;

	ClientConstruct(ClientConstructs home, long id, int plot, int step, int chunks, Frame frame) {
		super(home.level(), id, plot, frame);
		this.home = home;
		this.chunks = chunks;
		moments.add(new Moment(step, frame, List.of()));
		reached = stood = step;
		from = to = shown = frame;
		model = new ConstructModel(this);
		tint = new Tint(this);
	}

	/** Она только что отвалилась от той и до этого мига летела с ней: игрок видит её там же, где видел эти блоки. */
	void parted(ClientConstruct whole) {
		Moment born = moments.getFirst();
		moments.clear();
		// отсеки у куска свои, и о них сервер скажет отдельно
		whole.moments.forEach(moment -> moments.add(new Moment(moment.step, moment.frame, List.of())));
		reached = whole.reached;
		stood = whole.stood;
		heard(born.step, born.frame, whole.velocity, whole.spin, List.of());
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
		ripple = whole.ripple;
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

	void heard(int step, Frame frame, Vec3 velocity, Vec3 spin, List<Rooms.Fill> fills) {
		Moment last = moments.getLast();
		if (step <= last.step) {
			return;
		}
		if (step > last.step + 1) {
			// между ними она стояла: о тех, кто не двигался, сервер молчит
			stood = step - 1;
			moments.add(new Moment(stood, last.frame, last.fills));
		}
		moments.add(new Moment(step, frame, fills));
		this.velocity = velocity;
		this.spin = spin;
	}

	/** Часть её корпуса, каким он стал. Как только пришла последняя, отсеки у игрока новые. */
	void heard(RoomsPayload payload) {
		if (draft == null || payload.whole()) {
			draft = payload.whole() ? new Long2ObjectOpenHashMap<>() : new Long2ObjectOpenHashMap<>(rooms().cells());
		}
		for (RoomsPayload.Section section : payload.sections()) {
			if (section.empty()) {
				draft.remove(section.at());
			} else {
				draft.put(section.at(), section.cells());
			}
		}
		if (!payload.last()) {
			return;
		}
		rooms(new Rooms(draft));
		draft = null;
		restyle();
		// у нового корпуса и номера отсеков другие: прежнее налитое к ним не относится
		List<Moment> known = List.copyOf(moments);
		moments.clear();
		known.forEach(moment -> moments.add(new Moment(moment.step, moment.frame, payload.fills())));
		were = are = payload.fills();
		rooms().fill(are);
	}

	/**
	 * Новый тик: встаёт туда, где была на сервере в миг {@code now}; часы прошлого тика показывали {@code was}.
	 *
	 * <p>Время её пути отсчитывается от того мига, до которого его в самом деле показали. Весть опоздала — корабль на экране замер, а
	 * часы ушли вперёд, и по ним весь догнанный путь пришёлся бы на сотую долю шага: команда улетела бы с палубы в сто раз быстрее неё.
	 */
	void advance(double was, double now) {
		reached = Math.max(reached, Math.min(was, stood));
		double goal = Math.max(Math.min(now, moments.getLast().step), reached);
		pace = goal - reached;
		reached = goal;
		Moment here = at(goal);
		advance(here.frame);
		were = are;
		are = here.fills;
		pour(are);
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

	private Moment at(double now) {
		while (moments.size() > 1) {
			Iterator<Moment> known = moments.iterator();
			Moment from = known.next(), to = known.next();
			if (now < to.step) {
				double part = (now - from.step) / (to.step - from.step);
				return new Moment(from.step, from.frame.toward(to.frame, part, middle()), Rooms.between(from.fills, to.fills, (float) part));
			}
			moments.removeFirst();
		}
		return moments.getFirst();
	}

	private void pour(List<Rooms.Fill> now) {
		if (rooms().wet() || !now.isEmpty()) {
			rooms().fill(now);
		}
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
		if (were != are) {
			pour(Rooms.between(were, are, part));
		}
		shown = frame();
	}

	/** Кадр нарисован. */
	void hide() {
		if (exact != null) {
			place(exact);
			exact = null;
		}
		if (were != are) {
			pour(are);
		}
	}

	/** Она встала сюда и больше не сдвинется. */
	void settle(Frame goal) {
		Moment last = moments.getLast();
		moments.clear();
		moments.add(new Moment(last.step, goal, last.fills));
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
		restyle();
	}

	@Override
	protected void changedColumn(int chunkX, int chunkZ) {
		super.changedColumn(chunkX, chunkZ);
		restyle();
	}

	/** Сменились её блоки или корпус: свет и вода в ней видны уже не так. */
	private void restyle() {
		light.changed();
		model.changed();
	}

	public @Nullable Ripple ripple() {
		return ripple;
	}

	void wave(@Nullable Ripple next) {
		model.tighten();
		ripple = next;
	}

	/** Часы волны идут вместе с тиками: на паузе она замирает. */
	void tick(double now) {
		if (ripple != null) {
			ripple.tick(now);
			if (ripple.over(now)) {
				wave(null);
			}
		}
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

	/** Заводит ей тело, если его ещё нет. */
	void embody(Orders orders, Frame at) {
		if (!embodied) {
			orders.body(id, false, at.pose());
			embodied = true;
			moved = false;
		}
	}

	/** Куда она перешла в этом тике. Раз в тик: по двум позам движок судит о скорости. */
	void move(Orders orders) {
		embody(orders, before());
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
		whole = embodied && arrived();
	}

	/** Пришла ли она целиком и знает ли о ней движок: на неё можно ступить, и известно, велика ли она. */
	public boolean whole() {
		return whole;
	}

	/** Пришли ли все её чанки. */
	boolean arrived() {
		return home.chunksOf(plot).size() >= chunks;
	}

	/** Движок сменился: рассказать ему всё заново. */
	void disembody() {
		embodied = whole = false;
		forgetBlocks();
	}
}
