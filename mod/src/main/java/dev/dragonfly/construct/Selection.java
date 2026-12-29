package dev.dragonfly.construct;

import dev.dragonfly.DragonFly;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.block.BlockTraits;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * Что поедет, если ударить по этому блоку: всё, что с ним связано гранью или ребром, кроме земли. Растёт понемногу, поэтому у игрока
 * предпросмотр большого корабля не задерживает кадр.
 *
 * <p>Хрупкое, то есть то, чему нужна опора, — фонарь, дверь, ковёр, бамбук — ни с чем само не связано. Оно едет, если уезжает его
 * опора: фонарь на палубе — с кораблём, а фонарь на земле у борта остаётся, где стоял.
 */
public final class Selection {
	/** Земля, камень, руды: на них постройка стоит, но с собой их не берёт. */
	public static final TagKey<Block> GROUND = TagKey.create(Registries.BLOCK, DragonFly.id("ground"));

	private final LevelReader level;
	/** Больше не искать. */
	private final int most;
	/** Этих не брать, и связь через них не идёт. */
	private final Predicate<BlockPos> except;
	private final LongOpenHashSet blocks = new LongOpenHashSet();
	/** Хрупкое рядом с ними. Поедет ли оно, видно, только когда найдено всё прочное. */
	private final LongOpenHashSet frail = new LongOpenHashSet();
	private final LongArrayFIFOQueue edge = new LongArrayFIFOQueue();
	private boolean settled;

	public Selection(LevelReader level, BlockPos start, int most) {
		this(level, start, most, pos -> false);
	}

	/** @param except каких не брать; связь через них не идёт */
	Selection(LevelReader level, BlockPos start, int most, Predicate<BlockPos> except) {
		this.level = level;
		this.most = most;
		this.except = except;
		take(start.asLong(), new BlockPos.MutableBlockPos());
		if (!frail.isEmpty()) {
			// ударили по двери — речь обо всём доме, даже если сама она останется
			edge.enqueue(start.asLong());
		}
	}

	/** Есть ли блоку куда ехать: он не воздух, не жидкость и не коренная порода. */
	public static boolean movable(BlockGetter level, BlockPos pos) {
		return movable(level.getBlockState(pos), level, pos);
	}

	private static boolean movable(BlockState state, BlockGetter level, BlockPos pos) {
		return firm(state) && state.getDestroySpeed(level, pos) >= 0;
	}

	/** Держится ли постройка за этот блок. Факелы и трава сами ничего не держат: их увезёт то, на чём они растут. */
	private static boolean holds(BlockGetter level, BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		if (state.isAir() || state.is(GROUND) || state.hasProperty(LeavesBlock.PERSISTENT) && !state.getValue(LeavesBlock.PERSISTENT)) {
			return false;
		}
		BlockTraits traits = BlockTraits.of(Block.getId(state));
		return (traits.binds() || traits.dynamic() || !traits.shape().isEmpty()) && movable(level, pos);
	}

	private void take(long at, BlockPos.MutableBlockPos pos) {
		if (blocks.contains(at) || frail.contains(at) || !holds(level, pos.set(at)) || except.test(pos)) {
			return;
		}
		if (frail(level, pos)) {
			frail.add(at);
		} else {
			blocks.add(at);
			edge.enqueue(at);
		}
	}

	/** Прочное кончилось. Из хрупкого едет то, что без него не устоит, — а за ним может найтись и ещё что-нибудь. */
	private void settle() {
		LongOpenHashSet falls = new LongOpenHashSet(frail);
		blocks.addAll(frail);
		stand(level, blocks, falls);
		frail.removeAll(falls);
		falls.forEach(edge::enqueue);
		settled = falls.isEmpty();
	}

	/** Ищет дальше, пока не посмотрит соседей у стольких блоков. */
	public void grow(int budget) {
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int i = 0; i < budget && !done(); i++) {
			if (edge.isEmpty()) {
				settle();
				continue;
			}
			long at = edge.dequeueLong();
			for (int x = -1; x <= 1; x++) {
				for (int y = -1; y <= 1; y++) {
					for (int z = -1; z <= 1; z++) {
						// через угол не держится ничего
						if (x * y * z == 0) {
							take(BlockPos.offset(at, x, y, z), pos);
						}
					}
				}
			}
		}
	}

	/** Найдено всё — или больше, чем можно. */
	public boolean done() {
		return edge.isEmpty() && settled || tooMany();
	}

	public boolean tooMany() {
		return blocks.size() > most;
	}

	/** Найденное. Набор тот же, что растёт дальше. */
	public LongOpenHashSet blocks() {
		return blocks;
	}

	// хрупкое

	/** Нужна ли этому блоку опора: устоит ли он там, где нет вообще ничего. */
	private static boolean frail(LevelReader level, BlockPos pos) {
		return !level.getBlockState(pos).canSurvive(new Without(level, cell -> true), pos);
	}

	/**
	 * Оставляет в наборе только то, что с ним и держится. Фонарь на земле, трава, дверь дома без пола стоят на том, что никуда не едет:
	 * в пути опоры у них не будет, а здесь они простоят и одни.
	 */
	public static void leave(LevelReader level, LongOpenHashSet blocks) {
		LongOpenHashSet frail = new LongOpenHashSet();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		blocks.forEach(at -> {
			if (frail(level, pos.set(at))) {
				frail.add(at);
			}
		});
		stand(level, blocks, frail);
	}

	/** Кто из хрупких устоит, когда этих блоков не станет, уходит из обоих наборов. */
	private static void stand(LevelReader level, LongOpenHashSet blocks, LongOpenHashSet frail) {
		Without rest = new Without(level, blocks::contains);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		boolean more = true;
		while (more) {
			// верхняя половина двери стоит на нижней, поэтому одного прохода мало
			more = frail.removeIf(at -> level.getBlockState(pos.set(at)).canSurvive(rest, pos) && blocks.remove(at));
		}
	}

	// коробки

	/**
	 * Добавляет блоки коробки, которым есть куда ехать.
	 *
	 * @param most больше набирать нельзя
	 * @throws AssemblyException коробка загружена не вся, или блоков набралось слишком много
	 */
	public static void box(Level level, Patch box, int most, LongOpenHashSet into) throws AssemblyException {
		if (!loaded(level, box)) {
			throw Assembly.refusal("not_loaded");
		}
		boolean all = each(level, box, Selection::firm, (state, pos) -> {
			if (movable(state, level, pos)) {
				into.add(pos.asLong());
			}
			return into.size() <= most;
		});
		if (!all) {
			throw Assembly.refusal("too_many_inside", most);
		}
	}

	/**
	 * Всё, что склеено с этим блоком, и он сам.
	 *
	 * @param glue области, среди которых искать
	 * @throws AssemblyException как у {@link #box}, а ещё — если клея рядом нет
	 */
	public static LongOpenHashSet glued(Level level, Collection<Patch> glue, BlockPos pos, int most) throws AssemblyException {
		List<Patch> held = Glue.around(level, glue, pos);
		if (held.isEmpty()) {
			throw Assembly.refusal("no_glue");
		}
		LongOpenHashSet blocks = new LongOpenHashSet();
		blocks.add(pos.asLong());
		for (Patch patch : held) {
			box(level, patch, most, blocks);
		}
		return blocks;
	}

	/** Есть ли в коробке что везти. Не загружена — значит, может быть. */
	static boolean any(Level level, Patch box) {
		return !loaded(level, box) || !each(level, box, Selection::firm, (state, pos) -> !movable(state, level, pos));
	}

	/** Находит в коробке все блоки этого вида. */
	public static void find(Level level, Patch box, Block block, Consumer<BlockPos> found) {
		each(level, box, state -> state.is(block), (state, pos) -> {
			found.accept(pos.immutable());
			return true;
		});
	}

	/** Загружено ли всё, где у коробки могут быть блоки. Во дворе всё, что нужно конструкции, загружено всегда, а остальное пусто. */
	private static boolean loaded(Level level, Patch box) {
		for (int x = box.low().getX() >> 4; x <= box.high().getX() >> 4; x++) {
			for (int z = box.low().getZ() >> 4; z <= box.high().getZ() >> 4; z++) {
				if (!Yard.containsChunk(x) && level.getChunkSource().getChunkNow(x, z) == null) {
					return false;
				}
			}
		}
		return true;
	}

	private static boolean firm(BlockState state) {
		return !state.isAir() && !state.liquid();
	}

	/** Блок коробки. */
	private interface Next {
		/** @return нужны ли ещё */
		boolean take(BlockState state, BlockPos pos);
	}

	/**
	 * Перебирает загруженные блоки коробки, у которых подходящее состояние. Секции, где таких состояний нет, пропускает целиком, поэтому
	 * большая коробка почти ничего не стоит.
	 *
	 * @return до конца ли дошёл
	 */
	private static boolean each(Level level, Patch box, Predicate<BlockState> wanted, Next next) {
		BlockPos low = box.low(), high = box.high();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int bottom = Math.max(low.getY(), level.getMinY()), top = Math.min(high.getY(), level.getMaxY());
		for (int chunkX = low.getX() >> 4; chunkX <= high.getX() >> 4; chunkX++) {
			for (int chunkZ = low.getZ() >> 4; chunkZ <= high.getZ() >> 4; chunkZ++) {
				LevelChunk chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
				for (int floor = bottom >> 4; chunk != null && floor <= top >> 4; floor++) {
					LevelChunkSection section = chunk.getSection(level.getSectionIndexFromSectionY(floor));
					if (section.hasOnlyAir() || !section.maybeHas(wanted)) {
						continue;
					}
					for (int y = Math.max(bottom, floor << 4); y <= Math.min(top, (floor << 4) + 15); y++) {
						for (int z = Math.max(low.getZ(), chunkZ << 4); z <= Math.min(high.getZ(), (chunkZ << 4) + 15); z++) {
							for (int x = Math.max(low.getX(), chunkX << 4); x <= Math.min(high.getX(), (chunkX << 4) + 15); x++) {
								BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
								if (wanted.test(state) && !next.take(state, pos.set(x, y, z))) {
									return false;
								}
							}
						}
					}
				}
			}
		}
		return true;
	}
}
