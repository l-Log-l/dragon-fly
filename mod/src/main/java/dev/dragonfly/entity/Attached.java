package dev.dragonfly.entity;

import com.mojang.logging.LogUtils;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.protocol.game.ClientboundSetEntityLinkPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * То, что висит на блоках. Рамки и картины живут во дворе вместе с ними: там у них та же стена. Узел поводка — в мире, там, где видно
 * его забор: к нему привязаны существа, и всё в их поведении меряется от него.
 */
public final class Attached {
	private Attached() {
	}

	/** Блок, без которого оно упадёт. */
	private static BlockPos support(BlockAttachedEntity entity) {
		return entity instanceof HangingEntity hanging ? hanging.getPos().relative(hanging.getDirection().getOpposite()) : entity.getPos();
	}

	/** @param space коробка этих блоков */
	public static List<BlockAttachedEntity> on(ServerLevel level, LongSet blocks, AABB space) {
		return level.getEntitiesOfClass(BlockAttachedEntity.class, space.inflate(1), entity -> blocks.contains(support(entity).asLong()));
	}

	/** Блоки переехали, и оно — вслед за ними. Рамка и картина при этом становятся новым существом с тем же UUID. */
	public static BlockAttachedEntity move(ServerLevel level, BlockAttachedEntity entity, Vec3i offset) {
		BlockPos to = entity.getPos().offset(offset);
		if (entity instanceof LeashFenceKnotEntity) {
			Construct construct = Constructs.at(level, to);
			entity.pos = to;
			Constructs.of(level).walking().stick(entity, construct);
			return entity;
		}
		if (!(entity.getType().create(level, EntitySpawnReason.DIMENSION_TRAVEL) instanceof BlockAttachedEntity copy)) {
			return entity;
		}
		copy.restoreFrom(entity);
		entity.remove(Entity.RemovalReason.CHANGED_DIMENSION);
		copy.setPos(Vec3.atCenterOf(to));
		level.addFreshEntity(copy);
		return copy;
	}

	/** Узел ли это на заборе конструкции. */
	static boolean onShip(Entity entity) {
		return entity instanceof LeashFenceKnotEntity knot && Yard.contains(knot.getPos());
	}

	/** Корабль уходит на покой. Поводки помнят уже не узел, а забор, и привяжутся к нему снова, когда корабль вернётся. */
	public static void untie(ServerLevel level, Construct construct) {
		for (Entity entity : List.copyOf(Constructs.of(level).walking().riders())) {
			if (entity instanceof LeashFenceKnotEntity knot && Constructs.at(level, knot.getPos()) == construct) {
				for (Leashable tied : Leashable.leashableLeashedTo(knot)) {
					Leashable.LeashData.CODEC.encodeStart(NbtOps.INSTANCE, tied.getLeashData()).flatMap(tag -> Leashable.LeashData.CODEC.parse(NbtOps.INSTANCE, tag))
							.resultOrPartial(LogUtils.getLogger()::error).ifPresent(tied::setLeashData);
					level.getChunkSource().sendToTrackingPlayers((Entity) tied, new ClientboundSetEntityLinkPacket((Entity) tied, null));
				}
				knot.discard();
			}
		}
	}
}
