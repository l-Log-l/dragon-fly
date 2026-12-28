package dev.dragonfly.cookbook;

import com.mojang.serialization.Codec;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Blueprint;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.ConstructData;
import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.api.physics.Hook;
import dev.dragonfly.api.physics.Joint;
import dev.dragonfly.api.physics.Motor;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Рецепт: змея. Ног у неё нет: по телу бежит волна, и она ползёт. {@code /cookbook snake} — и она там, куда смотришь. */
public final class Snake {
	//region snake
	/** Которое это звено от головы; меньше нуля — не змея. */
	private static final ConstructData<Integer> LINK = ConstructData.create(Cookbook.id("link"), Codec.INT, -1);

	/** Складывает её на землю: головой на восток, звено за звеном. */
	public static List<Construct> lay(ServerLevel level, Vec3 head, int links) throws AssemblyException {
		List<Construct> snake = new ArrayList<>();
		BlockPos front = null;
		for (int i = 0; i < links; i++) {
			Vec3 at = head.subtract(i, 0, 0);
			BlockState state = (i == 0 ? Blocks.CARVED_PUMPKIN : Blocks.HAY_BLOCK).defaultBlockState();
			Construct link = Construct.build(level, new Blueprint().set(BlockPos.ZERO, state), at);
			link.set(LINK, i);
			BlockPos block = link.toYard(BlockPos.containing(at));
			if (front != null) {
				// сустав — на грани между звеньями: гнётся вверх и вниз
				Joint.hinge(Hook.block(front, Direction.WEST), Hook.block(block), Direction.SOUTH)
						.range(-60, 60).add(level);
			}
			front = block;
			snake.add(link);
		}
		return snake;
	}

	public static void register() {
		ConstructEvents.TICK.register(link -> {
			int number = link.get(LINK);
			if (number < 0) {
				return;
			}
			double time = link.level().getGameTime() / 20.0;
			for (Joint joint : Joint.of(link)) {
				if (Construct.at(link.level(), joint.a().pos()) == link) {
					// мышца тянет сустав к своему месту в волне, а волна бежит от хвоста к голове
					joint.motor(Motor.spring(25 * Math.sin(Math.TAU * (time * 0.8 + number / 6.0)), 5, 1));
				}
			}
		});
	}
	//endregion

	private Snake() {
	}
}
