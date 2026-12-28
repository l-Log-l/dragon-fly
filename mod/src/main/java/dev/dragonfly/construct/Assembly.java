package dev.dragonfly.construct;

import com.mojang.logging.LogUtils;
import dev.dragonfly.Tuning;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Blueprint;
import dev.dragonfly.api.ConstructData;
import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.api.ShipPart;
import dev.dragonfly.settings.Clerk;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterable;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/** Сборка: блоки мира становятся конструкцией. Они уезжают во двор, а на их месте в тот же тик появляется тело. А по чертежу её строят сразу во дворе. */
public final class Assembly {
	private static final Logger LOG = LogUtils.getLogger();

	/** Просьба, какой её видят моды. */
	static final class Petition implements ConstructEvents.Request {
		private final ServerLevel level;
		private final @Nullable ServerPlayer player;
		private final @Nullable ServerConstruct from;
		private final LongOpenHashSet blocks;
		/** Что моды просят записать на то, что выйдет. */
		private final List<Consumer<Satchel>> marks = new ArrayList<>();
		private @Nullable Component refusal;

		private Petition(ServerLevel level, @Nullable ServerPlayer player, @Nullable ServerConstruct from, LongOpenHashSet blocks) {
			this.level = level;
			this.player = player;
			this.from = from;
			this.blocks = blocks;
		}

		@Override
		public ServerLevel level() {
			return level;
		}

		@Override
		public @Nullable ServerPlayer player() {
			return player;
		}

		@Override
		public @Nullable ServerConstruct from() {
			return from;
		}

		@Override
		public void forEachBlock(Consumer<BlockPos> each) {
			blocks.forEach(cell -> each.accept(BlockPos.of(cell)));
		}

		@Override
		public <T> void set(ConstructData<T> data, T value) {
			Datum<T> datum = (Datum<T>) data;
			// об ошибке мод узнает сейчас, а не посреди сборки
			datum.check(value);
			marks.add(satchel -> satchel.set(datum, value));
		}

		/** Записывает на готовое всё, что просили. */
		void sign(ServerConstruct built) {
			marks.forEach(mark -> mark.accept(built.satchel));
		}

		@Override
		public void refuse(Component why) {
			if (refusal == null) {
				refusal = why;
			}
		}
	}

	private Assembly() {
	}

	/** Эти места — номерами. */
	public static LongOpenHashSet cells(Iterable<BlockPos> blocks) {
		LongOpenHashSet cells = new LongOpenHashSet();
		blocks.forEach(pos -> cells.add(pos.asLong()));
		return cells;
	}

	/**
	 * Спрашивает моды, не против ли они.
	 *
	 * @param from от чего отделяют; {@code null} — собирают из блоков мира
	 */
	static Petition ask(ServerLevel level, @Nullable ServerPlayer who, @Nullable ServerConstruct from, LongOpenHashSet blocks) throws AssemblyException {
		Petition petition = new Petition(level, who, from, blocks);
		ConstructEvents.ASSEMBLE.invoker().assemble(petition);
		if (petition.refusal != null) {
			throw new AssemblyException(petition.refusal);
		}
		if (from != null && !from.ready()) {
			throw refusal("nothing");
		}
		return petition;
	}

	/**
	 * Можно ли ему собирать, сажать, клеить и носить конструкции: {@link Tuning#BUILDERS}.
	 *
	 * @param who {@code null} — никто: сработал редстоун. Чей он, не узнать, поэтому под запретом и он
	 */
	public static void allow(@Nullable ServerPlayer who) throws AssemblyException {
		if (Tuning.BUILDERS.get() == Tuning.Who.OPERATORS && (who == null || !Clerk.may(who, Permissions.COMMANDS_GAMEMASTER))) {
			throw refusal("operators");
		}
	}

	/** Можно ли ему ещё и трогать именно эту: хозяин мог не разрешить, {@link ConstructEvents#GRAB}. */
	public static void allow(@Nullable ServerPlayer who, ServerConstruct construct) throws AssemblyException {
		allow(who);
		if (who != null && !ConstructEvents.GRAB.invoker().grab(who, construct)) {
			throw refusal("forbidden");
		}
	}

	/** Не слишком ли много их уже. Обломков это не касается: их не просят, они случаются. */
	static void fits(ServerLevel level) throws AssemblyException {
		int most = Tuning.MOST_CONSTRUCTS.get();
		if (most > 0 && ServerConstructs.count(level.getServer()) >= most) {
			throw refusal("too_many_constructs", most);
		}
	}

	/**
	 * Блоки коробки, которым есть куда ехать: не воздух, не жидкость и не коренная порода.
	 *
	 * @throws AssemblyException коробка длиннее, чем бывает конструкция, загружена не вся, или блоков в ней слишком много
	 */
	public static LongOpenHashSet box(ServerLevel level, BlockPos a, BlockPos b) throws AssemblyException {
		Patch box = Patch.of(a, b);
		if (box.longest() > 2 * Yard.REACH) {
			throw refusal("too_long", 2 * Yard.REACH);
		}
		LongOpenHashSet blocks = new LongOpenHashSet();
		Selection.box(level, box, Tuning.MOST_BLOCKS.get(), blocks);
		return blocks;
	}

	/**
	 * Собирает всё, что связано с этим блоком, кроме земли.
	 *
	 * @param who кто попросил; {@code null} — никто
	 * @throws AssemblyException как у {@link #assemble}, а ещё — если связанного слишком много
	 */
	public static ServerConstruct launch(ServerLevel level, BlockPos start, @Nullable ServerPlayer who) throws AssemblyException {
		return assemble(level, bound(level, start, pos -> false), who);
	}

	/**
	 * То же, но не дальше некоторых блоков, а на конструкции — отделяет.
	 *
	 * @param except какие не брать; связь через них не идёт
	 */
	public static ServerConstruct take(ServerLevel level, BlockPos start, Predicate<BlockPos> except) throws AssemblyException {
		LongOpenHashSet blocks = bound(level, start, except);
		ServerConstruct whole = ServerConstructs.at(level, start);
		return whole == null ? assemble(level, blocks) : ServerConstructs.of(level).split(whole, blocks, null);
	}

	/** Всё, что связано с этим блоком. */
	private static LongOpenHashSet bound(ServerLevel level, BlockPos start, Predicate<BlockPos> except) throws AssemblyException {
		int most = Tuning.MOST_BLOCKS.get();
		Selection selection = new Selection(level, start, most, except);
		selection.grow(Integer.MAX_VALUE);
		if (selection.tooMany()) {
			throw refusal("too_many", most);
		}
		return selection.blocks();
	}

	/**
	 * Собирает конструкцию из этих блоков. Те, что держатся за землю или за что-то ещё, чего с собой не берут, остаются на месте.
	 *
	 * @param who кто попросил; {@code null} — никто
	 * @throws AssemblyException блоков нет, они уже чья-то часть, не загружены, за границей мира, под защитой или занимают слишком много места
	 */
	public static ServerConstruct assemble(ServerLevel level, LongOpenHashSet chosen, @Nullable ServerPlayer who) throws AssemblyException {
		fits(level);
		if (!loaded(level, chosen)) {
			throw refusal("not_loaded");
		}
		LongOpenHashSet blocks = new LongOpenHashSet(chosen);
		Selection.leave(level, blocks);
		if (blocks.isEmpty()) {
			throw refusal("nothing");
		}
		Size size = Size.of(blocks);
		if (size.longest() > 2 * Yard.REACH) {
			throw refusal("too_long", 2 * Yard.REACH);
		}
		if (Yard.contains(size.highX)) {
			throw refusal("already");
		}
		if (!level.getWorldBorder().isWithinBounds(size.lowX, size.lowZ) || !level.getWorldBorder().isWithinBounds(size.highX, size.highZ)) {
			throw refusal("beyond");
		}
		Petition petition = ask(level, who, null, blocks);
		ServerConstructs constructs = ServerConstructs.of(level);
		int plot = constructs.freePlot();
		if (plot < 0) {
			throw refusal("no_room");
		}
		Cargo cargo = new Cargo(level, blocks);
		if (cargo.isEmpty()) {
			throw refusal("nothing");
		}
		BlockPos anchor = size.anchor();
		ServerConstruct construct = constructs.create(plot, Frame.at(anchor.getX(), anchor.getY(), anchor.getZ()), cargo.columns(anchor));
		petition.sign(construct);
		cargo.settle(constructs, construct, anchor);
		constructs.tell(construct);
		constructs.lifted(construct, Patch.around(cargo.cells()));
		Waters.launch(constructs, construct, cargo);
		cargo.announce();
		// конструкция — всегда одно целое: что с остальным не связано, тут же станет отдельным
		constructs.orders().doubt(construct.id);
		constructs.appeared(construct, ConstructEvents.Origin.ASSEMBLED);
		return construct;
	}

	/** То же, когда никто не просил. */
	public static ServerConstruct assemble(ServerLevel level, LongOpenHashSet chosen) throws AssemblyException {
		return assemble(level, chosen, null);
	}

	/**
	 * Строит конструкцию по чертежу.
	 *
	 * @param at   где в мире окажется середина блока (0, 0, 0) чертежа
	 * @param turn как она повёрнута; {@code null} — никак
	 * @throws AssemblyException чертёж пуст, слишком велик, это место за границей мира, или конструкций уже слишком много
	 */
	public static ServerConstruct build(ServerLevel level, Blueprint plan, Vec3 at, @Nullable Quaterniondc turn) throws AssemblyException {
		Quaterniond turned = turn == null ? new Quaterniond() : new Quaterniond(turn).normalize();
		if (!Double.isFinite(at.lengthSqr()) || !turned.isFinite()) {
			throw new IllegalArgumentException("Не число: место " + at + ", поворот " + turn);
		}
		fits(level);
		LongArrayList cells = new LongArrayList(plan.size());
		plan.forEachBlock((pos, state) -> cells.add(pos.asLong()));
		if (cells.isEmpty()) {
			throw refusal("nothing");
		}
		Size size = Size.of(cells);
		if (size.longest() > 2 * Yard.REACH) {
			throw refusal("too_long", 2 * Yard.REACH);
		}
		if (size.highY - size.lowY >= level.getHeight()) {
			throw refusal("too_tall", level.getHeight());
		}
		if (!level.getWorldBorder().isWithinBounds(at.x, at.z) || Math.abs(at.y) > Level.MAX_ENTITY_SPAWN_Y) {
			throw refusal("beyond");
		}
		ServerConstructs constructs = ServerConstructs.of(level);
		int plot = constructs.freePlot();
		if (plot < 0) {
			throw refusal("no_room");
		}
		BlockPos anchor = size.anchor();
		LongOpenHashSet columns = new LongOpenHashSet();
		cells.forEach(cell -> ServerConstruct.reach(columns, BlockPos.getX(cell) - anchor.getX(), BlockPos.getZ(cell) - anchor.getZ()));
		Vec3 zero = at.add(new Frame(0, 0, 0, turned).out(anchor.getX() - 0.5, anchor.getY() - 0.5, anchor.getZ() - 0.5));
		// поза — какой её запомнит движок, до последнего знака
		ServerConstruct construct = constructs.create(plot, Frame.of(new Frame(zero.x, zero.y, zero.z, turned).pose()), columns);
		BlockPos by = construct.zero.subtract(anchor);
		try {
			constructs.load(construct);
			constructs.moving = true;
			raise(level, plan, by);
		} catch (Throwable failed) {
			cells.forEach(cell -> level.setBlock(BlockPos.of(cell).offset(by), Blocks.AIR.defaultBlockState(), Cargo.SILENT));
			constructs.discard(construct);
			throw failed;
		} finally {
			constructs.moving = false;
		}
		constructs.tell(construct);
		cells.forEach(cell -> settle(level, BlockPos.of(cell).offset(by)));
		constructs.orders().doubt(construct.id);
		constructs.appeared(construct, ConstructEvents.Origin.BUILT);
		return construct;
	}

	/** Ставит блоки чертежа вместе с содержимым. Соседи друг друга пока не замечают. */
	private static void raise(ServerLevel level, Blueprint plan, BlockPos by) {
		try (ProblemReporter.ScopedCollector problems = new ProblemReporter.ScopedCollector(LOG)) {
			plan.forEachBlock((at, state) -> {
				BlockPos pos = at.offset(by);
				level.setBlock(pos, state.getBlock() instanceof ShipPart part ? part.placed(state, true) : state, Cargo.SILENT);
				CompoundTag contents = plan.contents(at);
				BlockEntity entity = contents == null ? null : level.getBlockEntity(pos);
				if (entity != null) {
					entity.loadWithComponents(TagValueInput.create(problems.forChild(entity.problemPath()), level.registryAccess(), contents));
					entity.setChanged();
				}
			});
		}
	}

	/** Блок замечает соседей: забор с ними соединяется, песок без опоры собирается падать, лампа у рычага загорается. */
	private static void settle(ServerLevel level, BlockPos pos) {
		BlockState was = level.getBlockState(pos);
		Block.updateOrDestroy(was, Block.updateFromNeighbourShapes(was, level, pos), level, pos, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS);
		BlockState now = level.getBlockState(pos);
		if (!now.isAir()) {
			now.onPlace(level, pos, Blocks.AIR.defaultBlockState(), false);
			level.neighborChanged(pos, now.getBlock(), null);
		}
	}

	/** Что занимают блоки: нижний угол и верхний, оба входят. */
	private record Size(int lowX, int lowY, int lowZ, int highX, int highY, int highZ) {
		static Size of(LongIterable blocks) {
			int[] low = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE}, high = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
			blocks.forEach(pos -> {
				int x = BlockPos.getX(pos), y = BlockPos.getY(pos), z = BlockPos.getZ(pos);
				low[0] = Math.min(low[0], x);
				low[1] = Math.min(low[1], y);
				low[2] = Math.min(low[2], z);
				high[0] = Math.max(high[0], x);
				high[1] = Math.max(high[1], y);
				high[2] = Math.max(high[2], z);
			});
			return new Size(low[0], low[1], low[2], high[0], high[1], high[2]);
		}

		int longest() {
			return Math.max(highX - lowX, highZ - lowZ);
		}

		/** Клетка, которая станет нулём конструкции. */
		BlockPos anchor() {
			return new BlockPos(anchor(lowX, highX), anchor(lowY, highY), anchor(lowZ, highZ));
		}

		/**
		 * Что станет нулём, если блоки занимают отсюда досюда: конструкция ляжет посередине и в наименьшем числе секций. Ящик, поставленный на угол,
		 * занял бы их восемь, а с ними восемь сеток и четыре чанка, — вместо одной.
		 *
		 * <p>И, если места хватает, чётная клетка останется чётной: от этого зависит, как у Create повёрнуты зубья шестерни и как ложатся шахматные
		 * узоры. Иначе при сборке всё это разом перещёлкнулось бы.
		 */
		private static int anchor(int low, int high) {
			int size = high - low + 1, sections = size + 15 >> 4, spare = sections * 16 - size, start = low - (spare >> 1);
			return (spare == 0 ? start : start & ~1) + (sections >> 1) * 16;
		}
	}

	/** Здесь ли и блоки, и всё, что на них висит: рамки игра загружает позже самого чанка. */
	private static boolean loaded(ServerLevel level, LongOpenHashSet blocks) {
		LongOpenHashSet columns = new LongOpenHashSet();
		blocks.forEach(pos -> columns.add(ChunkPos.asLong(BlockPos.getX(pos) >> 4, BlockPos.getZ(pos) >> 4)));
		return columns.longStream().allMatch(level::areEntitiesLoaded);
	}

	static AssemblyException refusal(String why, Object... parts) {
		return new AssemblyException(Component.translatable("construct.dragonfly.refusal." + why, parts));
	}
}
