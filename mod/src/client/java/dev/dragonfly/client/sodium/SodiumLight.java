package dev.dragonfly.client.sodium;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.opengl.GlBuffer;
import com.mojang.blaze3d.opengl.GlStateManager;
import dev.dragonfly.client.light.ShipLight;
import dev.dragonfly.client.light.ShipShader;
import dev.dragonfly.client.light.Shine;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Function;
import net.caffeinemc.mods.sodium.client.gl.shader.GlProgram;
import net.caffeinemc.mods.sodium.client.gl.shader.ShaderParser;
import net.caffeinemc.mods.sodium.client.gl.shader.ShaderType;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderInterface;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderOptions;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.Nullable;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL31C;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Свет конструкций в мире, который рисует Sodium. Программы собирает он сам и из своих шейдеров, а мод только вставляет в них свет и маску
 * воды. Рисуют ими, лишь пока в кадре есть конструкции.
 */
public final class SodiumLight {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/light");
	/** Последние места, какие есть у видеокарты: первые заняты игрой, Sodium и шейдер-паками. */
	private static final int UNIT = GL11C.glGetInteger(GL20C.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS) - 1, POINT = GL11C.glGetInteger(GL31C.GL_MAX_UNIFORM_BUFFER_BINDINGS) - 1;

	/** @param hold чего из этого слоя не видно внутри корпуса: как у {@link ShipShader} */
	private record Kind(ChunkShaderOptions options, int hold) {
	}

	/** Что вставить в шейдер, который Sodium сейчас собирает; {@code null} — ничего. */
	private static @Nullable Kind inserting;
	/** Где у нынешней программы лежит область, которую она рисует; −1 — программа не наша. */
	private static int region = -1;

	private static int texture;
	private static @Nullable GpuBuffer shown;

	private final Function<ChunkShaderOptions, GlProgram<ChunkShaderInterface>> sodium;
	/** {@code null} — такая не собралась. */
	private final Map<Kind, @Nullable GlProgram<ChunkShaderInterface>> programs = new HashMap<>();
	private final Map<GlProgram<?>, Integer> regions = new WeakHashMap<>();

	/** @param sodium собирает программу так, как сам Sodium */
	public SodiumLight(Function<ChunkShaderOptions, GlProgram<ChunkShaderInterface>> sodium) {
		this.sodium = sodium;
	}

	/** Чем рисовать этот слой; {@code null} — программой самого Sodium. Собирает заранее: иначе первая же конструкция остановила бы кадр. */
	public @Nullable GlProgram<ChunkShaderInterface> program(ChunkShaderOptions options) {
		boolean solid = options.pass() == DefaultTerrainRenderPasses.SOLID;
		GlProgram<ChunkShaderInterface> usual = program(new Kind(options, solid ? 0 : options.pass().isTranslucent() ? ShipLight.FLUID : ShipLight.SOFT));
		GlProgram<ChunkShaderInterface> molten = solid ? program(new Kind(options, ShipLight.FLUID)) : usual;
		return !Shine.glows() ? null : Shine.get().molten() ? molten : usual;
	}

	private @Nullable GlProgram<ChunkShaderInterface> program(Kind kind) {
		if (!programs.containsKey(kind)) {
			inserting = kind;
			try {
				programs.put(kind, sodium.apply(kind.options));
			} catch (RuntimeException problem) {
				LOG.error("Шейдер мира Sodium со светом конструкций не собрался: на земле рядом с ними не будет ни их света, ни тени", problem);
				programs.put(kind, null);
			} finally {
				inserting = null;
			}
		}
		return programs.get(kind);
	}

	/** Sodium собирает шейдер: если он для нас, вставляет в него свет. */
	public static ShaderParser.ParsedShader insert(ShaderParser.ParsedShader shader, ShaderType type) {
		Kind kind = inserting;
		if (kind == null || type == ShaderType.FRAGMENT && kind.hold == 0) {
			return shader;
		}
		boolean vertex = type == ShaderType.VERTEX;
		String ours = Minecraft.getInstance().getShaderManager().getShader(ShipShader.SODIUM, vertex ? com.mojang.blaze3d.shaders.ShaderType.VERTEX : com.mojang.blaze3d.shaders.ShaderType.FRAGMENT);
		if (ours != null && kind.hold != 0) {
			ours = "#define DRAGONFLY_HOLD " + kind.hold + "\n#define DRAGONFLY_FLUID " + ShipLight.FLUID + '\n' + ours;
		}
		String text = ShipShader.insert(shader.src(), ours, "Sodium, " + type);
		if (text == null) {
			throw new IllegalStateException("Наш свет в шейдер Sodium не вставился");
		}
		return new ShaderParser.ParsedShader(text, shader.includeIds());
	}

	/** Этой программой сейчас будут рисовать. */
	public void use(GlProgram<?> program) {
		region = regions.computeIfAbsent(program, SodiumLight::meet);
		if (region < 0) {
			return;
		}
		GpuBuffer light = Shine.get().light();
		GL31C.glBindBufferBase(GL31C.GL_UNIFORM_BUFFER, POINT, ((GlBuffer) Shine.get().fleet()).handle);
		if (texture == 0) {
			texture = GL11C.glGenTextures();
		}
		// игра помнит, что привязала сама, и об этом ей знать незачем: её место возвращается на место
		GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + UNIT);
		GL11C.glBindTexture(GL31C.GL_TEXTURE_BUFFER, texture);
		if (shown != light) {
			GL31C.glTexBuffer(GL31C.GL_TEXTURE_BUFFER, GL11C.GL_RGBA8, ((GlBuffer) light).handle);
			shown = light;
		}
		GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + GlStateManager.activeTexture);
	}

	/** Узнаёт, есть ли в программе наш свет, и говорит ей, где его брать. */
	private static int meet(GlProgram<?> program) {
		int place = GL20C.glGetUniformLocation(program.handle(), "DragonflyRegion"), ships = GL31C.glGetUniformBlockIndex(program.handle(), "DragonflyShips");
		if (place < 0 || ships < 0) {
			return -1;
		}
		GL31C.glUniformBlockBinding(program.handle(), ships, POINT);
		GL20C.glUniform1i(GL20C.glGetUniformLocation(program.handle(), "DragonflyLight"), UNIT);
		return place;
	}

	/** Дальше она рисует эту область: вот её угол в мире. */
	public static void region(int x, int y, int z) {
		if (region >= 0) {
			Shine.get().region(region, x, y, z);
		}
	}

	/** Sodium собирает всё заново. */
	public void close() {
		for (GlProgram<?> program : programs.values()) {
			if (program != null) {
				program.delete();
			}
		}
		programs.clear();
		regions.clear();
	}
}
