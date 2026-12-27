package dev.dragonfly.client.iris;

import com.mojang.blaze3d.shaders.ShaderType;
import dev.dragonfly.client.light.ShipLight;
import dev.dragonfly.client.sodium.SodiumLight;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.irisshaders.iris.pipeline.programs.SodiumPrograms.Pass;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import org.jspecify.annotations.Nullable;

/**
 * Шейдеры мира из шейдер-пака, в которые вставлены места, свет и маска воды конструкций: то же самое, что у Sodium. Сам пак ничего о них не
 * знает: для него корабль — такие же блоки, как земля.
 */
public final class PackShader {
	/** Где середина блока, вершине говорит чужое поле, а поворачивать его приходится вместе с кораблём. */
	private static final Pattern MIDDLE = Pattern.compile("\\bin\\s+(vec[34])\\s+at_midBlock\\s*;"), MIDDLES = Pattern.compile("\\bat_midBlock\\b");
	/** Объявлена нормаль у Iris всегда, а известна, только если пак о ней спрашивал. */
	private static final Pattern NORMAL = Pattern.compile("\\birs_Normal\\s*=");

	private PackShader() {
	}

	/**
	 * Чем можно заменить шейдеры этого прохода: сначала то, что лучше. Если ничего из этого не соберётся, останутся прежние.
	 *
	 * @param theirs тексты пака, уже переделанные Iris под вершины Sodium
	 */
	public static List<Map<PatchShaderType, String>> ours(Pass pass, Map<PatchShaderType, String> theirs) {
		int hold = switch (pass) {
			case TERRAIN_CUTOUT -> ShipLight.SOFT;
			case TRANSLUCENT -> ShipLight.FLUID;
			default -> 0;
		};
		boolean shadow = pass == Pass.SHADOW || pass == Pass.SHADOW_CUTOUT || pass == Pass.SHADOW_TRANS;
		return each(theirs, shadow, hold == 0 ? new int[] {0} : new int[] {hold, 0});
	}

	/** То же для камня, пока рядом с каким-нибудь корпусом лава: она в одном слое с ним, а внутри корпуса её видно быть не должно. */
	public static List<Map<PatchShaderType, String>> dry(Map<PatchShaderType, String> theirs) {
		return each(theirs, false, ShipLight.FLUID);
	}

	/** @param holds чего из этого слоя не видно внутри корпуса; 0 — видно всё */
	private static List<Map<PatchShaderType, String>> each(Map<PatchShaderType, String> theirs, boolean shadow, int... holds) {
		// шейдер между вершинами и точками наших пометок не передаст
		boolean straight = theirs.get(PatchShaderType.GEOMETRY) == null && theirs.get(PatchShaderType.TESS_CONTROL) == null && theirs.get(PatchShaderType.TESS_EVAL) == null;
		List<Map<PatchShaderType, String>> all = new ArrayList<>();
		for (int hold : holds) {
			Map<PatchShaderType, String> next = hold == 0 || straight ? insert(theirs, shadow, hold) : null;
			if (next != null) {
				all.add(next);
			}
		}
		return all;
	}

	private static @Nullable Map<PatchShaderType, String> insert(Map<PatchShaderType, String> theirs, boolean shadow, int hold) {
		Map<PatchShaderType, String> next = new EnumMap<>(theirs);
		StringBuilder marks = new StringBuilder("#define DRAGONFLY_PACK\n").append(shadow ? "#define DRAGONFLY_SHADOW\n" : "");
		String vertex = theirs.get(PatchShaderType.VERTEX), point = theirs.get(PatchShaderType.FRAGMENT);
		Matcher middle = vertex == null ? null : MIDDLE.matcher(vertex);
		if (middle != null && middle.find()) {
			vertex = vertex.substring(0, middle.end()) + ' ' + middle.group(1) + " dragonfly_middle = at_midBlock;" + MIDDLES.matcher(vertex.substring(middle.end())).replaceAll("dragonfly_middle");
			marks.append("#define DRAGONFLY_MIDDLE\n");
		}
		if (vertex != null && NORMAL.matcher(vertex).find()) {
			marks.append("#define DRAGONFLY_NORMAL\n");
		}
		vertex = SodiumLight.insert(vertex, ShaderType.VERTEX, hold, marks.toString());
		point = hold == 0 ? point : SodiumLight.insert(point, ShaderType.FRAGMENT, hold, marks.toString());
		if (vertex == null || point == null) {
			return null;
		}
		next.put(PatchShaderType.VERTEX, vertex);
		next.put(PatchShaderType.FRAGMENT, point);
		return next;
	}
}
