package dev.dragonfly.client.light;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.dragonfly.construct.Rooms;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.lighting.ChunkSkyLightSources;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Наш счёт света против светового движка самой игры: на одних и тех же блоках они обязаны сойтись в каждой клетке. */
class SpreadTest {
	private static final int LOW = -64, HEIGHT = 128;

	@BeforeAll
	static void start() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	/** Случайная постройка, которую видят оба. */
	private static final class Build implements LightChunkGetter, BlockGetter {
		private final Map<Long, BlockState> blocks = new TreeMap<>();
		private final Long2ObjectOpenHashMap<Column> columns = new Long2ObjectOpenHashMap<>();
		private final LevelLightEngine light = new LevelLightEngine(this, true, true);

		private final class Column implements LightChunk {
			private final ChunkPos pos;
			private final ChunkSkyLightSources sources = new ChunkSkyLightSources(Build.this);

			private Column(ChunkPos pos) {
				this.pos = pos;
			}

			@Override
			public void findBlockLightSources(BiConsumer<BlockPos, BlockState> each) {
				blocks.forEach((at, state) -> {
					if (state.getLightEmission() > 0 && new ChunkPos(BlockPos.of(at)).equals(pos)) {
						each.accept(BlockPos.of(at), state);
					}
				});
			}

			@Override
			public ChunkSkyLightSources getSkyLightSources() {
				return sources;
			}

			@Override
			public BlockEntity getBlockEntity(BlockPos pos) {
				return null;
			}

			/** Как у чанка игры: годятся и местные координаты, и мировые. */
			@Override
			public BlockState getBlockState(BlockPos at) {
				return Build.this.getBlockState(pos.getBlockAt(at.getX() & 15, at.getY(), at.getZ() & 15));
			}

			@Override
			public FluidState getFluidState(BlockPos pos) {
				return getBlockState(pos).getFluidState();
			}

			@Override
			public int getHeight() {
				return HEIGHT;
			}

			@Override
			public int getMinY() {
				return LOW;
			}
		}

		private void put(int x, int y, int z, BlockState state) {
			blocks.put(BlockPos.asLong(x, y, z), state);
		}

		/** Зажигает свет игры. */
		private void shine() {
			for (int x = -3; x <= 4; x++) {
				for (int z = -3; z <= 4; z++) {
					columns.put(ChunkPos.asLong(x, z), new Column(new ChunkPos(x, z)));
				}
			}
			blocks.keySet().forEach(at -> {
				Column column = columns.get(new ChunkPos(BlockPos.of(at)).toLong());
				column.sources.update(column, BlockPos.getX(at) & 15, BlockPos.getY(at), BlockPos.getZ(at) & 15);
				light.updateSectionStatus(SectionPos.of(BlockPos.of(at)), false);
			});
			columns.values().forEach(column -> light.setLightEnabled(column.pos, true));
			columns.values().forEach(column -> light.propagateLightSources(column.pos));
			while (light.hasLightWork()) {
				light.runLightUpdates();
			}
		}

		private ShipLight ours(Direction up) {
			Map<Long, PalettedContainer<BlockState>> sections = new TreeMap<>();
			blocks.forEach((at, state) -> sections.computeIfAbsent(SectionPos.blockToSection(at),
							key -> new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY)))
					.set(BlockPos.getX(at) & 15, BlockPos.getY(at) & 15, BlockPos.getZ(at) & 15, state));
			List<Spread.Blocks> parts = new ArrayList<>();
			sections.forEach((at, states) -> parts.add(new Spread.Blocks(SectionPos.of(at), states)));
			return Spread.of(parts, Long2ObjectMaps.emptyMap(), up);
		}

		@Override
		public LightChunk getChunkForLighting(int x, int z) {
			return columns.get(ChunkPos.asLong(x, z));
		}

		@Override
		public BlockGetter getLevel() {
			return this;
		}

		@Override
		public BlockEntity getBlockEntity(BlockPos pos) {
			return null;
		}

		@Override
		public BlockState getBlockState(BlockPos pos) {
			return blocks.getOrDefault(pos.asLong(), Blocks.AIR.defaultBlockState());
		}

		@Override
		public FluidState getFluidState(BlockPos pos) {
			return getBlockState(pos).getFluidState();
		}

		@Override
		public int getHeight() {
			return HEIGHT;
		}

		@Override
		public int getMinY() {
			return LOW;
		}
	}

	private static BlockState any(Random random) {
		return Block.BLOCK_STATE_REGISTRY.byId(random.nextInt(Block.BLOCK_STATE_REGISTRY.size()));
	}

	/** Коробка из стен и того, что в ней стоит; часть стен — любые блоки. */
	private static Build random(Random random) {
		Build build = new Build();
		int sizeX = 4 + random.nextInt(18), sizeY = 3 + random.nextInt(12), sizeZ = 4 + random.nextInt(18);
		double holes = random.nextDouble() * 0.2, odd = random.nextDouble(), full = random.nextDouble() * 0.5;
		for (int x = 0; x < sizeX; x++) {
			for (int y = 0; y < sizeY; y++) {
				for (int z = 0; z < sizeZ; z++) {
					boolean wall = x == 0 || y == 0 || z == 0 || x == sizeX - 1 || y == sizeY - 1 || z == sizeZ - 1;
					if (random.nextDouble() < (wall ? 1 - holes : full)) {
						build.put(x + 3, y - 5, z + 2, random.nextDouble() < odd ? any(random) : Blocks.STONE.defaultBlockState());
					}
				}
			}
		}
		return build;
	}

	@Test
	void sameAsTheGame() {
		int dim = 0;
		for (int seed = 0; seed < 60; seed++) {
			Build build = random(new Random(seed));
			build.shine();
			ShipLight ours = build.ours(Direction.UP);
			for (int x = ours.lowX << 4; x < ours.lowX + ours.sizeX << 4; x++) {
				for (int y = ours.lowY << 4; y < ours.lowY + ours.sizeY << 4; y++) {
					for (int z = ours.lowZ << 4; z < ours.lowZ + ours.sizeZ << 4; z++) {
						BlockPos at = new BlockPos(x, y, z);
						int lamp = build.light.getLayerListener(LightLayer.BLOCK).getLightValue(at), sky = build.light.getLayerListener(LightLayer.SKY).getLightValue(at);
						assertEquals(lamp, ours.cell(x, y, z, ShipLight.LAMP) >> 4, () -> "лампы в " + at + ": " + build.getBlockState(at));
						assertEquals(sky, ours.cell(x, y, z, ShipLight.SKY) >> 4, () -> "небо в " + at + ": " + build.getBlockState(at));
						dim += lamp > 0 && lamp < 15 || sky > 0 && sky < 15 ? 1 : 0;
					}
				}
			}
		}
		assertTrue(dim > 100_000, "полутёмных клеток всего " + dim);
	}

	/** Перевёрнутая конструкция затеняется так же, как если бы её блоки перевернули. */
	@Test
	void upIsAnySide() {
		Random random = new Random(7);
		for (Direction up : Direction.values()) {
			Build build = new Build(), turned = new Build();
			for (int i = 0; i < 700; i++) {
				int x = random.nextInt(12), y = random.nextInt(8), z = random.nextInt(12);
				build.put(x, y, z, Blocks.STONE.defaultBlockState());
				BlockPos at = turn(up, x, y, z);
				turned.put(at.getX(), at.getY(), at.getZ(), Blocks.STONE.defaultBlockState());
			}
			ShipLight straight = build.ours(Direction.UP), its = turned.ours(up);
			assertEquals(up == Direction.UP, its.upright);
			for (int x = -8; x < 20; x++) {
				for (int y = -8; y < 16; y++) {
					for (int z = -8; z < 20; z++) {
						BlockPos at = turn(up, x, y, z);
						assertEquals(straight.cell(x, y, z, ShipLight.SKY), its.cell(at.getX(), at.getY(), at.getZ(), ShipLight.SKY), up + ": " + at);
						assertEquals(straight.cell(x, y, z, ShipLight.OPEN), its.cell(at.getX(), at.getY(), at.getZ(), ShipLight.OPEN), up + ": " + at);
					}
				}
			}
		}
	}

	/** Точка (x, y, z), если верх станет стороной {@code up}. */
	private static BlockPos turn(Direction up, int x, int y, int z) {
		return switch (up) {
			case UP -> new BlockPos(x, y, z);
			case DOWN -> new BlockPos(x, -y, z);
			case EAST -> new BlockPos(y, x, z);
			case WEST -> new BlockPos(-y, x, z);
			case SOUTH -> new BlockPos(x, z, y);
			case NORTH -> new BlockPos(x, z, -y);
		};
	}

	/**
	 * Внутри корпуса моря не видно: сухи и пустые клетки, и стекло, и отсек в секции, где блоков нет. Целый блок остаётся стеной. А над
	 * полом, хоть бы и через границу секций, не видно и того, что выросло бы сквозь него.
	 */
	@Test
	void insideOfHullIsDry() {
		PalettedContainer<BlockState> states = new PalettedContainer<>(Blocks.AIR.defaultBlockState(), Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
		states.set(1, 2, 3, Blocks.STONE.defaultBlockState());
		states.set(2, 2, 3, Blocks.GLASS.defaultBlockState());
		char[] low = new char[Rooms.CELLS], high = new char[Rooms.CELLS];
		low[2 << 8 | 3 << 4 | 1] = low[2 << 8 | 3 << 4 | 2] = Rooms.WALL + 2;
		low[2 << 8 | 3 << 4 | 3] = high[5] = 2;
		low[15 << 8 | 7] = Rooms.WALL + 2;
		char[] above = new char[Rooms.CELLS];
		above[7] = above[1 << 8 | 7] = 2;
		Long2ObjectOpenHashMap<char[]> hull = new Long2ObjectOpenHashMap<>();
		hull.put(SectionPos.asLong(0, 0, 0), low);
		hull.put(SectionPos.asLong(0, 1, 0), above);
		hull.put(SectionPos.asLong(0, 2, 0), high);
		ShipLight light = Spread.of(List.of(new Spread.Blocks(SectionPos.of(0, 0, 0), states)), hull, Direction.UP);
		assertEquals(255, light.cell(1, 2, 3, ShipLight.KIND));
		assertEquals(129, light.cell(2, 2, 3, ShipLight.KIND));
		assertEquals(128, light.cell(3, 2, 3, ShipLight.KIND));
		assertEquals(129, light.cell(7, 16, 0, ShipLight.KIND));
		assertEquals(129, light.cell(7, 17, 0, ShipLight.KIND));
		assertEquals(128, light.cell(5, 32, 0, ShipLight.KIND));
		assertEquals(0, light.cell(4, 2, 3, ShipLight.KIND));
		assertEquals(0, light.cell(6, 32, 0, ShipLight.KIND));
		assertEquals(240, light.cell(5, 32, 0, ShipLight.SKY));
	}

	/** В закрытую каюту свет снаружи не попадает, через окно и дверь — попадает. */
	@Test
	void closedCabin() {
		Build closed = new Build(), window = new Build();
		for (BlockPos at : BlockPos.betweenClosed(0, 0, 0, 10, 4, 4)) {
			if (at.getX() % 10 == 0 || at.getY() % 4 == 0 || at.getZ() % 4 == 0) {
				closed.put(at.getX(), at.getY(), at.getZ(), Blocks.STONE.defaultBlockState());
				window.put(at.getX(), at.getY(), at.getZ(), (at.getX() == 0 && at.getY() == 2 && at.getZ() == 2 ? Blocks.GLASS : Blocks.STONE).defaultBlockState());
			}
		}
		ShipLight dark = closed.ours(Direction.UP), lit = window.ours(Direction.UP);
		assertEquals(0, dark.cell(5, 2, 2, ShipLight.OPEN));
		assertEquals(0, dark.cell(5, 2, 2, ShipLight.SKY));
		assertEquals(15, lit.cell(5, 2, 2, ShipLight.OPEN) >> 4);
		assertEquals(14, lit.cell(5, 2, 1, ShipLight.OPEN) >> 4);
		assertEquals(9, lit.cell(5, 2, 2, ShipLight.SKY) >> 4);
		assertEquals(15, dark.cell(5, -1, 2, ShipLight.OPEN) >> 4);
	}
}
