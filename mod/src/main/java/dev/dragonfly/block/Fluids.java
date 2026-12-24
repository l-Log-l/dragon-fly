package dev.dragonfly.block;

import dev.dragonfly.engine.protocol.Orders;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;

/** Виды жидкостей: номера с единицы, по порядку реестра. Ноль — жидкости нет. */
public final class Fluids {
	private static final int MOST = 255;
	/** Плотности, кг в блоке. */
	private static final float WATER = 1000, LAVA = 3100;
	private static final Reference2IntOpenHashMap<Fluid> KINDS = new Reference2IntOpenHashMap<>();

	private Fluids() {
	}

	/** Стоячая жидкость этого вида: у течения и у источника он один. */
	public static Fluid source(Fluid fluid) {
		return fluid instanceof FlowingFluid flowing ? flowing.getSource() : fluid;
	}

	private static synchronized Reference2IntOpenHashMap<Fluid> kinds() {
		if (KINDS.isEmpty()) {
			for (Fluid fluid : BuiltInRegistries.FLUID) {
				if (!fluid.defaultFluidState().isEmpty() && source(fluid) == fluid && KINDS.size() < MOST) {
					KINDS.put(fluid, KINDS.size() + 1);
				}
			}
		}
		return KINDS;
	}

	static int kind(FluidState state) {
		return kind(state.getType());
	}

	/** Номер этой жидкости у движка; 0 — такой он не знает. */
	public static int kind(Fluid fluid) {
		return kinds().getInt(source(fluid));
	}

	/** Жидкость этого вида; {@code EMPTY} — такого нет. */
	public static Fluid of(int kind) {
		for (var entry : kinds().reference2IntEntrySet()) {
			if (entry.getIntValue() == kind) {
				return entry.getKey();
			}
		}
		return net.minecraft.world.level.material.Fluids.EMPTY;
	}

	/** Плотность, кг в блоке. */
	public static float density(Fluid fluid) {
		return fluid.is(FluidTags.LAVA) ? LAVA : WATER;
	}

	/** Сколько весит жидкость в клетке, кг: столько добавляет конструкции её собственная вода. */
	static float mass(FluidState state) {
		return density(state.getType()) * state.getAmount() / FluidState.AMOUNT_FULL;
	}

	/** Рассказывает движку обо всех. */
	static void tell(Orders orders, Level level) {
		kinds().forEach((fluid, kind) -> {
			if (fluid.is(FluidTags.LAVA)) {
				// в Незере лава течёт втрое быстрее, как и в самой игре
				orders.liquid(kind, LAVA, 1, level.environmentAttributes().getDimensionValue(EnvironmentAttributes.FAST_LAVA) ? 0.28f : 0.093f, 1);
			} else {
				orders.liquid(kind, WATER, 1, 1.4f, 0.3f);
			}
		});
	}
}
