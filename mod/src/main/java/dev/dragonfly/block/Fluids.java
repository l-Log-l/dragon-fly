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
final class Fluids {
	private static final int MOST = 255;
	private static final Reference2IntOpenHashMap<Fluid> KINDS = new Reference2IntOpenHashMap<>();

	private Fluids() {
	}

	private static Fluid source(Fluid fluid) {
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
		return state.isEmpty() ? 0 : kinds().getInt(source(state.getType()));
	}

	/** Рассказывает движку обо всех. */
	static void tell(Orders orders, Level level) {
		kinds().forEach((fluid, kind) -> {
			if (fluid.is(FluidTags.LAVA)) {
				// в Незере лава течёт втрое быстрее, как и в самой игре
				orders.liquid(kind, 3100, 1, level.environmentAttributes().getDimensionValue(EnvironmentAttributes.FAST_LAVA) ? 0.28f : 0.093f, 1);
			} else {
				orders.liquid(kind, 1000, 1, 1.4f, 0.3f);
			}
		});
	}
}
