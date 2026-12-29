package dev.dragonfly.mixin;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongSortedSet;
import net.minecraft.core.SectionPos;
import net.minecraft.util.AbortableIterationConsumer;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Коробка от мира до двора: так выходит, если мод соединил место существа с местом блока корабля. Игра перебирала бы в ней все столбцы подряд, почти
 * два миллиона, а населённых среди них — сотни: их и смотрим.
 */
@Mixin(EntitySectionStorage.class)
abstract class EntitySectionStorageMixin<T extends EntityAccess> {
	/** Длиннее стольких секций коробок без ошибки не бывает. */
	private static final int LONG = 1 << 14;

	@Shadow
	@Final
	private LongSortedSet sectionIds;

	@Shadow
	@Final
	private Long2ObjectMap<EntitySection<T>> sections;

	@Inject(method = "forEachAccessibleNonEmptySection", at = @At("HEAD"), cancellable = true)
	private void dragonfly$long(AABB box, AbortableIterationConsumer<EntitySection<T>> output, CallbackInfo info) {
		int lowX = SectionPos.posToSectionCoord(box.minX - 2), highX = SectionPos.posToSectionCoord(box.maxX + 2);
		if (highX - lowX < LONG) {
			return;
		}
		info.cancel();
		int lowY = SectionPos.posToSectionCoord(box.minY - 4), highY = SectionPos.posToSectionCoord(box.maxY);
		int lowZ = SectionPos.posToSectionCoord(box.minZ - 2), highZ = SectionPos.posToSectionCoord(box.maxZ + 2);
		for (LongIterator i = sectionIds.iterator(); i.hasNext(); ) {
			long key = i.nextLong();
			int x = SectionPos.x(key), y = SectionPos.y(key), z = SectionPos.z(key);
			if (x >= lowX && x <= highX && y >= lowY && y <= highY && z >= lowZ && z <= highZ) {
				EntitySection<T> section = sections.get(key);
				if (section != null && !section.isEmpty() && section.getStatus().isAccessible() && output.accept(section).shouldAbort()) {
					return;
				}
			}
		}
	}
}
