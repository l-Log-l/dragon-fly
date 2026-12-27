package dev.dragonfly.client.render;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.dragonfly.client.iris.ShaderPack;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4f;

/**
 * То, что рисуют поверх мира: плёнка клея и луч, который видно сквозь преграду. Шейдер-пак показывает лишь то, что нарисовал сам, поэтому с
 * ним оно ждёт, пока картинка не будет готова.
 */
public final class Overlay {
	/** Глубина руки, которую рисует Iris, сжата до 0,44–0,56, а у другого такой не бывает: до глаза было бы меньше 12 см. */
	private static final float HAND = 0.57f;
	private static final List<Runnable> WAITING = new ArrayList<>();

	private Overlay() {
	}

	/** С паком рука нарисована раньше, и то, что видно сквозь преграду, просвечивало бы и сквозь неё: такой конвейер её обходит. */
	static RenderPipeline.Builder pastHand(RenderPipeline.Builder behind) {
		return behind.withShaderDefine("DRAGONFLY_HAND", HAND).withSampler("DepthSampler");
	}

	/** @param draw что рисовать; с паком — чуть позже, но в этом же кадре */
	static void draw(Runnable draw) {
		if (ShaderPack.on()) {
			WAITING.add(draw);
		} else {
			draw.run();
		}
	}

	/**
	 * Мир готов.
	 *
	 * @param view поворот к глазу: сама игра его уже сняла
	 */
	public static void finish(Matrix4f view, GpuBufferSlice fog) {
		if (WAITING.isEmpty()) {
			return;
		}
		GpuBufferSlice before = RenderSystem.getShaderFog();
		RenderSystem.getModelViewStack().pushMatrix().mul(view);
		RenderSystem.setShaderFog(fog);
		try {
			if (SceneDepth.take()) {
				ShaderPack.own(() -> WAITING.forEach(Runnable::run));
			}
		} finally {
			WAITING.clear();
			RenderSystem.setShaderFog(before);
			RenderSystem.getModelViewStack().popMatrix();
		}
	}
}
