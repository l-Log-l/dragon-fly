package dev.dragonfly.entity;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Где существо стоит и куда смотрит: снять, подменить и вернуть бит в бит. Меняются сами поля, мимо обычных способов: игра не должна
 * принять это за движение.
 */
public final class Stance {
	private final Entity entity;
	public final Vec3 position, velocity;
	public final AABB box;
	private final BlockPos block;
	private final ChunkPos chunk;
	private final @Nullable BlockState inside;
	private final double xo, yo, zo, xOld, yOld, zOld;
	public final float yaw, pitch;
	private final float yawO, pitchO, body, bodyO, head, headO;

	public Stance(Entity entity) {
		this.entity = entity;
		position = entity.position;
		velocity = entity.deltaMovement;
		box = entity.bb;
		block = entity.blockPosition;
		chunk = entity.chunkPosition;
		inside = entity.inBlockState;
		xo = entity.xo;
		yo = entity.yo;
		zo = entity.zo;
		xOld = entity.xOld;
		yOld = entity.yOld;
		zOld = entity.zOld;
		yaw = entity.yRot;
		pitch = entity.xRot;
		yawO = entity.yRotO;
		pitchO = entity.xRotO;
		if (entity instanceof LivingEntity living) {
			body = living.yBodyRot;
			bodyO = living.yBodyRotO;
			head = living.yHeadRot;
			headO = living.yHeadRotO;
		} else {
			body = bodyO = head = headO = 0;
		}
	}

	/** Ставит существо обратно. */
	public void restore() {
		entity.position = position;
		entity.deltaMovement = velocity;
		entity.bb = box;
		entity.blockPosition = block;
		entity.chunkPosition = chunk;
		entity.inBlockState = inside;
		entity.xo = xo;
		entity.yo = yo;
		entity.zo = zo;
		entity.xOld = xOld;
		entity.yOld = yOld;
		entity.zOld = zOld;
		entity.yRot = yaw;
		entity.xRot = pitch;
		entity.yRotO = yawO;
		entity.xRotO = pitchO;
		if (entity instanceof LivingEntity living) {
			living.yBodyRot = body;
			living.yBodyRotO = bodyO;
			living.yHeadRot = head;
			living.yHeadRotO = headO;
		}
	}

	/** Сдвигает и поворачивает по компасу вместе с прошлым тиком. */
	public static void shift(Entity entity, Vec3 by, float turn) {
		entity.position = entity.position.add(by);
		entity.bb = entity.bb.move(by);
		entity.xo += by.x;
		entity.yo += by.y;
		entity.zo += by.z;
		entity.xOld += by.x;
		entity.yOld += by.y;
		entity.zOld += by.z;
		turn(entity, turn, 0);
	}

	static void turn(Entity entity, float yaw, float pitch) {
		entity.yRot += yaw;
		entity.yRotO += yaw;
		entity.xRot += pitch;
		entity.xRotO += pitch;
		if (entity instanceof LivingEntity living) {
			living.yBodyRot += yaw;
			living.yBodyRotO += yaw;
			living.yHeadRot += yaw;
			living.yHeadRotO += yaw;
		}
	}

	/** Блок и чанк, в которых оно стоит, — по нынешнему месту. */
	static void settle(Entity entity) {
		entity.blockPosition = BlockPos.containing(entity.position);
		entity.chunkPosition = new ChunkPos(entity.blockPosition);
		entity.inBlockState = null;
	}

	/** Взгляд по компасу, градусов. Смотрящему отвесно остаётся прежний. */
	public static float yaw(Vec3 look, float was) {
		return look.x * look.x + look.z * look.z < 1e-10 ? was : was + Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(-look.x, look.z)) - was);
	}

	public static float pitch(Vec3 look) {
		return (float) -Math.toDegrees(Math.atan2(look.y, look.horizontalDistance()));
	}
}
