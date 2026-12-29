package dev.dragonfly.block;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Как файлы датапаков называют блоки и кто из них прав, если говорят об одном и том же. */
public final class Named {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/data");

	private Named() {
	}

	/** Сначала файлы самого мода, потом остальные по имени: сказанное позже важнее. */
	public static <T> List<Map.Entry<Identifier, T>> inOrder(Map<Identifier, T> files) {
		Comparator<Identifier> order = Comparator.comparing((Identifier file) -> !file.getNamespace().equals("dragonfly")).thenComparing(Comparator.naturalOrder());
		return files.entrySet().stream().sorted(Map.Entry.comparingByKey(order)).toList();
	}

	/** Это тег, а не имя: имя важнее, в каком бы файле оно ни стояло. */
	public static boolean tag(String name) {
		return name.startsWith("#");
	}

	/** Блоки с этим именем или тегом. Их может и не быть: файл написан для мода, который не установлен. Звать, когда теги уже на месте. */
	public static void each(String name, Consumer<Block> then) {
		boolean tag = tag(name);
		Identifier id = Identifier.tryParse(tag ? name.substring(1) : name);
		if (id == null) {
			LOG.warn("Непонятное имя блока «{}»", name);
		} else if (tag) {
			for (Holder<Block> block : BuiltInRegistries.BLOCK.getTagOrEmpty(TagKey.create(Registries.BLOCK, id))) {
				then.accept(block.value());
			}
		} else {
			BuiltInRegistries.BLOCK.getOptional(id).ifPresent(then);
		}
	}
}
