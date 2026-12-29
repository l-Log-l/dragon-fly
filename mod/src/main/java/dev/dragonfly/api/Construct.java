package dev.dragonfly.api;

import dev.dragonfly.api.physics.Body;
import dev.dragonfly.api.physics.Joint;
import dev.dragonfly.api.physics.Rope;
import dev.dragonfly.construct.Assembly;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.construct.Sight;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Visit;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.ApiStatus;
import org.joml.Matrix4f;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

/**
 * Конструкция: постройка, которая движется целиком. Есть и на сервере, и у игрока.
 *
 * <p>Её блоки — настоящие блоки того же измерения, только стоят они далеко за краем мира, во дворе. Там они тикают, горят и хранят вещи, а
 * видны и осязаемы там, где конструкция сейчас. Поэтому у каждого места на ней два адреса, во дворе и в мире; переводят один в другой
 * {@link #toWorld} и {@link #toYard}.
 *
 * <pre>{@code
 * Construct ship = Construct.at(level, pos);
 * if (ship != null) {
 * 	ship.body().applyForce(new Vec3(0, 40_000, 0), pos);
 * }
 * }</pre>
 *
 * <p>Приказывать — только из потока своего мира: сервера или игры. А спросить, чей это блок и где он в мире, можно из любого: {@link #at},
 * {@link #near}, {@link #toWorld}, {@link #matrix}. Ссылку на конструкцию, которой больше нет, хранить можно: она ответит последним, что знала, а
 * приказы пропустит. Надолго лучше запоминать {@link #uuid()}.
 */
@ApiStatus.NonExtendable
public interface Construct {
	// найти

	/** Чей это блок. {@code null} — обычный блок мира. */
	static @Nullable Construct at(Level level, BlockPos pos) {
		return Constructs.at(level, pos);
	}

	/** Во дворе ли это место, и если да — чьё оно. */
	static @Nullable Construct at(Level level, Vec3 place) {
		return at(level, BlockPos.containing(place));
	}

	/** На чём стоит этот блок. {@code null} — просто в мире. */
	static @Nullable Construct at(BlockEntity block) {
		return block.getLevel() == null ? null : at(block.getLevel(), block.getBlockPos());
	}

	/** С какой конструкцией он едет: стоит на ней, сидит или висит. {@code null} — ни с какой. */
	static @Nullable Construct under(Entity entity) {
		Construct host = Ride.host(entity);
		// рамка и картина живут во дворе, на своей стене
		return host != null ? host : at(entity.level(), entity.blockPosition());
	}

	/** Чью коробку задевает эта коробка мира. */
	static List<Construct> near(Level level, AABB box) {
		return Constructs.of(level).near(box).stream().filter(one -> one.ready()).<Construct>map(one -> one).toList();
	}

	/** Все, кто сейчас здесь: на сервере — загруженные, у игрока — те, что он видит. */
	static List<Construct> all(Level level) {
		return Constructs.of(level).all().stream().filter(one -> one.ready()).<Construct>map(one -> one).toList();
	}

	/** По её постоянному номеру. {@code null} — её нет или она лежит на диске, см. {@link #stored}. */
	static @Nullable Construct get(Level level, UUID uuid) {
		dev.dragonfly.construct.Construct found = Constructs.of(level).find(uuid);
		return found != null && found.ready() ? found : null;
	}

	/** Лежит ли она на диске, потому что рядом никого нет. Подойдёт игрок — вернётся сама, и об этом скажет {@link ConstructEvents#APPEARED}. */
	static boolean stored(ServerLevel level, UUID uuid) {
		return ServerConstructs.of(level).stored(uuid);
	}

	/**
	 * Чей это блок, даже если она на диске: поднимет её и дождётся. Игрока рядом может и не быть, поэтому так ищут корабль, на который хотят
	 * кого-нибудь перенести. Ждать приходится до секунды, так что не каждый тик. Не придёт никто — через несколько секунд она снова ляжет на диск.
	 *
	 * @return {@code null} — обычный блок мира, или её больше нет; что из двух, скажет {@link #aboard}
	 */
	static @Nullable Construct fetch(ServerLevel level, BlockPos block) {
		return ServerConstructs.of(level).fetch(block);
	}

	/** То же по постоянному номеру. {@code null} — её больше нет. */
	static @Nullable Construct fetch(ServerLevel level, UUID uuid) {
		return ServerConstructs.of(level).summon(uuid, true);
	}

	/** Адрес ли это двора: блок конструкции, хотя бы она сейчас и лежала на диске или её уже не было. */
	static boolean aboard(BlockPos pos) {
		return ServerConstructs.aboard(pos);
	}

	/**
	 * Где это место в мире. Место мира вернётся как есть, поэтому спросить можно о любом. Место на конструкции, которой сейчас нет, — тоже как
	 * есть, во дворе: если она могла лечь на диск, сначала {@link #fetch}.
	 */
	static Vec3 toWorld(Level level, Vec3 at) {
		return Constructs.toWorld(level, at);
	}

	/** То же для тех, кто считает в JOML: меняет само место и его же возвращает. */
	static Vector3d toWorld(Level level, Vector3d at) {
		Vec3 world = toWorld(level, new Vec3(at.x, at.y, at.z));
		return at.set(world.x, world.y, world.z);
	}

	/** Где в мире середина этого блока. */
	static Vec3 toWorld(Level level, BlockPos block) {
		return Constructs.toWorld(level, Vec3.atCenterOf(block));
	}

	/**
	 * Луч игры, попав в блок конструкции, называет её блок, а точку — в мире. Здесь и точка станет её: от неё меряют, в какую часть блока попали. Попадание
	 * в обычный блок вернётся как есть.
	 */
	static BlockHitResult toYard(Level level, BlockHitResult hit) {
		return Sight.inYard(level, hit);
	}

	/**
	 * Блок берётся за всех, кто рядом: вентилятор дует, пресс давит, лента везёт. Блоки стоят во дворе, а существа — в мире, поэтому на это время все, кого
	 * задевает коробка, сами стоят во дворе: там же относительно блоков, где их и видно. Место, взгляд и скорость у них — в осях корабля. Сдвинули их или
	 * толкнули — так они и вернутся.
	 *
	 * <pre>{@code
	 * AABB wind = new AABB(pos).expandTowards(facing.getUnitVec3().scale(6));
	 * Construct.among(level, wind, () -> level.getEntities(null, wind).forEach(one -> one.push(facing.getUnitVec3().scale(0.1))));
	 * }</pre>
	 *
	 * @param near коробка двора; коробка мира тоже годится: там и так все на местах
	 */
	static void among(Level level, AABB near, Runnable action) {
		Visit.all(level, near, action);
	}

	// собрать

	/**
	 * Спускает постройку: всё, что связано с этим блоком гранью или ребром, кроме земли. Блоки уезжают со всем, что в них лежит и на них висит.
	 * Адреса у них теперь другие: новый по прежнему скажет {@link #toYard(BlockPos)}.
	 *
	 * @throws AssemblyException спускать нечего или нельзя; что сказать игроку — в {@link AssemblyException#reason()}
	 */
	static Construct launch(ServerLevel level, BlockPos block) throws AssemblyException {
		return Assembly.launch(level, block, null);
	}

	/** То же по просьбе игрока: проверит и его права. */
	static Construct launch(ServerLevel level, BlockPos block, ServerPlayer who) throws AssemblyException {
		Assembly.allow(who);
		return Assembly.launch(level, block, who);
	}

	/**
	 * То же, но некоторые блоки останутся на месте, и связь через них не идёт: так подшипник забирает всё, что на нём держится, а сам стоит,
	 * где стоял. Если это блок конструкции, то от неё отделится эта часть, как в {@link #split}.
	 *
	 * @param except какие блоки не брать. Одного подшипника мало: стена вокруг него касается того, что на нём, рёбрами — и уехала бы следом
	 */
	static Construct launch(ServerLevel level, BlockPos block, Predicate<BlockPos> except) throws AssemblyException {
		return Assembly.take(level, block, except);
	}

	/**
	 * Собирает конструкцию ровно из этих блоков мира. Что в них не связано между собой, тут же разойдётся само.
	 *
	 * @throws AssemblyException блоков нет, они уже на конструкции, не загружены или занимают слишком много места
	 */
	static Construct assemble(ServerLevel level, Iterable<BlockPos> blocks) throws AssemblyException {
		return Assembly.assemble(level, Assembly.cells(blocks), null);
	}

	/** То же по просьбе игрока: проверит и его права. */
	static Construct assemble(ServerLevel level, Iterable<BlockPos> blocks, ServerPlayer who) throws AssemblyException {
		Assembly.allow(who);
		return Assembly.assemble(level, Assembly.cells(blocks), who);
	}

	/**
	 * Строит конструкцию по чертежу: блоков в мире для этого не нужно. Занято ли место, не проверяется: что окажется внутри другого, то
	 * физика мягко вытолкнет.
	 *
	 * @param at где в мире окажется середина блока (0, 0, 0) чертежа. Выше потолка мира тоже можно
	 * @throws AssemblyException чертёж пуст или слишком велик, или это место за границей мира
	 */
	static Construct build(ServerLevel level, Blueprint plan, Vec3 at) throws AssemblyException {
		return Assembly.build(level, plan, at, null);
	}

	/** То же, но повёрнутую вокруг этого места. */
	static Construct build(ServerLevel level, Blueprint plan, Vec3 at, Quaterniondc turn) throws AssemblyException {
		return Assembly.build(level, plan, at, turn);
	}

	// что это

	/** Постоянный номер: тот же и после перезапуска, и у игрока. Кусок, который отвалился, получает новый. */
	UUID uuid();

	Level level();

	/** Есть ли она ещё: не села, не рассыпалась и не легла на диск. */
	boolean exists();

	/** Живёт ли она: тикает ли мир вокруг. Иначе её только видно. У игрока — всегда «да». */
	boolean ticking();

	/** Спит ли: неподвижна, и считать её не нужно. Проснётся сама, когда что-нибудь случится. */
	boolean asleep();

	/** Закреплена ли в воздухе, см. {@link Body#setPinned}. */
	boolean pinned();

	// где это

	/** Место двора — в мир. */
	Vec3 toWorld(Vec3 yard);

	/** Середина её блока — в мир. */
	default Vec3 toWorld(BlockPos block) {
		return toWorld(Vec3.atCenterOf(block));
	}

	/** Место мира — во двор. */
	Vec3 toYard(Vec3 world);

	/** Адрес её блока, который сейчас на этом месте мира. Сразу после сборки это новый адрес блока, который там стоял. */
	default BlockPos toYard(BlockPos world) {
		return BlockPos.containing(toYard(Vec3.atCenterOf(world)));
	}

	/** Прямая коробка мира вокруг этой коробки двора. */
	AABB toWorld(AABB yard);

	/** Прямая коробка двора вокруг этой коробки мира. */
	AABB toYard(AABB world);

	/** Направление двора — в мир: куда на самом деле смотрит то, что на борту смотрит на север. */
	Vec3 turnToWorld(Vec3 way);

	default Vec3 turnToWorld(Direction side) {
		return turnToWorld(side.getUnitVec3());
	}

	/** Направление мира — во двор. */
	Vec3 turnToYard(Vec3 way);

	/** То же, что {@link #toWorld(Vec3)}, но для тех, кто считает в JOML: меняет само место и его же возвращает. */
	default Vector3d toWorld(Vector3d yard) {
		Vec3 at = toWorld(new Vec3(yard.x, yard.y, yard.z));
		return yard.set(at.x, at.y, at.z);
	}

	/** Из мира во двор, на месте. */
	default Vector3d toYard(Vector3d world) {
		Vec3 at = toYard(new Vec3(world.x, world.y, world.z));
		return world.set(at.x, at.y, at.z);
	}

	/** Направление из осей конструкции в оси мира, на месте. */
	default Vector3d turnToWorld(Vector3d way) {
		return turn().transform(way);
	}

	/** Направление из осей мира в оси конструкции, на месте. */
	default Vector3d turnToYard(Vector3d way) {
		return turn().transformInverse(way);
	}

	/** Как она повёрнута. Не хранить: вместе с конструкцией поворот не меняется. */
	Quaterniondc turn();

	/**
	 * Матрица, которая переносит её места в мир, — для тех, кто рисует сам. Координаты двора во {@code float} не помещаются, поэтому считать
	 * нужно от чего-нибудь близкого: {@code matrix * v = toWorld(угол блока yard + v) - world}. У игрока, пока рисуется кадр, это ровно то
	 * место, где он её видит; поэтому для рисования берите её в потоке игры, а своим потокам отдавайте готовую.
	 *
	 * @param yard блок на ней: от его угла отсчитаны {@code v}
	 * @param world место мира, от которого отсчитан ответ: глаз или начало отсчёта вашего движка
	 */
	Matrix4f matrix(BlockPos yard, Vec3 world);

	/** Прямая коробка мира вокруг неё. */
	AABB bounds();

	/** Коробка её блоков во дворе. */
	AABB yard();

	/** Перебирает её блоки: место во дворе и что там стоит. Растёкшаяся вода не в счёт. */
	void forEachBlock(BiConsumer<BlockPos, BlockState> each);

	/** Скорость центра масс, блоков в секунду. */
	Vec3 velocity();

	/**
	 * С какой скоростью движется это её место, блоков в секунду: край вертящейся конструкции быстрее середины.
	 *
	 * @param at место в мире или во дворе
	 */
	Vec3 velocityAt(Vec3 at);

	// кто на ней

	/** То же, что {@link #among(Level, AABB, Runnable)}, для одного существа: пока идёт дело, оно стоит среди её блоков. Кто уже во дворе, там и остаётся. */
	void among(Entity entity, Runnable action);

	/**
	 * То же, но не ноги, а глаза: существо смотрит на её блок и тянется к нему, и пока идёт дело, глаз его во дворе ровно там, откуда оно этот блок видит. На
	 * накренившемся корабле это разные места.
	 *
	 * @see #toYard(Level, BlockHitResult)
	 */
	void reach(Entity entity, Runnable action);

	/**
	 * Существо стоит на том, что движется вместе с кораблём, но само не блок: на площадке лифта, на лопастях мельницы. Дальше корабль везёт и его. Звать
	 * каждый тик, пока оно там стоит, на обеих сторонах; можно и изнутри {@link #among}.
	 */
	void carry(Entity entity);

	// свои данные

	/** Что на ней записано; ничего — обычное значение. У игрока — только то, что {@linkplain ConstructData#shown показано}. */
	<T> T get(ConstructData<T> data);

	/** Записывает. Сохранится само, а если надо — само дойдёт до игроков. Только на сервере. */
	<T> void set(ConstructData<T> data, T value);

	// дальше — только на сервере

	/** Масса, силы, скорости. */
	Body body();

	/**
	 * Она сама и все, с кем её держат {@linkplain Joint соединения} и {@linkplain Rope верёвки}, прямо или через других: машина вместе с
	 * колёсами, буксир с баржей. Мир не в счёт.
	 */
	List<Construct> connected();

	/**
	 * Отделяет от неё эти блоки: дальше они — своя конструкция.
	 *
	 * @param blocks места во дворе
	 * @throws AssemblyException отделять нечего, или от неё ничего не останется
	 */
	Construct split(Iterable<BlockPos> blocks) throws AssemblyException;

	/**
	 * Сажает: она подойдёт к ближайшему месту на сетке мира, и её блоки снова станут блоками мира. Это займёт секунду-другую.
	 *
	 * @throws AssemblyException она несётся, или рядом нет места
	 */
	void land() throws AssemblyException;

	/** То же по просьбе игрока: проверит и его права, встанет только там, где ему можно строить, и скажет ему, если что-то помешает. */
	void land(ServerPlayer who) throws AssemblyException;

	/**
	 * Ставит сразу и точно: её блок {@code block} встаёт в клетку {@code at}, остальные — вокруг него. Клетка мира — и она снова просто блоки; клетка двора — и
	 * она становится частью той конструкции: стыковка, склейка. Подвести её на место, чтобы не было рывка, — ваше дело: соединением с мотором.
	 *
	 * @param block её блок, место во дворе
	 * @param turn  на сколько повернуть её блоки вокруг вертикали относительно двора
	 * @throws AssemblyException там занято, не загружено или это она сама
	 */
	void place(BlockPos block, BlockPos at, Rotation turn) throws AssemblyException;

	/** Садится ли она сейчас: идёт к своему месту. Передумали или не вышло — снова «нет». */
	boolean landing();

	/**
	 * Держит загруженными чанки двора под этой коробкой, пока конструкция есть. Под её блоками они загружены и так, а это — для того, что живёт рядом с ними
	 * не блоками: кабина лифта, которая спускается на тросе далеко под корабль. Звать можно каждый тик.
	 */
	void cover(AABB yard);

	/** Рассыпает на вещи, как взрыв. Исчезнет она в конце тика. */
	void crumble();

	/** Убирает вместе с блоками. Сами блоки не выпадут, а то, что лежало в них и висело на них, — выпадет: чужие вещи не пропадают. */
	void remove();
}
