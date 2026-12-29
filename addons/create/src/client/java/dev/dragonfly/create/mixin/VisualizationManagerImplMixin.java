package dev.dragonfly.create.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.zurrtum.create.client.flywheel.api.backend.Engine;
import com.zurrtum.create.client.flywheel.api.backend.RenderContext;
import com.zurrtum.create.client.flywheel.backend.engine.uniform.FrameUniforms;
import com.zurrtum.create.client.flywheel.impl.visualization.VisualManagerImpl;
import com.zurrtum.create.client.flywheel.impl.visualization.VisualizationManagerImpl;
import com.zurrtum.create.client.flywheel.impl.visualization.storage.BlockEntityStorage;
import com.zurrtum.create.client.flywheel.impl.visualization.storage.EntityStorage;
import dev.dragonfly.create.Deck;
import dev.dragonfly.create.Decks;
import dev.dragonfly.create.Riders;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Vec3i;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Дважды за кадр говорит механизмам, где их корабли. Оба раза потоки Flywheel стоят. */
@Mixin(value = VisualizationManagerImpl.class, remap = false)
abstract class VisualizationManagerImplMixin {
	@Shadow
	@Final
	private VisualManagerImpl<BlockEntity, BlockEntityStorage> blockEntities;

	@Shadow
	@Final
	private VisualManagerImpl<Entity, EntityStorage> entities;

	@Shadow
	public abstract Vec3i renderOrigin();

	@Unique
	private Decks dragonfly$decks() {
		return ((Decks.Holder) blockEntities.getStorage()).dragonfly$decks();
	}

	@Unique
	private void dragonfly$place() {
		dragonfly$decks().place(renderOrigin());
		((Decks.Holder) entities.getStorage()).dragonfly$decks().place(renderOrigin());
	}

	/** Перед расчётом кадра: по этим местам решают, кого видно. */
	@Inject(method = "beginFrame", at = @At(value = "INVOKE", target = "Lcom/zurrtum/create/client/flywheel/impl/visualization/VisualizationManagerImpl;lateInit"))
	@SuppressWarnings("unchecked")
	private void dragonfly$start(CallbackInfo call) {
		EntityStorage storage = entities.getStorage();
		((Riders.Holder) storage).dragonfly$riders().look(entities, ((StorageAccessor<Entity>) storage).dragonfly$visuals().keySet());
		dragonfly$place();
		dragonfly$decks().light(blockEntities::onLightUpdate);
	}

	/** И перед самим рисованием: пока шёл расчёт, могли появиться новые, а начало мира — сдвинуться вслед за игроком. */
	@Inject(method = "render", at = @At(value = "INVOKE", target = "Lcom/zurrtum/create/client/flywheel/impl/visualization/VisualizationManagerImpl;lateInit"))
	private void dragonfly$draw(CallbackInfo call) {
		dragonfly$place();
	}

	/**
	 * Трещины Flywheel рисует без вложений, и механизм корабля трескался бы у начала мира. Поэтому каждому кораблю их рисуют отдельно, а на
	 * место встаёт сам взгляд.
	 */
	@WrapOperation(method = "renderCrumbling", at = @At(value = "INVOKE", target = "Lcom/zurrtum/create/client/flywheel/api/backend/Engine;renderCrumbling"))
	private void dragonfly$cracks(Engine engine, RenderContext context, List<Engine.CrumblingBlock> blocks, Operation<Void> original) {
		List<Engine.CrumblingBlock> ashore = new ArrayList<>();
		Map<Deck, List<Engine.CrumblingBlock>> aboard = new HashMap<>();
		for (Engine.CrumblingBlock block : blocks) {
			Deck deck = dragonfly$decks().at(context.level(), block.pos());
			(deck == null ? ashore : aboard.computeIfAbsent(deck, key -> new ArrayList<>())).add(block);
		}
		if (!ashore.isEmpty()) {
			original.call(engine, context, ashore);
		}
		aboard.forEach((deck, its) -> {
			FrameUniforms.update(deck.aboard(context, renderOrigin()));
			original.call(engine, context, its);
		});
		if (!aboard.isEmpty()) {
			FrameUniforms.update(context);
		}
	}
}
