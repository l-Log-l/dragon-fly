package dev.dragonfly.bench;

import dev.dragonfly.construct.Physics;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Dragon Fly. */
final class Mod implements Rival {
	@Override
	public String assembly() {
		return "construct assemble";
	}

	@Override
	public List<Body> bodies(ServerLevel level) {
		List<Body> bodies = new ArrayList<>();
		for (ServerConstruct one : ServerConstructs.of(level).all()) {
			AABB box = one.bounds();
			bodies.add(new Body(one, box.getCenter(), one.velocity(), box.minY, box.maxY));
		}
		return bodies;
	}

	@Override
	public void launch(ServerLevel level, Object handle, Vec3 velocity, Vec3 spin) {
		ServerConstructs.of(level).launch((ServerConstruct) handle, velocity, spin);
	}

	@Override
	public void clear(ServerLevel level) {
		for (ServerConstruct one : List.copyOf(ServerConstructs.of(level).all())) {
			AABB box = one.box().move(one.zero);
			for (BlockPos pos : BlockPos.betweenClosed(BlockPos.containing(box.getMinPosition()), BlockPos.containing(box.getMaxPosition()))) {
				level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
			}
		}
	}

	@Override
	public long aside(ServerLevel level) {
		Physics physics = ServerConstructs.of(level).physics();
		return physics == null ? 0 : physics.head().micros;
	}

	@Override
	public int slowed(ServerLevel level) {
		Physics physics = ServerConstructs.of(level).physics();
		return physics == null ? 0 : physics.head().slowed;
	}
}
