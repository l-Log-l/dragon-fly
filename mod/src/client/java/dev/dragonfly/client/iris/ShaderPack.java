package dev.dragonfly.client.iris;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.fabricmc.loader.api.FabricLoader;
import net.irisshaders.iris.api.v0.IrisApi;
import net.irisshaders.iris.pipeline.IrisPipelines;
import net.irisshaders.iris.vertices.ImmediateState;

/** Шейдер-пак: рисует ли мир сейчас он, не тени ли это и как при нём рисовать своё. */
public final class ShaderPack {
	private static final boolean IRIS = FabricLoader.getInstance().isModLoaded("iris");

	private ShaderPack() {
	}

	/** Есть ли кому их читать: если нет, то и готовиться к ним незачем. */
	public static boolean possible() {
		return IRIS;
	}

	/** Нашими шейдерами в мир тогда рисовать нельзя: картинку пак собирает из того, что нарисовано его собственными. */
	public static boolean on() {
		return IRIS && Iris.on();
	}

	/** Тени рисуют в начале кадра, раньше всего остального, и смотрят на мир оттуда, где солнце. */
	public static boolean shadows() {
		return IRIS && Iris.shadows();
	}

	/** Рисует нашими шейдерами и при паке: на свой холст или поверх готовой картинки. Сетки, которые заводят здесь, Iris тоже не трогает. */
	public static void own(Runnable draw) {
		if (IRIS) {
			Iris.own(draw);
		} else {
			draw.run();
		}
	}

	/** Отдаёт паку наше: пусть рисует это так же, как вон то из игры. */
	public static void lend(RenderPipeline ours, RenderPipeline like) {
		if (IRIS) {
			Iris.lend(ours, like);
		}
	}

	/** Отдельно, чтобы без Iris его классы никто и не искал. */
	private static final class Iris {
		static boolean on() {
			return IrisApi.getInstance().isShaderPackInUse();
		}

		static boolean shadows() {
			return IrisApi.getInstance().isRenderingShadowPass();
		}

		static void own(Runnable draw) {
			boolean bypass = ImmediateState.bypass, wide = ImmediateState.renderWithExtendedVertexFormat, plain = ImmediateState.skipExtension.get();
			ImmediateState.bypass = true;
			ImmediateState.renderWithExtendedVertexFormat = false;
			ImmediateState.skipExtension.set(true);
			try {
				draw.run();
			} finally {
				ImmediateState.bypass = bypass;
				ImmediateState.renderWithExtendedVertexFormat = wide;
				ImmediateState.skipExtension.set(plain);
			}
		}

		static void lend(RenderPipeline ours, RenderPipeline like) {
			IrisPipelines.copyPipeline(like, ours);
		}
	}
}
