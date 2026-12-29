package dev.dragonfly.create;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.dragonfly.api.Construct;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * Окошки на блоках, рамки, призраки. Create рисует их прямо в мире, от места своего блока, а блок корабля стоит во дворе. Здесь туда же переезжает камера, а корабль
 * ставит нарисованное на место — вместе с креном.
 */
public final class Frames {
	/** Приписано к каждой рамке Create: у какого места она. */
	public interface Placed {
		Vec3 dragonfly$place();
	}

	private Frames() {
	}

	/**
	 * @param place откуда нарисованное отсчитано
	 * @param draw  рисует; ему нужна камера в тех же осях, что и {@code place}
	 */
	public static void draw(Minecraft mc, PoseStack poses, Vec3 camera, Vec3 place, Consumer<Vec3> draw) {
		Construct ship = mc.level == null ? null : Construct.at(mc.level, BlockPos.containing(place));
		if (ship == null) {
			draw.accept(camera);
			return;
		}
		Vec3 eye = ship.toYard(camera);
		BlockPos near = BlockPos.containing(eye);
		poses.pushPose();
		poses.mulPose(ship.matrix(near, camera));
		poses.translate(eye.x - near.getX(), eye.y - near.getY(), eye.z - near.getZ());
		draw.accept(eye);
		poses.popPose();
	}
}
