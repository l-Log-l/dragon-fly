package dev.dragonfly.construct;

import dev.dragonfly.DragonFly;
import dev.dragonfly.block.Fluids;
import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ByteMaps;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.LiquidBlockContainer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Прилив: вода дошла до блока конструкции или ушла от него. Сама игра этого не заметит — у натёкшей в трюм воды блоков нет, а море
 * осталось, где было: это корабль в него погрузился. Поэтому блокам говорят здесь, а дальше решают её же правила: факел смывает, костёр
 * гаснет, лава застывает, сухой бетон схватывается, наблюдатель даёт сигнал.
 */
final class Tide {
	/** Кому важно, что рядом вода, хотя самого его она не смоет. */
	private static final TagKey<Block> FEELS = TagKey.create(Registries.BLOCK, DragonFly.id("feels_water"));
	/** Раз в столько тиков осматривают одну конструкцию, и столько блоков за раз: остальные подождут. */
	private static final int AGAIN = 4, MOST = 4096;
	/** Вода дошла до клетки, если поднялась в ней на столько, блоков, — как самый мелкий поток у игры, — и ушла, если осталось столько. */
	private static final double CAME = 1 / 9.0, GONE = 1 / 64.0;
	/** Больше клеток лавы за раз не искрит: очень большой корабль займётся чуть позже. */
	private static final int SPARKS = 512;
	/** Лава поджигает то, что не дальше стольких клеток в стороне от неё и над ней. */
	private static final int LEAP = 3;
	private static final int RECURSION = 512;
	private static final Direction[] SIDES = Direction.values();

	private final ServerConstruct construct;
	private final ServerLevel level;
	/** Блоки, которым не всё равно, по секциям двора; у каждого — с каких сторон к нему подступила вода, по биту на сторону. */
	private final Long2ObjectLinkedOpenHashMap<Long2ByteOpenHashMap> blocks = new Long2ObjectLinkedOpenHashMap<>();
	/** Секции двора, где блоки сменились. */
	private final LongOpenHashSet changed = new LongOpenHashSet();
	/** Какая жидкость рядом: любая и такая, от которой летят искры. */
	private static final int WET = 1, HOT = 2;
	/** Какая была рядом в прошлый раз. */
	private boolean wet, hot;

	Tide(ServerConstruct construct) {
		this.construct = construct;
		level = construct.level();
	}

	/** В этой секции двора сменился блок. */
	void changed(long section) {
		changed.add(section);
	}

	void tick() {
		if ((level.getGameTime() + construct.id) % AGAIN != 0 || !construct.live()) {
			return;
		}
		Waters.drain(construct);
		boolean lately = wet;
		int around = look();
		wet = around != 0;
		hot = (around & HOT) != 0;
		if (!wet && !lately) {
			return;
		}
		if (!changed.isEmpty()) {
			long[] sections = changed.toLongArray();
			changed.clear();
			for (long section : sections) {
				find(section, lately);
			}
		}
		for (int i = blocks.size(), left = MOST; i > 0 && left > 0; i--) {
			Long2ByteOpenHashMap here = blocks.getAndMoveToLast(blocks.firstLongKey());
			left -= here.size();
			for (Long2ByteMap.Entry entry : Long2ByteMaps.fastIterable(here)) {
				entry.setValue(visit(BlockPos.of(entry.getLongKey()), entry.getByteValue()));
			}
		}
		if (hot) {
			smoulder();
		}
	}

	/** Может ли её сейчас коснуться какая-нибудь жидкость. */
	boolean near() {
		return look() != 0;
	}

	/** Какая жидкость рядом: натёкшая в неё саму, чужая — она стоит в трюме или в бассейне другой — и та, что в секциях мира вокруг. */
	private int look() {
		AABB bounds = construct.bounds();
		boolean wet = false, hot = false;
		for (Construct near : Constructs.of(level).near(bounds)) {
			wet |= near == construct ? near.rooms().wet() : near.wet();
			for (Rooms.Fill fill : near.rooms().fills()) {
				hot |= fill.fluid().defaultFluidState().isRandomlyTicking();
			}
		}
		int lowY = Math.max(Mth.floor(bounds.minY) >> 4, level.getMinSectionY()), highY = Math.min(Mth.floor(bounds.maxY) >> 4, level.getMaxSectionY());
		for (int x = Mth.floor(bounds.minX) >> 4; x <= Mth.floor(bounds.maxX) >> 4; x++) {
			for (int z = Mth.floor(bounds.minZ) >> 4; z <= Mth.floor(bounds.maxZ) >> 4; z++) {
				LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
				for (int y = lowY; chunk != null && y <= highY; y++) {
					LevelChunkSection section = chunk.getSection(chunk.getSectionIndexFromSectionY(y));
					hot |= section.isRandomlyTickingFluids();
					wet = wet || hot || section.maybeHas(state -> !state.getFluidState().isEmpty());
				}
			}
		}
		return (wet || hot ? WET : 0) | (hot ? HOT : 0);
	}

	// кому не всё равно

	private static boolean cares(BlockState state) {
		return !state.isAir() && (feels(state) || washes(state) || burns(state));
	}

	/** Замечает воду рядом с собой; жидкость — тоже: лава стынет, а вода снова течёт туда, откуда натёкшая ушла. */
	private static boolean feels(BlockState state) {
		return state.liquid() || state.is(FEELS);
	}

	/** Смоет ли его водой. */
	private static boolean washes(BlockState state) {
		return !state.liquid() && !(state.getBlock() instanceof LiquidBlockContainer) && FlowingFluid.canHoldAnyFluid(state);
	}

	/** Горит, а под водой гаснет: костёр, свеча. */
	private static boolean burns(BlockState state) {
		return state.getBlock() instanceof LiquidBlockContainer && state.getValueOrElse(BlockStateProperties.LIT, false);
	}

	/**
	 * Ищет таких в секции заново. О прежних помнит, где у них была вода, а новые видят её там, где она есть сейчас.
	 *
	 * @param lately была ли вода и в прошлый раз; если нет, она пришла при них, и заметить это они должны
	 */
	private void find(long at, boolean lately) {
		Long2ByteOpenHashMap before = blocks.remove(at);
		LevelChunk chunk = construct.chunk(SectionPos.x(at), SectionPos.z(at));
		int index = level.getSectionIndexFromSectionY(SectionPos.y(at));
		LevelChunkSection section = chunk == null || index < 0 || index >= level.getSectionsCount() ? null : chunk.getSection(index);
		if (section == null || section.hasOnlyAir() || !section.maybeHas(Tide::cares)) {
			return;
		}
		Long2ByteOpenHashMap now = new Long2ByteOpenHashMap();
		SectionPos corner = SectionPos.of(at);
		for (int i = 0; i < 4096; i++) {
			BlockState state = section.getBlockState(i & 15, i >> 8, i >> 4 & 15);
			if (cares(state)) {
				BlockPos pos = new BlockPos(corner.minBlockX() + (i & 15), corner.minBlockY() + (i >> 8), corner.minBlockZ() + (i >> 4 & 15));
				long key = pos.asLong();
				now.put(key, before != null && before.containsKey(key) ? before.get(key) : lately && feels(state) ? around(pos, 0) : 0);
			}
		}
		blocks.put(at, now);
	}

	/** С каких сторон к блоку подступила вода. {@code was} — с каких была: ушла она или нет, судят строже. */
	private byte around(BlockPos pos, int was) {
		int now = 0;
		for (Direction side : SIDES) {
			int bit = 1 << side.ordinal();
			if (Depths.lent(construct, pos.relative(side), (was & bit) != 0 ? GONE : CAME) != null) {
				now |= bit;
			}
		}
		return (byte) now;
	}

	// что с ними будет

	/** @return с каких сторон у него теперь вода */
	private byte visit(BlockPos pos, byte was) {
		BlockState state = level.getBlockState(pos);
		if (!cares(state)) {
			return 0;
		}
		FluidState over = state.liquid() || washes(state) || burns(state) ? Depths.over(construct, pos, CAME) : null;
		if (over != null && drown(pos, state, over) || !feels(state)) {
			return 0;
		}
		byte now = around(pos, was);
		for (Direction side : SIDES) {
			if (((now ^ was) & 1 << side.ordinal()) != 0 && level.getBlockState(pos) == state) {
				BlockPos next = pos.relative(side);
				BlockState there = level.getBlockState(next);
				level.neighborShapeChanged(side, pos, next, there, Block.UPDATE_ALL, RECURSION);
				level.neighborChanged(pos, there.getBlock(), null);
			}
		}
		return now;
	}

	/** Жидкость накрыла блок. {@code true} — его больше нет. */
	private boolean drown(BlockPos pos, BlockState state, FluidState over) {
		if (state.liquid()) {
			return meet(pos, state.getFluidState(), over);
		}
		if (state.getBlock() instanceof LiquidBlockContainer box) {
			Fluid still = Fluids.source(over.getType());
			if (box.canPlaceLiquid(null, level, pos, state, still) && box.placeLiquid(level, pos, state, still.defaultFluidState())) {
				// погас он, как под любой водой, но своей воды у него от этого не появилось
				level.setBlock(pos, Bilge.bare(level.getBlockState(pos)), Block.UPDATE_ALL);
			}
			return false;
		}
		if (over.getType() instanceof FlowingFluid flowing) {
			flowing.beforeDestroyingBlock(level, pos, state);
		} else {
			Block.dropResources(state, level, pos, state.hasBlockEntity() ? level.getBlockEntity(pos) : null);
		}
		level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
		return true;
	}

	/** Жидкость накрыла другую, свою у корабля: бассейн в трюме, пролитую лаву. */
	private boolean meet(BlockPos pos, FluidState own, FluidState over) {
		if (own.getType().isSame(over.getType())) {
			if (construct.room(pos) < 0) {
				return false; // бассейн под водой остаётся бассейном
			}
			// а в трюме это теперь одна вода
			level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
			if (own.isSource()) {
				ServerConstructs.of(level).pour(pos, own.getType(), 1);
			}
			return true;
		}
		boolean lava = own.is(FluidTags.LAVA);
		if (lava ? !over.is(FluidTags.WATER) : !over.is(FluidTags.LAVA) || !own.is(FluidTags.WATER)) {
			return false;
		}
		level.setBlockAndUpdate(pos, (!lava ? Blocks.STONE : own.isSource() ? Blocks.OBSIDIAN : Blocks.COBBLESTONE).defaultBlockState());
		level.levelEvent(LevelEvent.LAVA_FIZZ, pos, 0);
		return true;
	}

	/**
	 * Лава, в которой корабль стоит или которая в него натекла, поджигает его, как любую постройку рядом: так же часто и по тем же правилам.
	 * В мире она искрит из случайных клеток секций, а здесь — из клеток двора, где эта лава сейчас стоит.
	 */
	private void smoulder() {
		AABB box = construct.box();
		RandomSource random = level.getRandom();
		// корабль мог лечь на борт, и верх у него теперь где угодно
		int sizeX = (int) box.getXsize() + 2 * LEAP, sizeY = (int) box.getYsize() + 2 * LEAP, sizeZ = (int) box.getZsize() + 2 * LEAP;
		double tries = Math.min((double) sizeX * sizeY * sizeZ * level.getGameRules().get(GameRules.RANDOM_TICK_SPEED) * AGAIN / 4096, SPARKS);
		for (; tries > 0 && random.nextDouble() < tries; tries--) {
			BlockPos pos = construct.zero.offset((int) box.minX - LEAP + random.nextInt(sizeX), (int) box.minY - LEAP + random.nextInt(sizeY), (int) box.minZ - LEAP + random.nextInt(sizeZ));
			FluidState fluid = Depths.lent(construct, pos, CAME);
			if (fluid != null && fluid.is(FluidTags.LAVA)) {
				Blaze.spark(level, construct, construct.toWorld(Vec3.atCenterOf(pos)), random);
			} else if (fluid != null && fluid.isRandomlyTicking()) {
				Fluids.source(fluid.getType()).defaultFluidState().randomTick(level, pos, random);
			}
		}
	}
}
