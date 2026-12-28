package dev.dragonfly.cookbook;

import com.mojang.serialization.Codec;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Blueprint;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.ConstructData;
import dev.dragonfly.api.ConstructEvents;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Рецепт: метеорит. {@code /cookbook meteor} роняет его туда, куда смотришь. */
public final class Meteor {
	//region meteor
	/** Не остыл ли он ещё: взрывается только первый удар. */
	private static final ConstructData<Boolean> HOT = ConstructData.create(Cookbook.id("hot"), Codec.BOOL, false);

	/** Зажигает его в небе так, чтобы упал он сюда. */
	public static Construct fall(ServerLevel level, Vec3 target) throws AssemblyException {
		Blueprint ball = new Blueprint();
		for (BlockPos at : BlockPos.betweenClosed(-2, -2, -2, 2, 2, 2)) {
			if (at.distSqr(BlockPos.ZERO) <= 6) {
				ball.set(at, (at.equals(BlockPos.ZERO) ? Blocks.RAW_IRON_BLOCK : Blocks.MAGMA_BLOCK).defaultBlockState());
			}
		}
		// лететь ему две секунды, и всё это время тяготение прибавляет: откуда бросить, чтобы попасть, считают как в учебнике
		Vec3 speed = new Vec3(25, -55, 12);
		Construct meteor = Construct.build(level, ball, target.subtract(speed.scale(2)).add(0, 9.81 * 2 * 2 / 2, 0));
		meteor.set(HOT, true);
		meteor.body().setVelocity(speed);
		meteor.body().setSpin(new Vec3(90, 40, 0));
		return meteor;
	}

	public static void register() {
		ConstructEvents.HIT.register(hit -> {
			// ударов в мире много, поэтому сначала — то, что проверить дешевле
			if (hit.speed() < 10) {
				return;
			}
			for (Construct one : hit.constructs()) {
				if (one.get(HOT)) {
					one.set(HOT, false);
					Vec3 at = hit.point();
					hit.level().explode(null, at.x, at.y, at.z, CookbookSettings.METEOR.get(), Level.ExplosionInteraction.TNT);
				}
			}
		});
		//endregion
		CommandRegistrationCallback.EVENT.register((dispatcher, access, side) -> dispatcher.register(Commands.literal("cookbook").then(Commands.literal("meteor")
				.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).executes(c -> {
					try {
						fall(c.getSource().getLevel(), c.getSource().getPlayerOrException().pick(128, 1, false).getLocation());
						return 1;
					} catch (AssemblyException refused) {
						c.getSource().sendFailure(refused.reason());
						return 0;
					}
				}))));
	}

	private Meteor() {
	}
}
