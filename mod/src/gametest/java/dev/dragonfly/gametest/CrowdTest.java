package dev.dragonfly.gametest;

import static dev.dragonfly.gametest.Shipyard.WIDE;
import static dev.dragonfly.gametest.Shipyard.check;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Тысячи вещей рядом. Сервер, без окна. */
public class CrowdTest {
	/** Обо что стукнется существо, секция теперь знает сама, но ответ обязан быть тот же, что у перебора всех. */
	@GameTest(structure = WIDE, maxTicks = 40)
	public void hard_ones_are_found_without_asking_everyone(GameTestHelper test) {
		ServerLevel level = test.getLevel();
		List<Entity> crowd = new ArrayList<>();
		List<EntityType<?>> kinds = List.of(EntityType.OAK_BOAT, EntityType.SHULKER, EntityType.HAPPY_GHAST, EntityType.MINECART, EntityType.PIG, EntityType.WIND_CHARGE,
			EntityType.BAMBOO_CHEST_RAFT, EntityType.ARMOR_STAND, EntityType.ARROW);
		for (int i = 0; i < 90; i++) {
			Entity one = kinds.get(i % kinds.size()).create(level, EntitySpawnReason.COMMAND);
			crowd.add(settle(test, one));
		}
		int[] asked = {0};
		for (int i = 0; i < 300; i++) {
			// первым делом у любого спрашивают, не наблюдатель ли он: по этому и видно, кого потревожили
			crowd.add(settle(test, new ItemEntity(level, 0, 0, 0, new ItemStack(Items.DIRT, 1 + i % 64)) {
				@Override
				public boolean isSpectator() {
					asked[0]++;
					return super.isSpectator();
				}
			}));
		}
		// пассажир не стукается о свою лодку
		Entity pig = crowd.get(4), boat = crowd.get(0);
		check(test, pig.startRiding(boat, true, false), "свинья не села в лодку");
		int met = 0;
		for (int round = 0; round < 3; round++) {
			for (Entity source : crowd) {
				met += same(test, level, source, source.getBoundingBox().inflate(0.3)) + same(test, level, source, source.getBoundingBox().expandTowards(0, -2, 1));
			}
			for (int i = 0; i < 200; i++) {
				met += same(test, level, null, AABB.ofSize(place(test), 1 + i % 3, 1, 2));
			}
			// переезд в другую секцию и уход из мира
			for (int i = 0; i < crowd.size(); i += 3) {
				settle(test, crowd.get(i));
			}
			for (int i = 7 + round; i < crowd.size(); i += 40) {
				crowd.get(i).discard();
			}
		}
		check(test, met > 200, "столкновений всего %d", met);

		AABB box = AABB.ofSize(place(test), 1, 1, 1), whole = new AABB(test.absoluteVec(Vec3.ZERO), test.absoluteVec(new Vec3(24, 8, 24))).inflate(1);
		Entity item = crowd.get(crowd.size() - 1);
		// время здесь только для сведения: рядом может идти что угодно, и сравнивать микросекунды нельзя
		System.out.printf("ТОЛПА: о ком стукнется вещь, мкс: %.2f, перебором %.2f%n", cost(() -> level.getEntityCollisions(item, box)), cost(() -> every(level, item, box)));
		asked[0] = 0;
		int hard = level.getEntityCollisions(item, whole).size(), few = asked[0];
		check(test, every(level, item, whole).size() == hard, "твёрдых нашлось %d", hard);
		check(test, few == 0 && asked[0] > 200, "о твёрдом спросили у %d вещей, а перебор спрашивает у %d", few, asked[0]);
		crowd.forEach(Entity::discard);
		test.succeed();
	}

	private static Vec3 place(GameTestHelper test) {
		return test.absoluteVec(new Vec3(1 + test.getLevel().random.nextDouble() * 22, 1 + test.getLevel().random.nextDouble() * 6, 1 + test.getLevel().random.nextDouble() * 22));
	}

	private static Entity settle(GameTestHelper test, Entity one) {
		Vec3 at = place(test);
		one.setNoGravity(true);
		one.setPos(at);
		if (one.level().getEntity(one.getId()) == null && !one.isRemoved()) {
			check(test, test.getLevel().addFreshEntity(one), "%s не появляется", one);
		}
		return one;
	}

	private static int same(GameTestHelper test, ServerLevel level, Entity source, AABB box) {
		List<AABB> found = level.getEntityCollisions(source, box).stream().map(VoxelShape::bounds).toList(), all = every(level, source, box);
		check(test, found.size() == all.size(), "%s: нашлось %d, а всего %d", source, found.size(), all.size());
		for (AABB one : all) {
			check(test, found.stream().anyMatch(it -> it.getCenter().distanceTo(one.getCenter()) < 1e-6), "%s: %s пропущено", source, one);
		}
		return all.size();
	}

	/** Как это делает сама игра: спросить каждого. */
	private static List<AABB> every(ServerLevel level, Entity source, AABB box) {
		return level.getEntities(source, box.inflate(1e-7), source == null ? EntitySelector.CAN_BE_COLLIDED_WITH : EntitySelector.NO_SPECTATORS.and(source::canCollideWith))
			.stream().map(Entity::getBoundingBox).toList();
	}

	/** Лучшее из многих, мкс. */
	private static double cost(Supplier<?> work) {
		double best = Double.MAX_VALUE;
		for (int round = 0; round < 200; round++) {
			long start = System.nanoTime();
			for (int i = 0; i < 20; i++) {
				work.get();
			}
			best = Math.min(best, (System.nanoTime() - start) / 20e3);
		}
		return best;
	}
}
