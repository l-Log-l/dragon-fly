package dev.dragonfly.create.mixin.world;

import com.zurrtum.create.content.contraptions.Contraption;
import com.zurrtum.create.content.contraptions.mounted.CartAssemblerBlockEntity;
import com.zurrtum.create.content.contraptions.mounted.MountedContraption;
import com.zurrtum.create.content.equipment.toolbox.ToolboxHandler;
import com.zurrtum.create.content.kinetics.belt.BeltSlicer;
import com.zurrtum.create.content.kinetics.belt.transport.BeltMovementHandler;
import com.zurrtum.create.content.kinetics.crusher.CrushingWheelBlock;
import com.zurrtum.create.content.kinetics.crusher.CrushingWheelControllerBlockEntity;
import com.zurrtum.create.content.logistics.depot.EjectorBlockEntity;
import com.zurrtum.create.content.logistics.depot.EjectorItemEntity;
import com.zurrtum.create.content.logistics.depot.EntityLauncher;
import org.spongepowered.asm.mixin.Mixin;

/** Кому считать середины блоков точно, см. {@link dev.dragonfly.create.Precise}. */
@Mixin(value = {BeltMovementHandler.class, BeltSlicer.class, CartAssemblerBlockEntity.class, Contraption.class, CrushingWheelBlock.class,
		CrushingWheelControllerBlockEntity.class, EjectorBlockEntity.class, EjectorItemEntity.class, EntityLauncher.class, MountedContraption.class, ToolboxHandler.class}, remap = false)
abstract class PreciseMixin {
}
