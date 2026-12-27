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

	/**
	 * Что из нашего нашлось в программе.
	 *
	 * @param region где у неё лежит область, которую она рисует; −1 — программа не наша
	 * @param lit    нужен ли ей свет конструкций: теням — нет
	 */
	private record Met(int region, boolean lit) {
	}

	/** Место метки среди битов вершины: см. {@link #mark}. */
	public static final int MARK = 31 << 3;

	/** Что вставить в шейдер, который Sodium сейчас собирает; {@code null} — ничего. */
	private static @Nullable Kind inserting;
	/** Чем сейчас рисуют. */
	private static Met met = new Met(-1, false);

	/** Свет конструкций и места их секций: как буферы, которые шейдер читает, будто картинку. */
	private static final Window LIGHT_WINDOW = new Window(LIGHT, GL11C.GL_RGBA8), PARTS_WINDOW = new Window(PARTS, GL30C.GL_RGBA32I);

	private final Function<ChunkShaderOptions, GlProgram<ChunkShaderInterface>> sodium;
	/** {@code null} — такая не собралась. */
	private final Map<Kind, @Nullable GlProgram<ChunkShaderInterface>> programs = new HashMap<>();
	/** Программы, с которыми уже знакомы: и свои, и шейдер-пака. */
	private final Map<GlProgram<?>, Met> known = new WeakHashMap<>();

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
		String text = insert(shader.src(), type == ShaderType.VERTEX ? com.mojang.blaze3d.shaders.ShaderType.VERTEX : com.mojang.blaze3d.shaders.ShaderType.FRAGMENT, kind.hold, "");
		if (text == null) {
			throw new IllegalStateException("Наш свет в шейдер Sodium не вставился");
		}
		return new ShaderParser.ParsedShader(text, shader.includeIds());
	}

	/**
	 * Вставляет наше в шейдер мира, который рисует секции Sodium, — его самого или шейдер-пака.
	 *
	 * @param hold  как у {@link Kind}
	 * @param marks что ещё объявить перед нашим текстом
	 * @return {@code null} — вставить некуда или нечего
	 */
	public static @Nullable String insert(@Nullable String theirs, com.mojang.blaze3d.shaders.ShaderType type, int hold, String marks) {
		String ours = Minecraft.getInstance().getShaderManager().getShader(ShipShader.SODIUM, type);
		if (ours != null) {
			StringBuilder all = new StringBuilder(marks);
			Ripple.numbers().forEach((name, value) -> all.append("#define ").append(name).append(' ').append(value.floatValue()).append('\n'));
			if (hold != 0) {
				all.append("#define DRAGONFLY_HOLD ").append(hold).append("\n#define DRAGONFLY_FLUID ").append(ShipLight.FLUID).append('\n');
			}
			ours = all + ours;
		}
		return ShipShader.insert(theirs, ours, "Sodium, " + type.getName());
	}

	/** Этой программой сейчас будут рисовать. */
	public void use(GlProgram<?> program) {
		met = known.computeIfAbsent(program, SodiumLight::meet);
		if (met.lit) {
			GL31C.glBindBufferBase(GL31C.GL_UNIFORM_BUFFER, POINT, ((GlBuffer) Shine.get().fleet()).handle);
			LIGHT_WINDOW.open(Shine.get().light());
		}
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

		/** @param buffer {@code null} — показывать пока нечего, и никто сюда не посмотрит */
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
			// игра помнит, что привязала сама, и об этом ей знать незачем: её место возвращается на место
			GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + GlStateManager.activeTexture);
		}
	}

	/** Узнаёт, есть ли в программе наше, и говорит ей, где это брать. */
	private static Met meet(GlProgram<?> program) {
		int place = GL20C.glGetUniformLocation(program.handle(), "DragonflyRegion"), ships = GL31C.glGetUniformBlockIndex(program.handle(), "DragonflyShips");
		if (place < 0) {
			return new Met(-1, false);
		}
		GL20C.glUniform1i(GL20C.glGetUniformLocation(program.handle(), "DragonflyParts"), PARTS);
		if (ships < 0) {
			return new Met(place, false);
		}
		GL31C.glUniformBlockBinding(program.handle(), ships, POINT);
		GL20C.glUniform1i(GL20C.glGetUniformLocation(program.handle(), "DragonflyLight"), LIGHT);
		return new Met(place, true);
	}

	/** Дальше она рисует эту область: вот её угол в мире. */
	public static void region(int x, int y, int z) {
		if (met.lit) {
			Shine.get().region(met.region, x, y, z);
		} else if (met.region >= 0) {
			GL20C.glUniform4i(met.region, 0, 0, 0, -1);
		}
	}

	/**
	 * Дальше она рисует секции конструкций.
	 *
	 * @param places записи обо всех, кого видно
	 * @return {@code false} — программа не наша, и мест их не знает
	 */
	static boolean ships(GpuBuffer places) {
		if (met.region < 0) {
			return false;
		}
		PARTS_WINDOW.open(places);
		return true;
	}

	/** Дальше — те из них, чьи записи начинаются здесь. */
	static void crew(int first) {
		GL20C.glUniform4i(met.region, first, 0, 0, -2);
	}

	/**
	 * Метка для шейдера в тех битах вершины, которых Sodium не читает.
	 *
	 * @param side   куда смотрит грань
	 * @param shaded затенена ли она по этой стороне
	 * @param glows  светится ли она сама, как магма: по свету этого не узнать, у светокамня под открытым небом он такой же
	 */
	public static int mark(ModelQuadFacing side, boolean shaded, boolean glows) {
		return (side == ModelQuadFacing.UNASSIGNED ? 0 : side.ordinal() + 1) << 3 | (shaded ? 0 : 64) | (glows ? 128 : 0);
	}

	/** Sodium собирает всё заново. */
	public void close() {
		for (GlProgram<?> program : programs.values()) {
			if (program != null) {
				program.delete();
			}
		}
		programs.clear();
		known.clear();
	}
}
