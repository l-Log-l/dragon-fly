package dev.dragonfly.create.mixin.world;

import com.zurrtum.create.content.kinetics.KineticNetwork;
import com.zurrtum.create.content.kinetics.TorquePropagator;
import java.util.Map;
import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = TorquePropagator.class, remap = false)
public interface TorquePropagatorAccessor {
	@Accessor("networks")
	static Map<LevelAccessor, Map<Long, KineticNetwork>> dragonfly$networks() {
		throw new AssertionError();
	}
}
