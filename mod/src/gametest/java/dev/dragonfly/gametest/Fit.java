package dev.dragonfly.gametest;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Stream;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;
import org.spongepowered.asm.util.Annotations;

/** Все ли вставки в код игры встали на место. Негодную Mixin отбрасывает, оставив строку в журнале, и игра идёт дальше без неё. */
public final class Fit {
	private Fit() {
	}

	/** Каких вставок из этого списка и в каких классах игры нет. */
	public static List<String> missing(String list) {
		MixinEnvironment.getCurrentEnvironment().audit();
		try (InputStream file = Fit.class.getResourceAsStream("/" + list)) {
			JsonObject text = JsonParser.parseReader(new InputStreamReader(file, StandardCharsets.UTF_8)).getAsJsonObject();
			String home = text.get("package").getAsString();
			// мостики к закрытым полям пометки не получают, но без них не собрался бы и сам мод
			return Stream.of("mixins", "client").filter(text::has).flatMap(part -> text.getAsJsonArray(part).asList().stream()).map(JsonElement::getAsString)
					.filter(name -> !name.endsWith("Accessor")).flatMap(name -> targets(home + "." + name).filter(target -> !merged(target, home + "." + name)).map(target -> name + " в " + target)).toList();
		} catch (IOException broken) {
			throw new UncheckedIOException(broken);
		}
	}

	private static Stream<String> targets(String mixin) {
		ClassNode node = new ClassNode();
		try (InputStream bytes = Fit.class.getResourceAsStream("/" + mixin.replace('.', '/') + ".class")) {
			new ClassReader(bytes).accept(node, ClassReader.SKIP_CODE);
		} catch (IOException broken) {
			throw new UncheckedIOException(broken);
		}
		AnnotationNode mark = Annotations.getInvisible(node, Mixin.class);
		// у готового мода имена в targets записаны через косую черту
		return Stream.concat(Annotations.<Type>getValue(mark, "value", true).stream().map(Type::getClassName),
				Annotations.<String>getValue(mark, "targets", true).stream().map(target -> target.replace('/', '.')));
	}

	private static boolean merged(String target, String mixin) {
		try {
			for (Method method : Class.forName(target, false, Fit.class.getClassLoader()).getDeclaredMethods()) {
				MixinMerged mark = method.getAnnotation(MixinMerged.class);
				if (mark != null && mark.mixin().equals(mixin)) {
					return true;
				}
			}
			return false;
		} catch (ClassNotFoundException gone) {
			throw new AssertionError("нет класса " + target, gone);
		}
	}
}
