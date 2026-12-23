package dev.dragonfly.entity;

import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.engine.protocol.Footing;
import dev.dragonfly.engine.protocol.Pose;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Блок двора под ногами. */
public final class Support {
	private Support() {
	}

	/** На каком блоке конструкции существо стоит; {@code null} — не на конструкции. */
	public static @Nullable BlockPos of(Entity entity, Ride ride) {
		Footing on = ride.footing;
		if (on.on == 2) {
			Construct construct = Constructs.of(entity.level()).get(on.body);
			return construct == null ? null : construct.zero.offset(on.blockX, on.blockY, on.blockZ);
		}
		Construct host = Constructs.of(entity.level()).get(ride.host);
		if (host == null || !entity.level().isClientSide()) {
			return null;
		}
		// чужое существо здесь не ходит само: блок под ним ищется по месту
		BlockPos under = BlockPos.containing(host.toYard(entity.getX(), entity.getY() - 0.1, entity.getZ()));
		return entity.level().getBlockState(under).isAir() ? null : under;
	}

	/** Блок конструкции, на котором оно стоит; {@code null} — под ним не она. */
	public static @Nullable BlockState under(Entity entity) {
		Ride ride = Ride.of(entity);
		BlockPos support = ride == null || !ride.onConstruct() ? null : of(entity, ride);
		return support == null ? null : entity.level().getBlockState(support);
	}

	/** Блок на {@code depth} ниже подошвы: под ковром — тот, на котором он лежит. Низ — тот, что у самой конструкции. */
	public static BlockPos below(Entity entity, BlockPos support, float depth) {
		Construct construct = depth > 1e-5f ? Constructs.at(entity.level(), support) : null;
		if (construct == null) {
			return support;
		}
		BlockState state = entity.level().getBlockState(support);
		if (depth <= 0.5 && state.is(BlockTags.FENCES) || state.is(BlockTags.WALLS) || state.getBlock() instanceof FenceGateBlock) {
			return support;
		}
		Vec3 up = construct.frame().turnIn(new Vec3(0, 1, 0));
		Direction down = Direction.getApproximateNearest(-up.x, -up.y, -up.z);
		Ride ride = Ride.of(entity);
		Vec3 sole = ride != null && ride.footing.on == 2 && ride.footing.body == construct.id
				? new Vec3(Pose.blocks(ride.footing.localX), Pose.blocks(ride.footing.localY), Pose.blocks(ride.footing.localZ)).add(Vec3.atLowerCornerOf(construct.zero))
				: construct.toYard(entity.position());
		Direction.Axis axis = down.getAxis();
		int layer = Mth.floor(sole.get(axis) + down.getAxisDirection().getStep() * (double) depth);
		return switch (axis) {
			case X -> new BlockPos(layer, support.getY(), support.getZ());
			case Y -> new BlockPos(support.getX(), layer, support.getZ());
			case Z -> new BlockPos(support.getX(), support.getY(), layer);
		};
	}
}
