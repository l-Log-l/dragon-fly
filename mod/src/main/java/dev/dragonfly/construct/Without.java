package dev.dragonfly.construct;

import java.util.List;
import java.util.function.LongPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.attribute.EnvironmentAttributeReader;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * Мир, каким он станет, когда часть блоков уедет. Сам он при этом не меняется, поэтому спросить можно и у игрока, заранее.
 *
 * @param gone каких клеток уже нет
 */
record Without(LevelReader level, LongPredicate gone) implements LevelReader {
	@Override
	public BlockState getBlockState(BlockPos pos) {
		return gone.test(pos.asLong()) ? Blocks.AIR.defaultBlockState() : level.getBlockState(pos);
	}

	@Override
	public FluidState getFluidState(BlockPos pos) {
		return gone.test(pos.asLong()) ? Fluids.EMPTY.defaultFluidState() : level.getFluidState(pos);
	}

	@Override
	public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
		return gone.test(pos.asLong()) ? null : level.getBlockEntity(pos);
	}

	@Override
	public BlockGetter getChunkForCollisions(int chunkX, int chunkZ) {
		return this;
	}

	// остальное — как есть

	@Override
	public @Nullable ChunkAccess getChunk(int chunkX, int chunkZ, ChunkStatus status, boolean load) {
		return level.getChunk(chunkX, chunkZ, status, load);
	}

	@Override
	@Deprecated
	public boolean hasChunk(int chunkX, int chunkZ) {
		return level.hasChunk(chunkX, chunkZ);
	}

	@Override
	public int getHeight(Heightmap.Types type, int x, int z) {
		return level.getHeight(type, x, z);
	}

	@Override
	public int getHeight() {
		return level.getHeight();
	}

	@Override
	public int getMinY() {
		return level.getMinY();
	}

	@Override
	public int getSkyDarken() {
		return level.getSkyDarken();
	}

	@Override
	public BiomeManager getBiomeManager() {
		return level.getBiomeManager();
	}

	@Override
	public Holder<Biome> getUncachedNoiseBiome(int quartX, int quartY, int quartZ) {
		return level.getUncachedNoiseBiome(quartX, quartY, quartZ);
	}

	@Override
	public boolean isClientSide() {
		return level.isClientSide();
	}

	@Override
	public int getSeaLevel() {
		return level.getSeaLevel();
	}

	@Override
	public DimensionType dimensionType() {
		return level.dimensionType();
	}

	@Override
	public RegistryAccess registryAccess() {
		return level.registryAccess();
	}

	@Override
	public FeatureFlagSet enabledFeatures() {
		return level.enabledFeatures();
	}

	@Override
	public EnvironmentAttributeReader environmentAttributes() {
		return level.environmentAttributes();
	}

	@Override
	public WorldBorder getWorldBorder() {
		return level.getWorldBorder();
	}

	@Override
	public List<VoxelShape> getEntityCollisions(@Nullable Entity entity, AABB box) {
		return level.getEntityCollisions(entity, box);
	}

	@Override
	public float getShade(Direction side, boolean shaded) {
		return level.getShade(side, shaded);
	}

	@Override
	public LevelLightEngine getLightEngine() {
		return level.getLightEngine();
	}
}
