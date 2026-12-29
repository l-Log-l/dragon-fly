package dev.dragonfly.create;

import com.zurrtum.create.content.contraptions.glue.SuperGlueEntity;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

/**
 * Суперклей Create — коробка, внутри которой всё держится вместе. Блоки уехали — и она за ними; уехала часть — коробок становится две, каждая впору своим
 * блокам.
 */
public final class GlueAreas {
	private GlueAreas() {
	}

	/** Чем склеены блоки: спрашивает стапель, чтобы взять всё склеенное. */
	static void glued(Level level, AABB near, Consumer<AABB> glued) {
		level.getEntitiesOfClass(SuperGlueEntity.class, near).forEach(one -> glued.accept(one.getBoundingBox()));
	}

	public static void relocated(SuperGlueEntity glue, UnaryOperator<BlockPos> moved) {
		if (!(glue.level() instanceof ServerLevel level)) {
			return;
		}
		AABB box = glue.getBoundingBox(), gone = null, stays = null;
		boolean any = false;
		for (BlockPos cell : BlockPos.betweenClosed(BlockPos.containing(box.minX, box.minY, box.minZ), BlockPos.containing(box.maxX - 0.5, box.maxY - 0.5, box.maxZ - 0.5))) {
			BlockPos to = moved.apply(cell);
			if (!to.equals(cell)) {
				any = true;
				gone = around(gone, to);
			} else if (!level.getBlockState(cell).isAir()) {
				stays = around(stays, cell);
			}
		}
		if (!any) {
			return;
		}
		if (stays != null) {
			reshape(level, glue, stays);
			if (holds(gone)) {
				level.addFreshEntity(new SuperGlueEntity(level, gone));
			}
		} else {
			reshape(level, glue, gone);
		}
	}

	private static AABB around(@Nullable AABB box, BlockPos cell) {
		return box == null ? new AABB(cell) : box.minmax(new AABB(cell));
	}

	/** Клеить одному блоку нечего. */
	private static boolean holds(AABB box) {
		return box.getXsize() * box.getYsize() * box.getZsize() > 1.5;
	}

	private static void reshape(ServerLevel level, SuperGlueEntity glue, AABB box) {
		if (!holds(box)) {
			glue.discard();
			return;
		}
		if (box.equals(glue.getBoundingBox())) {
			return;
		}
		glue.setPos(box.getCenter().x, box.minY, box.getCenter().z);
		glue.setBoundingBox(box);
		glue.setOldPosAndRot();
		level.getChunkSource().removeEntity(glue);
		if (level.getEntity(glue.getId()) == glue) {
			level.getChunkSource().addEntity(glue);
		}
	}
}
