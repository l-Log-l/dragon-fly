package dev.dragonfly.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.serialization.Codec;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.yard.Yard;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiRecord;
import net.minecraft.world.entity.ai.village.poi.PoiSection;
import net.minecraft.world.entity.ai.village.poi.PoiType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.storage.ChunkIOErrorReporter;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

/** Кровати, ульи, колокола и порталы кораблей: игра ищет их рядом с местом в мире, а записаны они во дворе. */
@Mixin(PoiManager.class)
abstract class PoiManagerMixin extends SectionStorage<PoiSection, PoiSection.Packed> {
	/** Дальше этого деревни не чувствуется, блоков. */
	@Unique
	private static final int dragonfly$FAR = PoiManager.MAX_VILLAGE_DISTANCE * SectionPos.SECTION_SIZE;

	private PoiManagerMixin(SimpleRegionStorage storage, Codec<PoiSection.Packed> codec, Function<PoiSection, PoiSection.Packed> pack,
			BiFunction<PoiSection.Packed, Runnable, PoiSection> unpack, Function<Runnable, PoiSection> factory, RegistryAccess registries,
			ChunkIOErrorReporter errors, LevelHeightAccessor height) {
		super(storage, codec, pack, unpack, factory, registries, errors, height);
	}

	@Shadow
	public abstract Stream<PoiRecord> getInChunk(Predicate<Holder<PoiType>> type, ChunkPos chunk, PoiManager.Occupancy occupancy);

	@Unique
	private @Nullable ServerConstructs dragonfly$ships() {
		ServerConstructs ships = levelHeightAccessor instanceof ServerLevel level ? ServerConstructs.of(level) : null;
		return ships == null || ships.isEmpty() ? null : ships;
	}

	@WrapMethod(method = "getInSquare")
	private Stream<PoiRecord> dragonfly$aboard(Predicate<Holder<PoiType>> type, BlockPos center, int radius, PoiManager.Occupancy occupancy, Operation<Stream<PoiRecord>> original) {
		ServerConstructs ships = dragonfly$ships();
		if (ships == null) {
			return original.call(type, center, radius, occupancy);
		}
		ServerLevel level = (ServerLevel) levelHeightAccessor;
		BlockPos middle = Constructs.place(level, center);
		Stream<PoiRecord> found = original.call(type, middle, radius, occupancy);
		AABB area = new AABB(middle.getX() - radius, level.getMinY(), middle.getZ() - radius, middle.getX() + radius + 1, level.getMaxY() + 1, middle.getZ() + radius + 1);
		for (ServerConstruct ship : ships.near(area)) {
			found = Stream.concat(found, ship.columns().longStream().mapToObj(ChunkPos::new).flatMap(chunk -> getInChunk(type, chunk, occupancy)).filter(record -> {
				BlockPos at = Constructs.place(level, record.getPos());
				return Math.abs(at.getX() - middle.getX()) <= radius && Math.abs(at.getZ() - middle.getZ()) <= radius;
			}));
		}
		return found;
	}

	/** Корабль у причала — в деревне, а берег рядом с кораблём, на котором живут, — тоже. */
	@WrapMethod(method = "sectionsToVillage")
	private int dragonfly$fromShip(SectionPos section, Operation<Integer> original) {
		int far = original.call(section);
		ServerConstructs ships = dragonfly$ships();
		if (ships == null) {
			return far;
		}
		Vec3 at = Vec3.atCenterOf(section.center());
		Construct own = ships.at(section.minBlockX(), section.minBlockZ());
		if (own != null) {
			at = own.toWorld(at);
			far = Math.min(far, original.call(SectionPos.of(at)));
		} else if (Yard.contains(at.x)) {
			return far;
		}
		for (ServerConstruct ship : ships.near(new AABB(at, at).inflate(dragonfly$FAR))) {
			if (ship != own) {
				far = Math.min(far, original.call(SectionPos.of(ship.toYard(at))));
			}
		}
		return far;
	}
}
