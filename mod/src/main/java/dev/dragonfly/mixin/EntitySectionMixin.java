package dev.dragonfly.mixin;

import dev.dragonfly.entity.Hard;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Секция помнит отдельно тех, обо что можно стукнуться. */
@Mixin(EntitySection.class)
abstract class EntitySectionMixin<T extends EntityAccess> implements Hard.Holder {
	@Unique
	private List<Entity> dragonfly$hard = List.of();

	@Inject(method = "add", at = @At("HEAD"))
	private void dragonfly$comes(T one, CallbackInfo info) {
		if (one instanceof Entity entity && Hard.is(entity)) {
			if (dragonfly$hard.isEmpty()) {
				dragonfly$hard = new ArrayList<>(2);
			}
			dragonfly$hard.add(entity);
		}
	}

	@Inject(method = "remove", at = @At("HEAD"))
	private void dragonfly$goes(T one, CallbackInfoReturnable<Boolean> info) {
		if (!dragonfly$hard.isEmpty()) {
			dragonfly$hard.remove(one);
		}
	}

	@Override
	public List<Entity> dragonfly$hard() {
		return dragonfly$hard;
	}
}
