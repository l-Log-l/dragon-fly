package dev.dragonfly.create;

import com.zurrtum.create.client.flywheel.api.backend.RenderContext;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderBuffers;
import org.joml.Matrix4fc;

/** Тот же кадр, но взгляд отсчитан от корабля: что нарисовано в его осях, встаёт на своё место в мире. */
record Aboard(RenderContext world, Matrix4fc viewProjection) implements RenderContext {
	@Override
	public LevelRenderer renderer() {
		return world.renderer();
	}

	@Override
	public ClientLevel level() {
		return world.level();
	}

	@Override
	public RenderBuffers buffers() {
		return world.buffers();
	}

	@Override
	public Matrix4fc modelView() {
		return world.modelView();
	}

	@Override
	public Matrix4fc projection() {
		return world.projection();
	}

	@Override
	public Camera camera() {
		return world.camera();
	}

	@Override
	public float partialTick() {
		return world.partialTick();
	}
}
