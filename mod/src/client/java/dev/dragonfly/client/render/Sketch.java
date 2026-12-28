package dev.dragonfly.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.dragonfly.api.client.Scene;
import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.yard.Yard;
import java.util.function.Consumer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Сцена, на которой рисуют моды: одна на проход, а внутри каждого {@code at} — своя, с чистой стопкой матриц. */
public final class Sketch implements Scene {
	private final ClientConstructs constructs;
	/** С чего начинают все: оси мира, ноль — глаз. */
	private final PoseStack.Pose base;
	private final SubmitNodeCollector nodes;
	private final CameraRenderState eye;
	private final Frustum sight;
	private final float part;
	private final boolean shadow;

	private final PoseStack poses = new PoseStack();
	/** Чьи здесь оси; {@code null} — мира. */
	private @Nullable ClientConstruct construct;
	private @Nullable CameraRenderState own;
	/** Сцена для следующего {@code at}: одна и та же на все, что идут друг за другом. */
	private @Nullable Sketch spare;

	Sketch(ClientConstructs constructs, PoseStack.Pose base, SubmitNodeCollector nodes, CameraRenderState eye, Frustum sight, float part, boolean shadow) {
		this.constructs = constructs;
		this.base = base;
		this.nodes = nodes;
		this.eye = eye;
		this.sight = sight;
		this.part = part;
		this.shadow = shadow;
	}

	/** Та же сцена, но нетронутая: что прежний мод забыл вернуть на место, следующего не касается. */
	public Sketch anew() {
		return enter(null);
	}

	private Sketch enter(@Nullable ClientConstruct whose) {
		while (!poses.isEmpty()) {
			poses.popPose();
		}
		poses.last().set(base);
		construct = whose;
		own = null;
		return this;
	}

	@Override
	public ClientLevel level() {
		return constructs.level();
	}

	@Override
	public float partialTick() {
		return part;
	}

	@Override
	public boolean shadow() {
		return shadow;
	}

	@Override
	public CameraRenderState camera() {
		if (own == null) {
			own = construct == null ? eye : ConstructRenderer.yardCamera(construct, eye);
		}
		return own;
	}

	@Override
	public PoseStack poses() {
		return poses;
	}

	@Override
	public SubmitNodeCollector nodes() {
		return nodes;
	}

	@Override
	public boolean sees(AABB box) {
		return sight.isVisible(box);
	}

	@Override
	public void at(Vec3 place, Consumer<Scene> draw) {
		BlockPos block = BlockPos.containing(place);
		ClientConstruct whose = Yard.contains(block) ? constructs.at(block.getX(), block.getZ()) : null;
		if (whose == null && Yard.contains(block)) {
			return;
		}
		// пока внутри рисуют, она занята: вдруг и оттуда позовут эту же сцену
		Sketch here = spare == null ? new Sketch(constructs, base, nodes, eye, sight, part, shadow) : spare;
		spare = null;
		PoseStack there = here.enter(whose).poses;
		if (whose == null) {
			there.translate(place.x - eye.pos.x, place.y - eye.pos.y, place.z - eye.pos.z);
		} else {
			BlockPos cell = block.subtract(whose.zero);
			ConstructRenderer.enter(there, whose.frame(), eye.pos);
			there.translate(cell.getX(), cell.getY(), cell.getZ());
			// пока идёт волна сборки, блок не на своём месте — и то, что на нём, тоже
			whose.model.ride(there, block, constructs.now());
			there.translate(place.x - block.getX(), place.y - block.getY(), place.z - block.getZ());
		}
		draw.accept(here);
		spare = here;
	}
}
