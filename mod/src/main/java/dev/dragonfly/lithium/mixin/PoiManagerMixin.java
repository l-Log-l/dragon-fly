package dev.dragonfly.lithium.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.yard.Yard;
import java.util.Collection;
import java.util.Comparator;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Util;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiSection;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.storage.ChunkIOErrorReporter;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/**
 * Игра любой поиск кроватей, ульев и порталов ведёт через {@code getInSquare}, и о кораблях знает он. Lithium же обходит чанки мира сам, в
 * каждом поиске по-своему. Когда рядом корабль, ищем так, как это делает игра; вдали от кораблей всё остаётся за Lithium.
 */
@Mixin(PoiManager.class)
abstract class PoiManagerMixin extends SectionStorage<PoiSection, PoiSection.Packed> {
	private PoiManagerMixin(SimpleRegionStorage storage, Codec<PoiSection.Packed> codec, Function<PoiSection, PoiSection.Packed> pack,
			BiFunction<PoiSection.Packed, Runnable, PoiSection> unpack, Function<Runnable, PoiSection> factory, RegistryAccess registries,
			ChunkIOErrorReporter errors, LevelHeightAccessor height) {
		super(storage, codec, pack, unpack, factory, registries, errors, height);
	}

	@Shadow
	public abstract Stream<PoiRecord> getInSquare(Predicate<Holder<PoiType>> type, BlockPos center, int radius, PoiManager.Occupancy occupancy);

	@Unique
	private boolean dragonfly$ships(BlockPos center, int radius) {
		Constructs<?> ships = levelHeightAccessor instanceof Level level ? Constructs.of(level) : null;
		return ships != null && !ships.isEmpty() && (Yard.contains(center) || ships.touches(new AABB(center.getX() - radius, levelHeightAccessor.getMinY(), center.getZ() - radius,
				center.getX() + radius + 1, levelHeightAccessor.getMaxY() + 1, center.getZ() + radius + 1)));
	}

	@Unique
	private Stream<PoiRecord> dragonfly$around(Predicate<Holder<PoiType>> type, @Nullable Predicate<BlockPos> place, BlockPos center, int radius, PoiManager.Occupancy occupancy) {
		double far = (double) radius * radius;
		return getInSquare(type, center, radius, occupancy).filter(one -> one.getPos().distSqr(center) <= far && (place == null || place.test(one.getPos())));
	}

	@Unique
	private static Comparator<PoiRecord> dragonfly$nearest(BlockPos center) {
		return Comparator.comparingDouble(one -> one.getPos().distSqr(center));
	}

	@WrapMethod(method = "getInRange")
	private Stream<PoiRecord> dragonfly$all(Predicate<Holder<PoiType>> type, BlockPos center, int radius, PoiManager.Occupancy occupancy, Operation<Stream<PoiRecord>> original) {
		return dragonfly$ships(center, radius) ? dragonfly$around(type, null, center, radius, occupancy) : original.call(type, center, radius, occupancy);
	}

	@WrapMethod(method = "getCountInRange")
	private long dragonfly$count(Predicate<Holder<PoiType>> type, BlockPos center, int radius, PoiManager.Occupancy occupancy, Operation<Long> original) {
		return dragonfly$ships(center, radius) ? dragonfly$around(type, null, center, radius, occupancy).count() : original.call(type, center, radius, occupancy);
	}

	@WrapMethod(method = "find")
	private Optional<BlockPos> dragonfly$first(Predicate<Holder<PoiType>> type, Predicate<BlockPos> place, BlockPos center, int radius, PoiManager.Occupancy occupancy,
			Operation<Optional<BlockPos>> original) {
		return dragonfly$ships(center, radius) ? dragonfly$around(type, place, center, radius, occupancy).findFirst().map(PoiRecord::getPos)
				: original.call(type, place, center, radius, occupancy);
	}

	/** Короткий поиск Lithium зовёт этот, без условия на место. */
	@WrapMethod(method = "findClosest(Ljava/util/function/Predicate;Ljava/util/function/Predicate;Lnet/minecraft/core/BlockPos;ILnet/minecraft/world/entity/ai/village/poi/PoiManager$Occupancy;)Ljava/util/Optional;")
	private Optional<BlockPos> dragonfly$closest(Predicate<Holder<PoiType>> type, @Nullable Predicate<BlockPos> place, BlockPos center, int radius, PoiManager.Occupancy occupancy,
			Operation<Optional<BlockPos>> original) {
		return dragonfly$ships(center, radius) ? dragonfly$around(type, place, center, radius, occupancy).min(dragonfly$nearest(center)).map(PoiRecord::getPos)
				: original.call(type, place, center, radius, occupancy);
	}

	@WrapMethod(method = "findClosestWithType")
	private Optional<Pair<Holder<PoiType>, BlockPos>> dragonfly$closestKind(Predicate<Holder<PoiType>> type, BlockPos center, int radius, PoiManager.Occupancy occupancy,
			Operation<Optional<Pair<Holder<PoiType>, BlockPos>>> original) {
		return dragonfly$ships(center, radius) ? dragonfly$around(type, null, center, radius, occupancy).min(dragonfly$nearest(center)).map(one -> Pair.of(one.getPoiType(), one.getPos()))
				: original.call(type, center, radius, occupancy);
	}

	@WrapMethod(method = "getRandom")
	private Optional<BlockPos> dragonfly$any(Predicate<Holder<PoiType>> type, Predicate<BlockPos> place, PoiManager.Occupancy occupancy, BlockPos center, int radius, RandomSource random,
			Operation<Optional<BlockPos>> original) {
		if (!dragonfly$ships(center, radius)) {
			return original.call(type, place, occupancy, center, radius, random);
		}
		return Util.toShuffledList(dragonfly$around(type, null, center, radius, occupancy), random).stream().map(PoiRecord::getPos).filter(place).findFirst();
	}

	// поиски, которых у самой игры нет

	/** Куда жителю идти: столько ближайших мест. */
	@WrapMethod(method = "lithium$getNClosestFirstWithType", remap = false, require = 0)
	private Collection<Pair<Holder<PoiType>, BlockPos>> dragonfly$few(Predicate<Holder<PoiType>> type, Predicate<BlockPos> place, BlockPos center, int radius, PoiManager.Occupancy occupancy, long most,
			Operation<Collection<Pair<Holder<PoiType>, BlockPos>>> original) {
		if (!dragonfly$ships(center, radius)) {
			return original.call(type, place, center, radius, occupancy, most);
		}
		return dragonfly$around(type, place, center, radius, occupancy).sorted(dragonfly$nearest(center)).limit(most).map(one -> Pair.of(one.getPoiType(), one.getPos())).toList();
	}

	/** Ближайший портал: в квадрате, а не в круге, и из равных — тот, что ниже. */
	@WrapMethod(method = "lithium$findNearestForPortalLogic", remap = false, require = 0)
	private Optional<PoiRecord> dragonfly$portal(BlockPos center, int radius, Holder<PoiType> type, PoiManager.Occupancy occupancy, Predicate<PoiRecord> fits, @Nullable WorldBorder border,
			Operation<Optional<PoiRecord>> original) {
		if (!dragonfly$ships(center, radius)) {
			return original.call(center, radius, type, occupancy, fits, border);
		}
		return getInSquare(type::equals, center, radius, occupancy).filter(one -> (border == null || border.isWithinBounds(one.getPos())) && fits.test(one))
				.min(dragonfly$nearest(center).thenComparingInt(one -> one.getPos().getY()));
	}
}
