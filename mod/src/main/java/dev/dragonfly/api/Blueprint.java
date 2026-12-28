package dev.dragonfly.api;

import dev.dragonfly.construct.Templates;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * Чертёж: из каких блоков строить {@linkplain Construct#build конструкцию}. Места — от его середины, блока (0, 0, 0). Построить по одному можно
 * сколько угодно.
 *
 * <pre>{@code
 * Blueprint ball = new Blueprint();
 * for (BlockPos at : BlockPos.betweenClosed(-3, -3, -3, 3, 3, 3)) {
 * 	if (at.distSqr(BlockPos.ZERO) <= 10) {
 * 		ball.set(at, Blocks.MAGMA_BLOCK.defaultBlockState());
 * 	}
 * }
 * Construct meteor = Construct.build(level, ball, sky);
 * }</pre>
 */
public final class Blueprint {
	private record Cell(BlockState state, @Nullable CompoundTag contents) {
	}

	private final Long2ObjectLinkedOpenHashMap<Cell> cells = new Long2ObjectLinkedOpenHashMap<>();

	/**
	 * Постройка из файла {@code .nbt}, какие делает блок структуры; его нуль — середина её дна. Лежать файлу — в датапаке, в
	 * {@code data/мод/structure}, или в папке мира {@code generated}. Существ чертёж не берёт.
	 *
	 * @return {@code null} — такой нет
	 */
	public static @Nullable Blueprint load(ServerLevel level, Identifier structure) {
		return Templates.load(level, structure);
	}

	/** Ставит блок; воздух — убирает. */
	public Blueprint set(BlockPos at, BlockState state) {
		return set(at, state, null);
	}

	/**
	 * То же с содержимым.
	 *
	 * @param contents данные блок-сущности, как в команде {@code /setblock}: вещи в сундуке, надпись на табличке
	 * @throws IllegalArgumentException по высоте это дальше 2000 блоков от середины
	 */
	public Blueprint set(BlockPos at, BlockState state, @Nullable CompoundTag contents) {
		if (!BlockPos.of(at.asLong()).equals(at)) {
			throw new IllegalArgumentException("Слишком далеко от середины чертежа: " + at.toShortString());
		}
		if (state.isAir()) {
			cells.remove(at.asLong());
		} else {
			cells.put(at.asLong(), new Cell(state, contents == null ? null : contents.copy()));
		}
		return this;
	}

	/** Что там стоит; ничего — воздух. */
	public BlockState get(BlockPos at) {
		Cell cell = cells.get(at.asLong());
		return cell == null ? Blocks.AIR.defaultBlockState() : cell.state;
	}

	/** Данные блок-сущности там; {@code null} — их нет. */
	public @Nullable CompoundTag contents(BlockPos at) {
		Cell cell = cells.get(at.asLong());
		return cell == null || cell.contents == null ? null : cell.contents.copy();
	}

	public void forEachBlock(BiConsumer<BlockPos, BlockState> each) {
		cells.long2ObjectEntrySet().forEach(cell -> each.accept(BlockPos.of(cell.getLongKey()), cell.getValue().state));
	}

	/** Сколько в нём блоков. */
	public int size() {
		return cells.size();
	}
}
