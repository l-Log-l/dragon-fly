package dev.dragonfly.create;

import dev.dragonfly.api.Construct;
import java.util.function.BooleanSupplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Взгляд игрока. Create сам меряет от глаза: какое окошко под прицелом, куда встанет вал, за какую цепь он держится. Луч же игры называет блок корабля, а точку
 * на нём — в мире. Поэтому, пока идёт такое дело, и точка, и глаз — там же, где блок.
 */
public final class Gaze {
	/** Насколько дальше руки Create ещё ищет и насколько больше своей клетки бывает его блок. */
	private static final double BEYOND = 1, WIDE = 2;

	private Gaze() {
	}

	/** Дело того блока, на который он смотрит. */
	public static void at(Minecraft mc, Runnable work) {
		Construct ship = seen(mc);
		if (ship == null) {
			work.run();
		} else {
			aboard(mc, ship, work);
		}
	}

	/** То же, когда у дела есть ответ. */
	public static boolean ask(Minecraft mc, BooleanSupplier work) {
		boolean[] answer = new boolean[1];
		at(mc, () -> answer[0] = work.getAsBoolean());
		return answer[0];
	}

	/** То же, но дело есть и без блока под прицелом: клей видно, пока им водят в воздухе. Тогда это корабль, на котором игрок стоит. */
	public static void nearby(Minecraft mc, Runnable work) {
		Construct ship = seen(mc);
		if (ship == null && mc.player != null && (mc.hitResult == null || mc.hitResult.getType() == HitResult.Type.MISS)) {
			ship = Construct.under(mc.player);
		}
		if (ship == null) {
			work.run();
		} else {
			aboard(mc, ship, work);
		}
	}

	/**
	 * Блок больше своей клетки, и ищут его мимо луча игры: дверь, скатерть, цепь между колёсами. Сперва — в мире, потом — на каждом корабле, который задевает взгляд.
	 *
	 * @param work ищет; {@code true} — нашлось, дальше не надо
	 */
	public static boolean around(Minecraft mc, BooleanSupplier work) {
		LocalPlayer player = mc.player;
		if (work.getAsBoolean()) {
			return true;
		}
		if (player == null || mc.level == null) {
			return false;
		}
		Vec3 eye = player.getEyePosition(), way = player.getLookAngle().scale(player.blockInteractionRange() + BEYOND);
		boolean[] found = new boolean[1];
		for (Construct ship : Construct.near(mc.level, new AABB(eye, eye.add(way)).inflate(WIDE))) {
			aboard(mc, ship, () -> found[0] = work.getAsBoolean());
			if (found[0]) {
				return true;
			}
		}
		return false;
	}

	private static @Nullable Construct seen(Minecraft mc) {
		return mc.player != null && mc.level != null && mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
				? Construct.at(mc.level, hit.getBlockPos()) : null;
	}

	private static void aboard(Minecraft mc, Construct ship, Runnable work) {
		HitResult seen = mc.hitResult, here = seen == null ? null : moved(seen, ship.toYard(seen.getLocation()));
		mc.hitResult = here;
		try {
			ship.reach(mc.player, work);
		} finally {
			// дело могло и само найти, на что он смотрит
			mc.hitResult = mc.hitResult == here ? seen : mc.hitResult == null ? null : moved(mc.hitResult, ship.toWorld(mc.hitResult.getLocation()));
		}
	}

	/** Та же встреча луча, но точка названа иначе. */
	private static HitResult moved(HitResult hit, Vec3 to) {
		if (hit instanceof EntityHitResult entity) {
			return new EntityHitResult(entity.getEntity(), to);
		}
		if (hit instanceof BlockHitResult block) {
			return block.getType() == HitResult.Type.MISS ? BlockHitResult.miss(to, block.getDirection(), BlockPos.containing(to))
					: new BlockHitResult(to, block.getDirection(), block.getBlockPos(), block.isInside());
		}
		return hit;
	}
}
