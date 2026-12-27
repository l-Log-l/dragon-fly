package dev.dragonfly.lithium.mixin;

import dev.dragonfly.construct.Constructs;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Entity.class)
abstract class EntityMixin {
	/** Равны меткам игры, но не они сами. */
	@Unique
	private static final TagKey<Fluid> dragonfly$WATER = dragonfly$twin(FluidTags.WATER), dragonfly$LAVA = dragonfly$twin(FluidTags.LAVA);

	@Shadow
	private Level level;

	@Shadow
	public abstract AABB getBoundingBox();

	@SuppressWarnings("deprecation")
	@Unique
	private static TagKey<Fluid> dragonfly$twin(TagKey<Fluid> type) {
		return new TagKey<>(type.registry(), type.location());
	}

	/**
	 * Если в чанках вокруг воды нет, Lithium её и не ищет, а о бассейне на палубе и о залитом трюме не знает. Так он делает только с
	 * метками самой игры и узнаёт их по ссылке. У корабля метка равна прежней, но другая, и клетки обойдёт сама игра.
	 */
	@ModifyVariable(method = "updateFluidHeightAndDoFluidPushing", at = @At("HEAD"), argsOnly = true)
	private TagKey<Fluid> dragonfly$search(TagKey<Fluid> type) {
		if (!Constructs.of(level).touches(getBoundingBox())) {
			return type;
		}
		return type == FluidTags.WATER ? dragonfly$WATER : type == FluidTags.LAVA ? dragonfly$LAVA : type;
	}
}
