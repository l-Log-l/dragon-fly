package dev.dragonfly.construct;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Взрыв толкает конструкции так же, как существ: у самого взрыва сильнее всего, в двух радиусах от него — уже никак, а за стеной тихо.
 * Давит он на каждую грань, которую из него видно, поэтому плот подбросит плашмя, а лодку, рванувшую с борта, развернёт.
 */
public final class Blast {
	/** Импульс на блок² у самого взрыва, кг·блок/с: с таким человек — 70 кг, 0,6×1,8 блока — отлетает на блок за тик, как и в игре. */
	static final double POWER = 70 * 20 / (0.6 * 1.8);
	/** Дальше этого граней не ищем, каким бы ни был взрыв, блоков. */
	private static final double FAR = 24;
	/** Сколько лучей решают, закрыт ли взрыв кораблём со всех сторон. */
	private static final int AROUND = 200;
	private static final double TURN = Math.PI * (3 - Math.sqrt(5)), SKIN = 1e-3;

	private final ServerLevel level;
	private final Vec3 center;
	private final double reach;
	private final List<ServerConstruct> near;

	private Blast(ServerLevel level, Vec3 center, float radius) {
		this.level = level;
		this.center = center;
		reach = Math.min(2 * radius, FAR);
		near = ServerConstructs.of(level).near(new AABB(center, center).inflate(reach));
	}

	/** @param strength во сколько раз этот взрыв толкает сильнее обычного: у ветряного заряда — 1,22 */
	public static void push(ServerLevel level, Vec3 center, float radius, double strength) {
		Blast blast = new Blast(level, center, radius);
		for (ServerConstruct ship : blast.near) {
			blast.push(ship, POWER * strength, 2 * radius);
		}
	}

	private void push(ServerConstruct ship, double power, double fade) {
		Vec3 from = ship.frame().in(center.x, center.y, center.z);
		double open = open(ship, from);
		if (open == 0) {
			return;
		}
		// силы на грани, которые смотрят в одну сторону, складываются в одну: она приложена в их общей середине
		double[] sums = new double[6];
		Vec3[] middles = new Vec3[6];
		AABB box = ship.box();
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		for (int x = (int) Math.max(box.minX, Mth.floor(from.x - reach)); x < box.maxX && x <= from.x + reach; x++) {
			for (int z = (int) Math.max(box.minZ, Mth.floor(from.z - reach)); z < box.maxZ && z <= from.z + reach; z++) {
				for (int y = (int) Math.max(box.minY, Mth.floor(from.y - reach)); y < box.maxY && y <= from.y + reach; y++) {
					pos.setWithOffset(ship.zero, x, y, z);
					BlockState state = level.getBlockState(pos);
					if (!state.blocksMotion()) {
						continue;
					}
					var shape = state.getCollisionShape(level, pos);
					if (shape.isEmpty()) {
						continue;
					}
					AABB body = shape.bounds().move(x, y, z);
					for (Direction.Axis axis : Direction.Axis.VALUES) {
						double at = from.get(axis);
						Direction side = at > body.max(axis) ? axis.getPositive() : at < body.min(axis) ? axis.getNegative() : null;
						if (side == null || covered(pos.relative(side))) {
							continue;
						}
						Vec3 middle = body.getCenter();
						middle = middle.with(axis, side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? body.max(axis) : body.min(axis));
						double far = middle.distanceTo(from);
						if (far < reach && seen(ship.frame().out(middle.x, middle.y, middle.z), far)) {
							double size = body.getXsize() * body.getYsize() * body.getZsize() / (body.max(axis) - body.min(axis));
							double push = power * open * (1 - far / fade) * size;
							int index = side.get3DDataValue();
							middles[index] = middles[index] == null ? middle.scale(push) : middles[index].add(middle.scale(push));
							sums[index] += push;
						}
					}
				}
			}
		}
		for (Direction side : Direction.values()) {
			double sum = sums[side.get3DDataValue()];
			if (sum > 0) {
				Vec3 middle = middles[side.get3DDataValue()].scale(1 / sum);
				ServerConstructs.of(level).strike(ship, ship.frame().turnOut(side.getUnitVec3().scale(-sum)), ship.frame().out(middle.x, middle.y, middle.z));
			}
		}
	}

	private boolean covered(BlockPos yard) {
		return level.getBlockState(yard).isCollisionShapeFullBlock(level, yard);
	}

	/** Не заслоняет ли это место стена, мира или корабля. */
	private boolean seen(Vec3 place, double far) {
		Vec3 way = place.subtract(center).normalize();
		// блок, внутри которого взорвалось, ему не помеха
		Ray.Stop wall = (state, ray) -> !ray.stuck() && Ray.WALL.at(state, ray);
		if (Ray.of(level, null, center, way).find(0, far - SKIN, wall)) {
			return false;
		}
		for (Construct ship : near) {
			if (Ray.of(level, ship, center, way).find(0, far - SKIN, wall)) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Какая доля толчка достанется кораблю. Взрыв внутри него давит на все стены сразу и сам себя уравновешивает: в закрытой каюте корабль
	 * не сдвинется вовсе, а тянет его только то, что вырвалось наружу.
	 */
	private double open(ServerConstruct ship, Vec3 from) {
		if (!ship.box().contains(from)) {
			return 1;
		}
		double all = ship.box().getSize() * 3;
		int free = 0;
		for (int i = 0; i < AROUND; i++) {
			double up = 1 - 2 * (i + 0.5) / AROUND, aside = Math.sqrt(1 - up * up), turn = i * TURN;
			if (!Ray.of(level, ship, center, new Vec3(aside * Math.cos(turn), up, aside * Math.sin(turn))).find(0, all, (state, ray) -> !ray.stuck() && Ray.WALL.at(state, ray))) {
				free++;
			}
		}
		return Math.min(2.0 * free / AROUND, 1);
	}
}
