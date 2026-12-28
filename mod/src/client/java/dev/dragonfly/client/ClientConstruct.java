package dev.dragonfly.client;

import dev.dragonfly.block.BlockBook;
import dev.dragonfly.client.light.OwnLight;
import dev.dragonfly.client.render.ConstructModel;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.Rooms;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.net.AppearPayload;
import dev.dragonfly.net.GripPayload;
import dev.dragonfly.net.MotionPayload;
import dev.dragonfly.net.RoomsPayload;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Конструкция у игрока: позы приходят с сервера, а показывается она плавно, между двумя известными. Весть опоздала — летит дальше, как летела. */
public final class ClientConstruct extends Construct {
	/**
	 * @param fills что было налито в её отсеки
	 * @param flies была ли у неё скорость
	 * @param lived сколько шагов она к этому мигу прожила. Летела и не сдвинулась — значит, ждала, пока загрузится мир вокруг: её
	 *              время стояло, и для тех, кто на ней, тоже
	 */
	private record Moment(int step, Frame frame, List<Rooms.Fill> fills, boolean flies, double lived) {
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
	/** Показан ли её путь наугад: сервер о нём ещё не сказал. */
	private boolean guess;
	private Flight flight = Flight.NONE;
	/** Сколько её чанков обещал сервер. */
	private final int chunks;
	/** Есть ли её тело в движке клиента и рассказано ли ему о ней всё. */
	private boolean embodied, whole;
	/** Сказано ли о ней модам. */
	boolean greeted;
	/** Волна, которая сейчас по ней идёт. */
	private @Nullable Ripple ripple;
	/** Кто держит её грави-пушкой и не закреплена ли она. {@code null} — сервер об этом ещё ничего не говорил. */
	private @Nullable GripPayload grip;
	public final ConstructModel model;
	public final OwnLight light = new OwnLight(this);
	/** Досчитывает ли ещё сервер свет её чанков. */
	public boolean dusk;
	public final Tint tint;

	ClientConstruct(ClientConstructs home, AppearPayload payload) {
		super(home.level(), payload.uuid(), payload.motion().id(), payload.plot(), Frame.of(payload.motion().pose()));
		this.home = home;
		chunks = payload.chunks();
		flight = Flight.NONE.next(payload.motion().velocity(), payload.motion().spin(), payload.motion().center(), 0);
		moments.add(new Moment(payload.step(), frame(), List.of(), !flight.rests(), 0));
		reached = stood = payload.step();
		shown = to = frame();
		// летела она и до того, как её увидели: стоящих на ней первый показанный шаг не сорвёт
		from = flight.rests() ? to : flight.after(to, -1, center());
		model = new ConstructModel(this);
		tint = new Tint(this);
	}

	/** Она только что отвалилась от той и до этого мига летела с ней: игрок видит её там же, где видел эти блоки. */
	void parted(ClientConstruct whole) {
		Moment born = moments.getFirst();
		moments.clear();
		// отсеки у куска свои, и о них сервер скажет отдельно
		whole.moments.forEach(moment -> moments.add(new Moment(moment.step, moment.frame, List.of(), moment.flies, moment.lived)));
		reached = whole.reached;
		stood = whole.stood;
		Moment last = moments.getLast();
		if (born.step > last.step) {
			moments.add(new Moment(born.step, born.frame, born.fills, born.flies, last.lived + born.step - last.step));
		}
		flight = whole.flight;
		guess = whole.guess;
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

	@Override
	public boolean exists() {
		return home.get(id) == this;
	}

	@Override
	public boolean ready() {
		return whole && exists();
	}

	/** Скорость центра масс, блоков в секунду. */
	@Override
	public Vec3 velocity() {
		return flight.velocity();
	}

	/** Угловая скорость, радиан в секунду, в осях мира. */
	@Override
	public Vec3 spin() {
		return flight.spin();
	}

	/** Центр масс, от нуля. */
	@Override
	public Vec3 center() {
		return flight.center();
	}

	void heard(int step, MotionPayload.Motion motion) {
		Moment last = moments.getLast();
		if (step <= last.step) {
			return;
		}
		if (step > last.step + 1) {
			// между ними она стояла: о тех, кто не двигался, сервер молчит
			stood = step - 1;
			moments.add(new Moment(stood, last.frame, last.fills, last.flies, last.lived + (last.flies ? 0 : stood - last.step)));
		}
		flight = flight.next(motion.velocity(), motion.spin(), motion.center(), step - last.step);
		Frame frame = Frame.of(motion.pose());
		// весть бывает и о ждущей: сменилась вода или корпус. Так же судит о ней и сервер
		boolean waits = !flight.rests() && frame.same(last.frame);
		moments.add(new Moment(step, waits ? last.frame : frame, motion.fills(), !flight.rests(), moments.getLast().lived + (waits ? 0 : 1)));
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
		light.refitted();
		model.refitted();
		// у нового корпуса и номера отсеков другие: прежнее налитое к ним не относится
		List<Moment> known = List.copyOf(moments);
		moments.clear();
		known.forEach(moment -> moments.add(new Moment(moment.step, moment.frame, payload.fills(), moment.flies, moment.lived)));
		were = are = payload.fills();
		rooms().fill(are);
	}

	/**
	 * Новый тик: встаёт туда, где была на сервере в тот миг, который показывают часы.
	 *
	 * <p>Время её пути отсчитывается от того мига, до которого его в самом деле показали: часы идут и тогда, когда показывать нечего, и по
	 * ним весь догнанный путь пришёлся бы на сотую долю шага — команда улетела бы с палубы в сто раз быстрее неё.
	 */
	void advance(Clock clock) {
		Moment last = moments.getLast();
		reached = Math.max(reached, Math.min(clock.was(), stood));
		double goal = clock.goal(last.step, reached), lived = at(reached).lived;
		reached = goal;
		Moment here = at(goal);
		// пока догадку берут назад, время для неё стоит
		pace = Math.max(here.lived - lived, 0);
		advance(here.frame);
		were = are;
		are = here.fills;
		pour(are);
		boolean guessed = guess;
		guess = goal > last.step;
		if (guess || guessed) {
			// догадка чуть разошлась с правдой, и по показанному пути о скорости не судят
			ahead(last);
		} else if (moving() || !here.flies) {
			from = before();
			to = frame();
			took = pace = pace > 0 ? pace : 1;
		} else if (goal == last.step) {
			// она лишь замерла — мир вокруг стоит, ещё не загружен или вестей нет давно, — а скорость при ней, и с ней она тронется дальше
			ahead(last);
		}
	}

	/** О скорости судит по вести, а не по показанному пути. */
	private void ahead(Moment last) {
		from = last.frame;
		to = onward(last, 1).frame;
		took = 1;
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
				return new Moment(from.step, from.frame.toward(to.frame, part, center()), Rooms.between(from.fills, to.fills, (float) part), from.flies, Mth.lerp(part, from.lived, to.lived));
			}
			moments.removeFirst();
		}
		Moment last = moments.getFirst();
		return now > last.step ? onward(last, now - last.step) : last;
	}

	/** Где она будет через столько шагов сервера, если ничто ей не помешает. */
	private Moment onward(Moment last, double steps) {
		return new Moment(last.step, flight.after(last.frame, steps, center()), last.fills, last.flies, last.lived + steps);
	}

	private void pour(List<Rooms.Fill> now) {
		if (rooms().wet() || !now.isEmpty()) {
			rooms().fill(now);
		}
	}

	/** Начался кадр: она встаёт туда, где её видно, — между прошлым тиком и нынешним, как и существа. */
	void show(float part) {
		if (moving()) {
			exact = frame();
			place(before().toward(exact, part, center()));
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
		moments.add(new Moment(last.step, goal, last.fills, false, last.lived));
		flight = flight.still();
		guess = false;
		advance(goal);
		advance(goal);
		shown = from = to = goal;
	}

	/** Её не стало. Помнят её там, где сервер видел её в последний раз, и с той же скоростью: с ней разлетятся осколки. */
	void perish() {
		Moment last = moments.getLast();
		moments.clear();
		moments.add(last);
		advance(last.frame);
		advance(last.frame);
		shown = last.frame;
		ahead(last);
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

	/** Сменились её блоки: свет и вода в ней видны уже не так. */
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

	@Override
	public boolean carried() {
		return grip != null && grip.holder() != GripPayload.NOBODY;
	}

	@Override
	public boolean carriedBy(Entity entity) {
		return grip != null && grip.holder() == entity.getId() || entity == Minecraft.getInstance().player && GunView.get().held() == this;
	}

	public @Nullable GripPayload grip() {
		return grip;
	}

	void grip(GripPayload now) {
		grip = now;
	}

	/** Закреплена ли она в воздухе. */
	@Override
	public boolean pinned() {
		return grip != null && grip.pinned();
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

	/** Её больше не видно, или её больше нет. Вернётся она под тем же номером. */
	void leave(Orders orders) {
		if (embodied) {
			orders.remove(id);
			embodied = false;
		}
	}

	/** Движок сменился: рассказать ему всё заново. */
	void disembody() {
		embodied = whole = false;
		forgetBlocks();
	}
}
