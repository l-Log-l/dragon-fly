package dev.dragonfly.gametest;

import dev.dragonfly.api.Embodied;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.cow.Cow;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;

/** Истукан с точным телом, как у сущности из аддона: снизу каменный, а шапка глиняная и под грузом мнётся. */
final class Idol extends Cow implements Embodied {
	/** Высота каменной части; смятая до конца шапка. */
	static final double STONE = 1, FLAT = 0.1;
	private static final double FIRM = 1_000_000, SOFT = 3_000;

	/** Высота шапки сейчас. */
	double cap = 0.6;
	private final Vec3[] loads = {Vec3.ZERO, Vec3.ZERO};

	Idol(ServerLevel level, Vec3 at) {
		super(EntityType.COW, level);
		setNoAi(true);
		snapTo(at);
		level.addFreshEntity(this);
	}

	/** Сила, с которой давят на него всего, Н. */
	Vec3 load() {
		return loads[0].add(loads[1]);
	}

	@Override
	public List<Limb> limbs() {
		return List.of(limb(0, STONE, FIRM), limb(STONE, cap, cap > FLAT ? SOFT : FIRM));
	}

	private Limb limb(double from, double tall, double strong) {
		Vec3 might = new Vec3(strong, strong, strong);
		return new Limb(List.of(new AABB(-0.4, 0, -0.4, 0.4, tall, 0.4)), position().add(0, from, 0), new Quaterniond(), Vec3.ZERO, 100, might.reverse(), might);
	}

	@Override
	public void pressed(int limb, Vec3 load, Vec3 strayed) {
		loads[limb] = load;
		if (limb == 1) {
			cap = Math.max(FLAT, cap + Math.min(0, strayed.y));
		}
	}

	@Override
	public boolean rooted() {
		return true;
	}
}
