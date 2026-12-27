package dev.dragonfly.client.sodium;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.opengl.GlBuffer;
import com.mojang.blaze3d.opengl.GlStateManager;
import dev.dragonfly.client.Ripple;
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
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderInterface;
import net.caffeinemc.mods.sodium.client.render.chunk.shader.ChunkShaderOptions;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.Nullable;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL31C;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Свет конструкций в мире, который рисует Sodium. Программы собирает он сам и из своих шейдеров, а мод только вставляет в них свет, маску
 * воды и места секций самих конструкций. Рисуют ими, лишь пока в кадре есть конструкции.
 */
public final class SodiumLight {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/light");
	/** Последние места, какие есть у видеокарты: первые заняты игрой, Sodium и шейдер-паками. */
	private static final int LIGHT = GL11C.glGetInteger(GL20C.GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS) - 1, PARTS = LIGHT - 1, POINT = GL11C.glGetInteger(GL31C.GL_MAX_UNIFORM_BUFFER_BINDINGS) - 1;

	/** @param hold чего из этого слоя не видно внутри корпуса: как у {@link ShipShader} */
	private record Kind(ChunkShaderOptions options, int hold) {
	}

	/** Что вставить в шейдер, который Sodium сейчас собирает; {@code null} — ничего. */
	private static @Nullable Kind inserting;
	/** Где у нынешней программы лежит область, которую она рисует; −1 — программа не наша. */
	private static int region = -1;

	/** Свет конструкций и места их секций: как буферы, которые шейдер читает, будто картинку. */
	private static final Window LIGHT_WINDOW = new Window(LIGHT, GL11C.GL_RGBA8), PARTS_WINDOW = new Window(PARTS, GL30C.GL_RGBA32I);
	private static @Nullable GpuBuffer parts;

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
		if (ours != null) {
			StringBuilder numbers = new StringBuilder();
			Ripple.numbers().forEach((name, value) -> numbers.append("#define ").append(name).append(' ').append(value.floatValue()).append('\n'));
			if (kind.hold != 0) {
				numbers.append("#define DRAGONFLY_HOLD ").append(kind.hold).append("\n#define DRAGONFLY_FLUID ").append(ShipLight.FLUID).append('\n');
			}
			ours = numbers + ours;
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
		GL31C.glBindBufferBase(GL31C.GL_UNIFORM_BUFFER, POINT, ((GlBuffer) Shine.get().fleet()).handle);
		// игра помнит, что привязала сама, и об этом ей знать незачем: её место возвращается на место
		LIGHT_WINDOW.open(Shine.get().light());
		PARTS_WINDOW.open(parts);
		GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + GlStateManager.activeTexture);
	}

	/** Буфер, который шейдер читает, будто картинку. */
	private static final class Window {
		private final int unit, format;
		private int texture;
		private @Nullable GpuBuffer shown;

		Window(int unit, int format) {
			this.unit = unit;
			this.format = format;
		}

		void open(@Nullable GpuBuffer buffer) {
			if (buffer == null) {
				return;
			}
			if (texture == 0) {
				texture = GL11C.glGenTextures();
			}
			GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + unit);
			GL11C.glBindTexture(GL31C.GL_TEXTURE_BUFFER, texture);
			if (shown != buffer) {
				GL31C.glTexBuffer(GL31C.GL_TEXTURE_BUFFER, format, ((GlBuffer) buffer).handle);
				shown = buffer;
			}
		}
	}

	/** Узнаёт, есть ли в программе наш свет, и говорит ей, где его брать. */
	private static int meet(GlProgram<?> program) {
		int place = GL20C.glGetUniformLocation(program.handle(), "DragonflyRegion"), ships = GL31C.glGetUniformBlockIndex(program.handle(), "DragonflyShips");
		if (place < 0 || ships < 0) {
			return -1;
		}
		GL31C.glUniformBlockBinding(program.handle(), ships, POINT);
		GL20C.glUniform1i(GL20C.glGetUniformLocation(program.handle(), "DragonflyLight"), LIGHT);
		GL20C.glUniform1i(GL20C.glGetUniformLocation(program.handle(), "DragonflyParts"), PARTS);
		return place;
	}

	/** Дальше она рисует эту область: вот её угол в мире. */
	public static void region(int x, int y, int z) {
		if (region >= 0) {
			Shine.get().region(region, x, y, z);
		}
	}

	/** Где в этом кадре стоят секции конструкций; {@code null} — буфера больше нет. */
	static void parts(@Nullable GpuBuffer places) {
		parts = places;
	}

	/**
	 * Дальше она рисует секции конструкций.
	 *
	 * @param first где начинаются записи о них
	 * @return {@code false} — программа не наша, и мест их не знает
	 */
	static boolean ships(int first) {
		if (region < 0) {
			return false;
		}
		GL20C.glUniform4i(region, first, 0, 0, -2);
		return true;
	}

	/**
	 * Метка для шейдера в тех битах вершины, которых Sodium не читает.
	 *
	 * @param side   куда смотрит грань
	 * @param shaded затенена ли она по этой стороне
	 */
	public static int mark(ModelQuadFacing side, boolean shaded) {
		return (side == ModelQuadFacing.UNASSIGNED ? 0 : side.ordinal() + 1) << 3 | (shaded ? 0 : 64);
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
