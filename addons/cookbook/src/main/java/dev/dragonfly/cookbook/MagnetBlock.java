package dev.dragonfly.cookbook;

import dev.dragonfly.api.Construct;
import dev.dragonfly.api.physics.Hook;
import dev.dragonfly.api.physics.Joint;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Рецепт: магнит. Притягивает железо, которое видит перед собой, и держит, пока есть сигнал. */
public final class MagnetBlock extends MachineBlock {
	static final TagKey<Block> MAGNETIC = TagKey.create(Registries.BLOCK, Cookbook.id("magnetic"));
	/** Н на единицу сигнала. При полном удержит почти четыре железных блока. */
	private static final double FORCE = 20_000;
	private static final double REACH = 6;

	MagnetBlock(Properties properties) {
		super(properties);
	}

	//region magnet
	@Override
	int work(ServerLevel level, BlockPos pos, Direction way, int signal) {
		Joint grip = Joint.at(level, pos).stream().filter(one -> pos.equals(one.a().pos())).findFirst().orElse(null);
		if (signal == 0) {
			if (grip != null) {
				grip.remove();
			}
			return 0;
		}
		if (grip != null) {
			return 0;
		}
		Construct ship = Construct.at(level, pos);
		// дальше — в мире: магнит и железо могут быть на разных кораблях
		Vec3 face = Construct.toWorld(level, Vec3.atCenterOf(pos).relative(way, 0.501));
		Vec3 look = ship == null ? way.getUnitVec3() : ship.turnToWorld(way);
		// обычный луч игры видит и корабли: точка встречи — в мире, а блок — тот самый, во дворе
		BlockHitResult hit = level.clip(new ClipContext(face, face.add(look.scale(REACH)),
				ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
		Construct prey = Construct.at(level, hit.getBlockPos());
		if (prey == null || prey == ship || !level.getBlockState(hit.getBlockPos()).is(MAGNETIC)) {
			return 2;
		}
		double gap = hit.getLocation().distanceTo(face);
		Vec3 drift = prey.velocityAt(face).subtract(ship == null ? Vec3.ZERO : ship.velocityAt(face));
		if (gap < 0.1 && drift.length() < 0.5) {
			// прилипло. Схвати он железо на лету, остановить его пришлось бы за один тик, и сварка бы лопнула
			Joint.weld(Hook.block(pos, way), Hook.block(hit.getBlockPos())).strength(signal * FORCE).add(level);
			return 0;
		}
		// чем ближе, тем сильнее. Но лёгкое не швырять и тяжёлое не разгонять: с размаху железо разбило бы сам магнит
		double force = drift.dot(look) < -3 ? 0 : Math.min(signal * FORCE * (1 - gap / REACH), prey.body().mass() * 40);
		Vec3 pull = look.scale(-force);
		prey.body().applyForce(pull, hit.getLocation());
		if (ship != null) {
			// с какой силой он тянет, с такой же тянут и его
			ship.body().applyForce(pull.reverse(), face);
		}
		return 1;
	}
	//endregion
}
