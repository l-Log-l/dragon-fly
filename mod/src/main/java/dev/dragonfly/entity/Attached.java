package dev.dragonfly.entity;

import com.mojang.logging.LogUtils;
import dev.dragonfly.api.Relocated;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Placement;
import dev.dragonfly.yard.Yard;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.protocol.game.ClientboundSetEntityLinkPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.LeashFenceKnotEntity;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * То, что висит на блоках и живёт у них. Рамки, картины и сиденья живут во дворе вместе с ними: там у них та же стена. Узел поводка — в мире, там,
 * где видно его забор: к нему привязаны существа, и всё в их поведении меряется от него.
 */
public final class Attached {
	private Attached() {
	}

	/** Блок, без которого оно упадёт. */
	private static BlockPos support(Entity entity) {
		return entity instanceof HangingEntity hanging ? hanging.getPos().relative(hanging.getDirection().getOpposite())
				: entity instanceof BlockAttachedEntity attached ? attached.getPos() : entity.blockPosition();
	}

	/** @param space коробка этих блоков */
	public static List<Entity> on(ServerLevel level, LongSet blocks, AABB space) {
		List<Entity> found = new ArrayList<>();
		for (Entity entity : within(level, space.inflate(1))) {
			if ((entity instanceof BlockAttachedEntity || Walking.stays(entity) && !(entity instanceof Relocated)) && blocks.contains(support(entity).asLong())) {
				found.add(entity);
			}
		}
		return found;
	}

	/** Жители, которые сами знают, за что держатся: им скажут, куда уехали блоки. */
	public static List<Entity> minding(ServerLevel level, AABB space) {
		return within(level, space.inflate(1)).stream().filter(entity -> entity instanceof Relocated && Walking.stays(entity)).toList();
	}

	/**
	 * Все, кто в этой коробке, и скрытые тоже: только что заведённый чанк игра открывает не сразу и до тех пор никого в нём не находит, а
	 * корабль может за это время и расколоться.
	 */
	public static List<Entity> within(ServerLevel level, AABB space) {
		return SectionPos.betweenClosedStream(SectionPos.posToSectionCoord(space.minX), SectionPos.posToSectionCoord(space.minY), SectionPos.posToSectionCoord(space.minZ),
						SectionPos.posToSectionCoord(space.maxX), SectionPos.posToSectionCoord(space.maxY), SectionPos.posToSectionCoord(space.maxZ))
				.map(at -> level.entityManager.sectionStorage.getSection(at.asLong())).filter(Objects::nonNull).flatMap(EntitySection::getEntities)
				.filter(entity -> entity.getBoundingBox().intersects(space)).toList();
	}

	/** Блоки переехали, и оно — вслед за ними. Рамка и картина при этом становятся новым существом с тем же UUID, а сиденье остаётся собой: на нём сидят. */
	public static Entity move(ServerLevel level, Entity one, Placement there) {
		if (!(one instanceof BlockAttachedEntity entity)) {
			Vec3i from = there.from();
			one.setYRot(one.rotate(there.turn()));
			one.setPos(there.frame().out(one.getX() - from.getX(), one.getY() - from.getY(), one.getZ() - from.getZ()));
			one.setOldPosAndRot();
			// у игроков прежнее исчезнет, а на новом месте появится такое же: проехать тридцать миллионов блоков оно не может
			level.getChunkSource().removeEntity(one);
			if (level.getEntity(one.getId()) == one) {
				level.getChunkSource().addEntity(one);
			}
			return one;
		}
		BlockPos to = there.of(entity.getPos());
		if (entity instanceof LeashFenceKnotEntity) {
			Construct construct = Constructs.at(level, to);
			entity.pos = to;
			Constructs.of(level).walking().stick(entity, construct);
			if (construct == null) {
				entity.setPos(to.getX(), to.getY(), to.getZ());
			}
			return entity;
		}
		if (!(entity.getType().create(level, EntitySpawnReason.DIMENSION_TRAVEL) instanceof BlockAttachedEntity copy)) {
			return entity;
		}
		copy.restoreFrom(entity);
		entity.remove(Entity.RemovalReason.CHANGED_DIMENSION);
		if (there.turn() != Rotation.NONE) {
			copy.rotate(there.turn());
		}
		copy.setPos(Vec3.atCenterOf(to));
		if (copy instanceof ItemFrame frame && frame.getDirection().getAxis() == Direction.Axis.Y) {
			// рамка на полу смотрит вверх, как бы её ни повернули: повернуться должен предмет в ней, у карты — четвертями
			int quarter = frame.getItem().has(DataComponents.MAP_ID) ? 1 : 2;
			frame.setRotation(frame.getRotation() + there.turn().ordinal() * quarter * (frame.getDirection() == Direction.UP ? 1 : -1) + 8);
		}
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
