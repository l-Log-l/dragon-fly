package dev.dragonfly.construct;

import com.mojang.logging.LogUtils;
import dev.dragonfly.Faults;
import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.api.Relocated;
import dev.dragonfly.api.ShipPart;
import dev.dragonfly.entity.Attached;
import dev.dragonfly.entity.Recall;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockEventData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;
import net.minecraft.world.ticks.TickContainerAccess;
import net.minecraft.world.ticks.LevelChunkTicks;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Груз: блоки, снятые со своего места вместе со всем, что в них и на них, — вещами в сундуках, отложенными тиками, рамками, факелами,
 * памятью о них.
 * Их ставят в другое место того же измерения в тот же тик. Внутри груза перемены никто не замечает: ничего не выпадает и не
 * обрывается. Соседи на обоих местах узнают о ней, когда всё уже стоит.
 */
final class Cargo {
	private static final Logger LOG = LogUtils.getLogger();
	static final int SILENT = Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS;
	private static final Direction[] SIDES = Direction.values();

	private record Content(int cell, CompoundTag tag, DataComponentMap components) {
	}

	private final ServerLevel level;
	/** Откуда сняты, по порядку. */
	private final LongArrayList order = new LongArrayList();
	private final LongOpenHashSet cells = new LongOpenHashSet();
	private final List<BlockState> states = new ArrayList<>();
	private final List<Content> contents = new ArrayList<>();
	private final List<ScheduledTick<Block>> blockTicks = new ArrayList<>();
	private final List<ScheduledTick<Fluid>> fluidTicks = new ArrayList<>();
	/** Что вот-вот случится: поршень уже собрался шагнуть. */
	private final List<BlockEventData> events = new ArrayList<>();
	/** Кровати, ульи, магнетиты: их помнят по координатам. И сколько жителей за каждым числится. */
	private final LongArrayList places = new LongArrayList();
	private final IntArrayList owners = new IntArrayList();
	private final List<Entity> attached;
	/** Кто живёт рядом и сам знает, за какие блоки держится. */
	private final List<Entity> minding;
	/** Клетки нового места, залитые водой: блок, который умеет держать её в себе, там промокнет. */
	private final LongOpenHashSet soaked = new LongOpenHashSet();
	/** Куда груз поставлен. */
	private Placement place = Placement.STAY;

	/** Снимает эти блоки, а с ними и то, что без них не удержится: факелы, кнопки, вывески, траву. */
	Cargo(ServerLevel level, LongSet blocks) {
		this.level = level;
		ServerConstructs constructs = ServerConstructs.of(level);
		constructs.moving = true;
		try (ProblemReporter.ScopedCollector problems = new ProblemReporter.ScopedCollector(LOG)) {
			blocks.forEach(pos -> take(pos, problems));
			for (int i = 0; i < order.size(); i++) {
				for (Direction side : SIDES) {
					long next = BlockPos.offset(order.getLong(i), side);
					if (!cells.contains(next) && follows(BlockPos.of(next))) {
						take(next, problems);
					}
				}
			}
		} finally {
			constructs.moving = false;
		}
		ticks(LevelChunk::getBlockTicks, blockTicks);
		ticks(LevelChunk::getFluidTicks, fluidTicks);
		level.blockEvents.removeIf(event -> cells.contains(event.pos().asLong()) && events.add(event));
		attached = order.isEmpty() ? new ArrayList<>() : Attached.on(level, cells, space());
		minding = order.isEmpty() ? List.of() : Attached.minding(level, space());
	}

	private void take(long at, ProblemReporter problems) {
		BlockPos pos = BlockPos.of(at);
		BlockState state = level.getBlockState(pos);
		if (state.isAir() || !cells.add(at)) {
			return;
		}
		if (Recall.matters(state)) {
			places.add(at);
			owners.add(Recall.owners(level, pos));
		}
		BlockEntity entity = state.hasBlockEntity() ? level.getBlockEntity(pos) : null;
		if (entity != null) {
			TagValueOutput tag = TagValueOutput.createWithContext(problems.forChild(entity.problemPath()), level.registryAccess());
			entity.saveCustomOnly(tag);
			contents.add(new Content(order.size(), tag.buildResult(), entity.components()));
			if (entity instanceof Relocated one) {
				Faults.call(one, one::departs);
			}
		}
		order.add(at);
		states.add(state);
		level.setBlock(pos, Blocks.AIR.defaultBlockState(), SILENT);
	}

	/** Осталось ли это висеть в воздухе. Твёрдое держится само: за что — уже решил движок, а жидкость утечёт сама. */
	private boolean follows(BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		if (state.isAir() || state.liquid() || !state.getCollisionShape(level, pos).isEmpty()) {
			return false;
		}
		if (!state.canSurvive(level, pos)) {
			return true;
		}
		// паутине и свету опора не нужна: они остаются у того, кто рядом
		for (Direction side : SIDES) {
			if (!level.getBlockState(pos.relative(side)).isAir()) {
				return false;
			}
		}
		return true;
	}

	private <T> void ticks(Function<LevelChunk, TickContainerAccess<T>> container, List<ScheduledTick<T>> found) {
		LongOpenHashSet chunks = new LongOpenHashSet();
		cells.forEach(pos -> chunks.add(ChunkPos.asLong(BlockPos.getX(pos) >> 4, BlockPos.getZ(pos) >> 4)));
		for (long chunk : chunks) {
			if (container.apply(level.getChunk(ChunkPos.getX(chunk), ChunkPos.getZ(chunk))) instanceof LevelChunkTicks<T> ticks) {
				ticks.getAll().filter(tick -> cells.contains(tick.pos().asLong())).forEach(found::add);
			}
		}
		found.sort(ScheduledTick.DRAIN_ORDER);
	}

	private AABB space() {
		int lowX = Integer.MAX_VALUE, lowY = Integer.MAX_VALUE, lowZ = Integer.MAX_VALUE;
		int highX = Integer.MIN_VALUE, highY = Integer.MIN_VALUE, highZ = Integer.MIN_VALUE;
		for (int i = 0; i < order.size(); i++) {
			long pos = order.getLong(i);
			lowX = Math.min(lowX, BlockPos.getX(pos));
			lowY = Math.min(lowY, BlockPos.getY(pos));
			lowZ = Math.min(lowZ, BlockPos.getZ(pos));
			highX = Math.max(highX, BlockPos.getX(pos));
			highY = Math.max(highY, BlockPos.getY(pos));
			highZ = Math.max(highZ, BlockPos.getZ(pos));
		}
		return new AABB(lowX, lowY, lowZ, highX + 1, highY + 1, highZ + 1);
	}

	boolean isEmpty() {
		return cells.isEmpty();
	}

	/** Клетки, с которых снято. */
	LongSet cells() {
		return cells;
	}

	Placement place() {
		return place;
	}

	void soak(long there) {
		soaked.add(there);
	}

	/** Чанки двора, которые ему понадобятся, если клетка {@code zero} станет нулём конструкции. Номера — от этого нуля. */
	LongSet columns(Vec3i zero) {
		LongOpenHashSet columns = new LongOpenHashSet();
		cells.forEach(cell -> ServerConstruct.reach(columns, BlockPos.getX(cell) - zero.getX(), BlockPos.getZ(cell) - zero.getZ()));
		return columns;
	}

	/**
	 * Переезжает к новой конструкции. Не вышло — всё возвращается, откуда снято, а от конструкции не остаётся ничего.
	 *
	 * @param zero клетка, которая станет её нулём
	 */
	void settle(ServerConstructs constructs, ServerConstruct construct, Vec3i zero) {
		try {
			constructs.load(construct);
			put(Placement.shift(construct.zero.subtract(zero)));
		} catch (Throwable failed) {
			constructs.discard(construct);
			throw failed;
		}
	}

	/** Ставит всё на новое место. Не вышло — всё возвращается, откуда снято. */
	void put(Placement there) {
		ServerConstructs constructs = ServerConstructs.of(level);
		constructs.moving = true;
		try {
			move(there);
			remember(there);
		} catch (Throwable failed) {
			for (int i = 0; i < order.size(); i++) {
				level.setBlock(there.of(at(i)), Blocks.AIR.defaultBlockState(), SILENT);
			}
			soaked.clear();
			move(Placement.STAY);
			remember(Placement.STAY);
			throw failed;
		} finally {
			constructs.moving = false;
		}
	}

	/** Кто помнит эти блоки по координатам, отныне помнит их на новом месте. А кого сейчас нет, узнает, когда вернётся. */
	private void remember(Placement there) {
		for (int i = 0; i < places.size(); i++) {
			Recall.owned(level, BlockPos.of(there.of(places.getLong(i))), owners.getInt(i));
		}
		if (!places.isEmpty() || ashore(there)) {
			Recall.moved(level, pos -> moved(there, pos));
		}
		if (there != Placement.STAY) {
			ServerConstructs constructs = ServerConstructs.of(level);
			constructs.trail().moved(places, there);
			constructs.glue().moved(level, order, there);
			constructs.links().moved(cells, there);
		}
	}

	/** Стала ли конструкция блоками мира: тогда переехали все клетки её места, и пустые тоже. */
	private boolean ashore(Placement there) {
		return !isEmpty() && Yard.contains(at(0)) && !Yard.contains(there.of(at(0)));
	}

	/** Куда переехала эта клетка; {@code null} — она никуда не ехала. */
	private @Nullable BlockPos moved(Placement there, BlockPos pos) {
		boolean goes = ashore(there) ? Yard.contains(pos) && Yard.plot(pos.getX(), pos.getZ()) == Yard.plot(at(0).getX(), at(0).getZ()) : cells.contains(pos.asLong());
		return goes ? there.of(pos) : null;
	}

	/** То же для модов: новый адрес по прежнему. */
	private UnaryOperator<BlockPos> addresses(Placement there) {
		return pos -> {
			BlockPos to = moved(there, pos);
			return to == null ? pos : to;
		};
	}

	private void move(Placement there) {
		boolean aboard = !isEmpty() && Yard.contains(there.of(at(0)));
		for (int i = 0; i < order.size(); i++) {
			BlockPos pos = there.of(at(i));
			level.setBlock(pos, fit(states.get(i), there.turn(), aboard, soaked.contains(pos.asLong())), SILENT);
		}
		try (ProblemReporter.ScopedCollector problems = new ProblemReporter.ScopedCollector(LOG)) {
			for (Content content : contents) {
				BlockEntity entity = level.getBlockEntity(there.of(at(content.cell)));
				if (entity != null) {
					entity.loadCustomOnly(TagValueInput.create(problems.forChild(entity.problemPath()), level.registryAccess(), content.tag));
					entity.setComponents(content.components);
					entity.setChanged();
				}
			}
		}
		if (there != Placement.STAY) {
			for (Content content : contents) {
				if (level.getBlockEntity(there.of(at(content.cell))) instanceof Relocated one) {
					Faults.call(one, () -> one.relocated(addresses(there), there.turn()));
				}
			}
		}
		schedule(level.getBlockTicks(), blockTicks, there);
		schedule(level.getFluidTicks(), fluidTicks, there);
		for (BlockEventData event : events) {
			// поршень передаёт с собой, куда смотрит
			int side = event.block() instanceof PistonBaseBlock ? there.turn().rotate(Direction.from3DDataValue(event.paramB())).get3DDataValue() : event.paramB();
			level.blockEvent(there.of(event.pos()), event.block(), event.paramA(), side);
		}
		if (place != Placement.STAY) {
			Placement back = place.back();
			attached.replaceAll(entity -> Attached.move(level, entity, back));
		}
		if (there != Placement.STAY) {
			attached.replaceAll(entity -> Attached.move(level, entity, there));
		}
		place = there;
	}

	/** Каким блок станет на новом месте. */
	private static BlockState fit(BlockState state, Rotation turn, boolean aboard, boolean wet) {
		if (turn != Rotation.NONE) {
			state = state.rotate(turn);
		}
		if (state.getBlock() instanceof ShipPart part) {
			state = part.placed(state, aboard);
		}
		return wet && state.hasProperty(BlockStateProperties.WATERLOGGED) ? state.setValue(BlockStateProperties.WATERLOGGED, true) : state;
	}

	/** Говорит всем на обоих местах, что блоки ушли отсюда туда: и прежним соседям, и новым, и им самим. А сначала — модам: соседи могут спросить и их. */
	void announce() {
		UnaryOperator<BlockPos> moved = addresses(place);
		for (Entity entity : minding) {
			if (!entity.isRemoved()) {
				Relocated one = (Relocated) entity;
				Faults.call(one, () -> one.relocated(moved, place.turn()));
			}
		}
		ConstructEvents.RELOCATED.invoker().moved(level, moved);
		for (int i = 0; i < order.size(); i++) {
			BlockPos from = at(i);
			if (!edge(from)) {
				continue;
			}
			Block block = states.get(i).getBlock();
			level.updateNeighborsAt(from, block);
			level.getBlockState(from).updateNeighbourShapes(level, from, Block.UPDATE_ALL);
			BlockPos to = place.of(from);
			BlockState now = level.getBlockState(to);
			Block.updateOrDestroy(now, Block.updateFromNeighbourShapes(now, level, to), level, to, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
			level.neighborChanged(to, block, null);
			if (!Yard.contains(to)) {
				level.updateNeighborsAt(to, block);
				level.getBlockState(to).updateNeighbourShapes(level, to, Block.UPDATE_ALL);
			}
		}
	}

	private <T> void schedule(LevelTicks<T> ticks, List<ScheduledTick<T>> moving, Placement there) {
		for (ScheduledTick<T> tick : moving) {
			ticks.schedule(new ScheduledTick<>(tick.type(), there.of(tick.pos()), tick.triggerTick(), tick.priority(), level.nextSubTickCount()));
		}
	}

	private BlockPos at(int i) {
		return BlockPos.of(order.getLong(i));
	}

	/** Есть ли у клетки сосед, который не едет. */
	private boolean edge(BlockPos pos) {
		long key = pos.asLong();
		for (Direction side : SIDES) {
			if (!cells.contains(BlockPos.offset(key, side))) {
				return true;
			}
		}
		return false;
	}
}
