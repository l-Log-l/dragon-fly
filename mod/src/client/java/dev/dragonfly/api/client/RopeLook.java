package dev.dragonfly.api.client;

import dev.dragonfly.client.rope.ClientRopes;
import java.util.List;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/**
 * Свой вид верёвки: цепь, трос, лиана. Где она идёт, как провисает и огибает углы, решает основа, а нарисует мод.
 *
 * <pre>{@code
 * // в общем коде
 * Rope.tie(a, b).look(CHAIN).add(level);
 * // в onInitializeClient
 * RopeLook.register(CHAIN, (scene, path, bright) -> { … });
 * }</pre>
 */
@FunctionalInterface
public interface RopeLook {
	/** Звать из {@code onInitializeClient}. Чьего вида никто не назвал, та выглядит обычной. */
	static void register(Identifier id, RopeLook look) {
		ClientRopes.look(id, look);
	}

	/**
	 * Нарисовать одну. Зовут каждый кадр о каждой, которая в нём видна, и об обрывках лопнувшей.
	 *
	 * @param path   где она идёт в мире: точки через полблока и чаще. Место каждой — {@link Scene#at(Vec3, java.util.function.Consumer)}
	 * @param bright она под прицелом: выделить
	 */
	void draw(Scene scene, List<Vec3> path, boolean bright);
}
