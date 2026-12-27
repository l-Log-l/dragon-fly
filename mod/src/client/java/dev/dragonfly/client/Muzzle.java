package dev.dragonfly.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.dragonfly.client.iris.ShaderPack;
import dev.dragonfly.client.mixin.GameRendererAccessor;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ItemTransform;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * Дуло грави-пушки, какой её видно в руке: оттуда выходит луч. Где оно, говорит сама игра, пока рисует руку, — со взмахами, качанием и
 * всем, что прибавили другие моды.
 */
public final class Muzzle {
	/** Дуло на модели, в блоках. */
	private static final float X = 0.5f, Y = 0.5f, Z = 0;
	/** Как модель лежит в руке. То же самое сказано в ней самой, и за этим следит проверка. */
	static final ItemTransform OWN = laid(3, 0.5f, 2.8f, -1.5f, 0.68f), SEEN = laid(0, 0, 3.5f, -2, 0.8f);

	/** Дула тех, кого в этом кадре нарисовали со стороны, от глаза камеры. */
	private static final Map<Integer, Vector3f> OTHERS = new HashMap<>();
	/** Откуда игра начала рисовать руки от первого лица: в этих осях — и качание ходьбы, а оно и у мира, и у рук одно. */
	private static final Matrix4f HANDS = new Matrix4f();
	/** Своё дуло от первого лица, в осях камеры. Руки игра рисует после мира, поэтому оно — с прошлого кадра. */
	private static @Nullable Vector3f own;

	private Muzzle() {
	}

	private static ItemTransform laid(float yaw, float x, float y, float z, float size) {
		return new ItemTransform(new Vector3f(0, yaw, 0), new Vector3f(x, y, z).div(16), new Vector3f(size));
	}

	private static Vector3f tip(PoseStack.Pose hand, ItemTransform laid, boolean left) {
		PoseStack.Pose pose = hand.copy();
		laid.apply(left, pose);
		return pose.pose().transformPosition(X, Y, Z, new Vector3f());
	}

	/** Игрока с пушкой рисуют со стороны. */
	public static void seen(int player, PoseStack.Pose hand, boolean left) {
		// в тенях на него смотрят не из камеры
		if (!ShaderPack.shadows()) {
			OTHERS.put(player, tip(hand, SEEN, left));
		}
	}

	/** Игра взялась за руки от первого лица. */
	public static void hands(PoseStack.Pose start) {
		HANDS.set(start.pose()).invert();
		own = null;
	}

	/** Пушку рисуют в руке от первого лица. */
	public static void held(PoseStack.Pose hand, boolean left) {
		own = HANDS.transformPosition(tip(hand, OWN, left));
	}

	/** Где дуло этого игрока, от глаза камеры. */
	static Vec3 of(Minecraft client, Player player, CameraRenderState camera, float part) {
		if (player == client.getCameraEntity() && client.options.getCameraType().isFirstPerson()) {
			Vector3f tip = own == null ? new Vector3f(0.55f, -0.4f, -1.1f) : new Vector3f(own);
			// руку игра рисует со своим углом обзора: на экране луч должен выходить из неё, а не рядом
			GameRendererAccessor game = (GameRendererAccessor) client.gameRenderer;
			Camera eye = client.gameRenderer.getMainCamera();
			float wide = (float) (half(game.dragonfly$fov(eye, part, true)) / half(game.dragonfly$fov(eye, part, false)));
			return new Vec3(tip.mul(wide, wide, 1).rotate(camera.orientation));
		}
		Vector3f seen = OTHERS.get(player.getId());
		return seen != null ? new Vec3(seen) : player.getEyePosition(part).add(player.getViewVector(part)).add(0, -0.3, 0).subtract(camera.pos);
	}

	private static double half(double fov) {
		return Math.tan(Math.toRadians(fov) / 2);
	}

	/** Кадр нарисован: кого не покажут в следующем, у того и дула нет. */
	static void forget() {
		OTHERS.clear();
	}
}
