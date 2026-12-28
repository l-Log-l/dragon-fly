package dev.dragonfly.block;

import dev.dragonfly.engine.protocol.Boxes;
import dev.dragonfly.engine.protocol.CellShapes;
import dev.dragonfly.engine.protocol.Orders;
import dev.dragonfly.engine.protocol.States;
import it.unimi.dsi.fastutil.ints.Int2IntLinkedOpenHashMap;
import java.util.Arrays;
import java.util.BitSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.BitStorage;
import net.minecraft.util.Mth;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.GlobalPalette;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;

/**
 * Книга блоков одного мира движка: помнит, о каких состояниях он уже знает, и читает для него секции чанков.
 *
 * <p>Секция уходит так, как её хранит игра, — палитрой и упакованными номерами, без перебора 4096 блоков.
 */
public final class BlockBook {
	private static final int[] DIRECT = {};

	private final BlockGetter level;
	private final Orders orders;
	private final BitSet told = new BitSet();
	/** Есть ли в последней прочитанной секции блоки, форма которых меняется сама по себе: поршень на ходу, шалкер. */
	private boolean restless;

	public BlockBook(Level level, Orders orders) {
		// в Незере лава течёт втрое быстрее, как и в самой игре
		this(level, level.environmentAttributes().getDimensionValue(EnvironmentAttributes.FAST_LAVA), orders);
	}

	/** Блоки не из мира: на островке в настройках они свои. */
	public BlockBook(BlockGetter blocks, boolean fastLava, Orders orders) {
		level = blocks;
		this.orders = orders;
		Fluids.tell(orders, fastLava);
	}

	private int know(int id) {
		if (!told.get(id)) {
			told.set(id);
			BlockTraits.of(id).tell(orders, id);
		}
		return id;
	}

	/** Рассказывает обо всех известных состояниях заново: их свойства сменились. */
	public void retell() {
		told.stream().forEach(id -> BlockTraits.of(id).tell(orders, id));
	}

	/** Секция, где блоков не осталось. */
	public States air() {
		return States.single(know(Block.getId(Blocks.AIR.defaultBlockState())));
	}

	/** Состояния секции; незнакомые движку описывает ему сразу же. */
	public States states(LevelChunkSection section) {
		PalettedContainer.Data<BlockState> data = section.getStates().data;
		BitStorage storage = data.storage();
		Palette<BlockState> palette = data.palette();
		if (palette instanceof GlobalPalette) {
			storage.getAll(this::know);
			return new States(storage.getBits(), DIRECT, storage.getRaw());
		}
		int[] ids = new int[palette.getSize()];
		for (int i = 0; i < ids.length; i++) {
			ids[i] = know(Block.getId(palette.valueFor(i)));
		}
		return storage.getBits() == 0 ? States.single(ids[0]) : new States(storage.getBits(), ids, storage.getRaw());
	}

	/** То же, но блоки просто перечислены: 4096 состояний в порядке {@code y << 8 | z << 4 | x}. */
	public States states(BlockState[] cells) {
		Int2IntLinkedOpenHashMap palette = new Int2IntLinkedOpenHashMap();
		int[] places = new int[cells.length];
		for (int i = 0; i < cells.length; i++) {
			places[i] = palette.computeIfAbsent(know(Block.getId(cells[i])), id -> palette.size());
		}
		int[] ids = palette.keySet().toIntArray();
		if (ids.length == 1) {
			return States.single(ids[0]);
		}
		int bits = Math.max(Mth.ceillog2(ids.length), 4);
		return new States(bits, ids, new SimpleBitStorage(bits, cells.length, places).getRaw());
	}

	/** Формы, которые зависят от места: их спрашивают у самих блоков, вместе с блок-сущностью. */
	public CellShapes shapes(LevelChunkSection section, States states, SectionPos at) {
		restless = false;
		if (!dynamic(section, states)) {
			return CellShapes.NONE;
		}
		short[] cells = new short[4096];
		Boxes[] shapes = new Boxes[4096];
		int count = 0;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int cell = 0; cell < 4096; cell++) {
			BlockState state = section.getBlockState(cell & 15, cell >> 8, cell >> 4 & 15);
			if (state.getBlock().hasDynamicShape()) {
				restless |= state.hasBlockEntity();
				pos.set(at.minBlockX() + (cell & 15), at.minBlockY() + (cell >> 8), at.minBlockZ() + (cell >> 4 & 15));
				cells[count] = (short) cell;
				shapes[count++] = BlockTraits.boxes(BlockTraits.shape(state, level, pos));
			}
		}
		return new CellShapes(Arrays.copyOf(cells, count), Arrays.copyOf(shapes, count));
	}

	private static boolean dynamic(LevelChunkSection section, States states) {
		if (states.palette().length == 0) {
			return section.maybeHas(state -> state.getBlock().hasDynamicShape());
		}
		for (int id : states.palette()) {
			if (BlockTraits.of(id).dynamic()) {
				return true;
			}
		}
		return false;
	}

	/** Меняется ли форма блоков последней прочитанной секции сама по себе. */
	public boolean restless() {
		return restless;
	}
}
