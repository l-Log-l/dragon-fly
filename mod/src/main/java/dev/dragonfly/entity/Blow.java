package dev.dragonfly.entity;

import dev.dragonfly.DragonFly;
import dev.dragonfly.Rules;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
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
 * Во что существу обходится удар. Правило одно: стена, налетевшая со скоростью v, ранит так же, как падение на неё с той же
 * скоростью. Поэтому сила любого удара меряется высотой, а дальше считает сама игра.
 */
final class Blow {
	/** Сбит конструкцией. */
	static final ResourceKey<DamageType> IMPACT = ResourceKey.create(Registries.DAMAGE_TYPE, DragonFly.id("impact"));
	/** Сбит конструкцией, которую бросил игрок. */
	static final ResourceKey<DamageType> HURLED = ResourceKey.create(Registries.DAMAGE_TYPE, DragonFly.id("hurled"));
	/** Налетел на преграду сам: его несло. */
	static final ResourceKey<DamageType> CRASH = ResourceKey.create(Registries.DAMAGE_TYPE, DragonFly.id("crash"));

	/** Удвоенное тяготение у существ, блоков/с²: упавший с высоты h набирает v² = 64·h. */
	private static final double FALLING = 64;
	private static final double TICKS = 20;
	/** С такой высоты падать ещё не больно, блоков. */
	private static final double SAFE = 3;
	/** Тише этого удара игра не заметит: ни звука, ни следа на грядке. Блоков высоты. */
	private static final double FAINT = 0.5;

	private Blow() {
	}

	/** Упав с какой высоты, набирают такую скорость. {@code speed} — блоков за тик. */
	private static double height(double speed) {
		double fast = Math.max(speed, 0) * TICKS;
		return fast * fast / FALLING;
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
	 * Удар сменил скорость существа на {@code push} блоков за тик. Достаётся и ему, и всем, кто на нём.
	 *
	 * @param wall чья это стена; {@code null} — рельеф
	 * @param flew несло само существо, а не стену
	 */
	static void hurt(ServerLevel level, Entity struck, @Nullable Construct wall, boolean flew, double push) {
		int damage = Mth.floor(height(push) + 1e-6 - SAFE);
		if (damage <= 0 || !level.getGameRules().get(Rules.HURT) || !flew && wall != null && wall.carried()) {
			return;
		}
		ServerPlayer thrower = !flew && wall instanceof ServerConstruct ship ? ServerConstructs.of(level).grips().thrower(ship) : null;
		hurt(level, struck, flew ? CRASH : IMPACT, thrower, damage);
		struck.getIndirectPassengers().forEach(passenger -> hurt(level, passenger, flew ? CRASH : IMPACT, thrower, damage));
	}

	private static void hurt(ServerLevel level, Entity struck, ResourceKey<DamageType> how, @Nullable ServerPlayer thrower, int damage) {
		// уронил на себя — винить некого
		boolean blamed = thrower != null && thrower != struck;
		DamageSource source = new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(blamed ? HURLED : how), null, blamed ? thrower : null);
		if (struck instanceof LivingEntity living) {
			LivingEntity.Fallsounds sounds = living.getFallSounds();
			if (living.hurtServer(level, source, damage)) {
				level.playSound(null, living.getX(), living.getY(), living.getZ(), damage > 4 ? sounds.big() : sounds.small(), living.getSoundSource(), 1, 1);
			}
		} else if (struck instanceof VehicleEntity) {
			struck.hurtServer(level, source, damage);
		}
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
