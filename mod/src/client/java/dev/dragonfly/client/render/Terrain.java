package dev.dragonfly.client.render;

import dev.dragonfly.client.mixin.ViewAreaAccessor;
import dev.dragonfly.client.sodium.SodiumTerrain;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.renderer.ViewArea;
import org.jspecify.annotations.Nullable;

/** Кто рисует мир — сама игра или Sodium — и какие у него секции. */
@FunctionalInterface
public interface Terrain {
	/** Рисует ли мир Sodium. Конструкции тогда рисуются следом за ним, а не вместе с секциями игры: их у него нет. */
	boolean SODIUM = FabricLoader.getInstance().isModLoaded("sodium");

	/** Секция этого места; {@code null} — его здесь не рисуют. */
	@Nullable Ground at(long node);

	static Terrain of(ViewArea area) {
		return SODIUM ? SodiumTerrain::at : node -> (Ground) ((ViewAreaAccessor) area).dragonfly$section(node);
	}
}
