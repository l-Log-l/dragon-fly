package dev.dragonfly.client.settings;

import dev.dragonfly.Tuning;
import dev.dragonfly.block.Materials;
import dev.dragonfly.client.sound.Studio;
import dev.dragonfly.net.QuakePayload;
import dev.dragonfly.settings.Entry;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** Громкость и эхо выбирают на слух: сменил — и рядом падает каменная глыба. */
final class Sample {
	/** Кубометр камня с шести блоков: столько энергии у него перед самой землёй, Дж. */
	private static final float ENERGY = 6e4F, MASS = 1000;

	private Sample() {
	}

	/** Звук не должен опоздать, а в главном меню нет и мира, который рассказал бы, из чего блоки. */
	static void prepare() {
		Materials.prepare();
		Studio.get().warm(Minecraft.getInstance());
	}

	static void play(Entry<?> entry) {
		boolean echo = entry.id().equals(Tuning.ECHO.id());
		if (echo || entry.id().equals(Tuning.VOLUME.id())) {
			BlockState stone = Blocks.STONE.defaultBlockState();
			// чем эхо отличается, слышно в пещере
			Studio.get().show(Minecraft.getInstance(), new QuakePayload(0, Vec3.ZERO, new Vector3f(0, 1, 0), ENERGY, MASS, stone, stone, 0), echo);
		}
	}
}
