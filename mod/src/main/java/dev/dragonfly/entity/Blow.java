package dev.dragonfly.entity;

import com.google.common.collect.Lists;
import dev.dragonfly.DragonFly;
import dev.dragonfly.Rules;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Grips;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * Во что существу обходится удар. Правило одно: больно настолько, сколько энергии удар вложил в тело. Меряется она высотой, упав с которой,
 * такое же тело ударилось бы так же, и каждый блок этой высоты — половина сердца, как у игры. Поэтому тяжёлое, что валится сверху, опаснее
 * лёгкого, а быстрой стене свой вес уже не нужен. Первые три блока игра прощает только ногам: тому, кто приземлился сам.
 */
final class Blow {
	/** Сбит конструкцией. */
	static final ResourceKey<DamageType> IMPACT = ResourceKey.create(Registries.DAMAGE_TYPE, DragonFly.id("impact"));
	/** Раздавлен сверху. Как и от наковальни, немного спасает шлем. */
	static final ResourceKey<DamageType> CRUSH = ResourceKey.create(Registries.DAMAGE_TYPE, DragonFly.id("crush"));
	/** Сбит конструкцией, которую бросил игрок. */
	static final ResourceKey<DamageType> HURLED = ResourceKey.create(Registries.DAMAGE_TYPE, DragonFly.id("hurled"));
	/** Налетел на преграду сам: его несло. */
	static final ResourceKey<DamageType> CRASH = ResourceKey.create(Registries.DAMAGE_TYPE, DragonFly.id("crash"));

	/** Удвоенное тяготение у существ, блоков/с²: упавший с высоты h набирает v² = 64·h. */
	private static final double FALLING = 64;
	private static final double TICKS = 20;
	/** Тише этого удара игра не заметит: ни звука, ни следа на грядке. Блоков высоты. */
	private static final double FAINT = 0.5;
	/** На столько высота может недосчитаться из-за округлений, блоков. */
	static final double SLIGHT = 1e-6;

	private Blow() {
	}

	/** Упав с какой высоты, набирают такую скорость. {@code speed} — блоков за тик. */
	private static double height(double speed) {
		double fast = Math.max(speed, 0) * TICKS;
		return fast * fast / FALLING;
	}

	/** Упав с какой высоты, тело такой массы вложит в удар столько энергии. */
	static double height(double energy, double mass) {
		return 2 * energy / (mass * FALLING);
	}

	/**
	 * Существо падало с {@code height}, а опора шла ему навстречу на {@code meets} блоков за тик: с какой высоты такой же удар о
	 * неподвижную. У неподвижной — та же самая высота.
	 */
	static double fallen(double height, double meets) {
		if (meets == 0) {
			return height;
		}
		double same = height(Math.sqrt(FALLING * height) / TICKS + meets);
		return height == 0 && same < FAINT ? 0 : same;
	}

	/**
	 * Движок этого удара не видел: существо было в воздухе или стена — у него же на борту. Они сошлись со скоростью {@code closing}, и на
	 * {@code push} существо сменило свою, блоков за тик: лёгкая стена отлетела и сама, и энергии в ударе было меньше.
	 *
	 * @param wall чья это стена; {@code null} — рельеф
	 * @param flew несло само существо, а не стену
	 */
	static void hurt(ServerLevel level, Entity struck, @Nullable Construct wall, boolean flew, double closing, double push) {
		hurt(level, struck, flew ? null : (ServerConstruct) wall, flew ? CRASH : IMPACT, Mth.floor(height(Math.sqrt(Math.max(closing * push, 0))) + SLIGHT));
	}

	/**
	 * Достаётся и ему, и всем, кто на нём.
	 *
	 * @param wall чья это работа; {@code null} — ничья
	 * @return ранен ли он сам
	 */
	static boolean hurt(ServerLevel level, Entity struck, @Nullable ServerConstruct wall, ResourceKey<DamageType> how, int damage) {
		if (damage <= 0 || !level.getGameRules().get(Rules.HURT)) {
			return false;
		}
		ServerPlayer holder = wall == null ? null : Grips.holder(wall), blamed = wall == null ? null : ServerConstructs.of(level).grips().blamed(wall);
		if (holder != null && struck.getSelfAndPassengers().anyMatch(one -> one == holder)) {
			// тем, что сам держит на луче, себя не ударить
			return false;
		}
		// разбитая лодка тут же всех высадит
		List<Entity> aboard = Lists.newArrayList(struck.getIndirectPassengers());
		boolean hurt = hurt(level, struck, how, blamed, damage);
		aboard.forEach(passenger -> hurt(level, passenger, how, blamed, damage));
		return hurt;
	}

	private static boolean hurt(ServerLevel level, Entity struck, ResourceKey<DamageType> how, @Nullable ServerPlayer by, int damage) {
		// уронил на себя — винить некого
		boolean blamed = by != null && by != struck;
		DamageSource source = new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(blamed ? HURLED : how), null, blamed ? by : null);
		if (struck instanceof LivingEntity living) {
			LivingEntity.Fallsounds sounds = living.getFallSounds();
			boolean hurt = living.hurtServer(level, source, damage);
			if (hurt) {
				level.playSound(null, living.getX(), living.getY(), living.getZ(), damage > 4 ? sounds.big() : sounds.small(), living.getSoundSource(), 1, 1);
			}
			return hurt;
		}
		return struck instanceof VehicleEntity && struck.hurtServer(level, source, damage);
	}

	/** Палуба остановилась, а существо вдавило в неё со скоростью {@code speed}: это падение на блок под ногами, со всеми его свойствами. */
	static void slam(Entity entity, Ride ride, double speed) {
		double height = height(speed);
		BlockPos under = height < FAINT ? null : Support.of(entity, ride);
		// лодка, как и в игре, гасит любое падение
		if (under != null && entity.level() instanceof ServerLevel level && !(entity instanceof AbstractBoat) && level.getGameRules().get(Rules.HURT)
				&& !(ServerConstructs.of(level).get(ride.host) instanceof ServerConstruct deck && deck.carried())) {
			BlockState state = level.getBlockState(under);
			state.getBlock().fallOn(level, state, under, entity, height);
		}
	}
}
