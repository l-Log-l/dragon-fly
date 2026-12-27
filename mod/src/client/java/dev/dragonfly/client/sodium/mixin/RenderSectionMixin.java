package dev.dragonfly.client.sodium.mixin;

import dev.dragonfly.client.render.Holders;
import dev.dragonfly.client.render.Swap;
import dev.dragonfly.client.sodium.SodiumTerrain;
import java.util.function.Supplier;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkUpdateTypes;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.BuilderTaskOutput;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.ChunkBuildOutput;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.executor.ChunkJob;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.core.SectionPos;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Секция мира, которую можно попросить пока показывать прежнее. Всё это — в главном потоке: Sodium забирает готовое у рабочих только в нём.
 */
@Mixin(value = RenderSection.class, remap = false)
abstract class RenderSectionMixin implements SodiumTerrain.Section {
	@Shadow
	@Final
	private int chunkX, chunkY, chunkZ;
	/** Кто её держит: {@code null} — никто. */
	@Unique
	private @Nullable Holders dragonfly$holders;
	/** Последнее, что она собрала за это время. */
	@Unique
	private @Nullable ChunkBuildOutput dragonfly$waiting;
	/** Сколько сеток собрала; сколько из них показывает с кадра {@code since}, а до него — {@code before}. */
	@Unique
	private int dragonfly$built, dragonfly$shown, dragonfly$before, dragonfly$since;

	@Shadow
	public abstract boolean isDisposed();

	@Shadow
	public abstract int getFlags();

	@Shadow
	public abstract int getPendingUpdate();

	@Shadow
	public abstract int getLastSubmittedFrame();

	@Shadow
	public abstract void setRunningJob(@Nullable ChunkJob job);

	@Override
	public long dragonfly$node() {
		return isDisposed() ? NOWHERE : SectionPos.asLong(chunkX, chunkY, chunkZ);
	}

	@Override
	public boolean dragonfly$shows() {
		return getFlags() != 0;
	}

	@Override
	public boolean dragonfly$dirty() {
		return ChunkUpdateTypes.isRebuild(getPendingUpdate()) || ChunkUpdateTypes.isInitialBuild(getPendingUpdate());
	}

	@Override
	public int dragonfly$built() {
		return dragonfly$built;
	}

	@Override
	public int dragonfly$shown() {
		return SodiumTerrain.frame() < dragonfly$since ? dragonfly$before : dragonfly$shown;
	}

	@Override
	public void dragonfly$order(Supplier<RenderRegionCache> cache) {
		SodiumTerrain.order((RenderSection) (Object) this);
	}

	@Override
	public boolean dragonfly$hold(Swap swap, double now) {
		if (dragonfly$holders == null) {
			dragonfly$holders = new Holders(now);
		}
		return dragonfly$holders.add(swap, now);
	}

	@Override
	public void dragonfly$show(Swap swap) {
		if (dragonfly$holders != null && dragonfly$holders.remove(swap)) {
			dragonfly$holders = null;
			if (dragonfly$waiting != null) {
				SodiumTerrain.release(dragonfly$waiting);
				dragonfly$waiting = null;
			}
		}
	}

	@Override
	public boolean dragonfly$keep(BuilderTaskOutput ready) {
		if (isDisposed()) {
			return false; // такое Sodium выбросит сам
		}
		ChunkBuildOutput mesh = ready instanceof ChunkBuildOutput built ? built : null;
		dragonfly$built += mesh == null ? 0 : 1;
		if (dragonfly$holders == null || mesh == null && dragonfly$waiting == null) {
			if (mesh != null) {
				dragonfly$showing(mesh);
			}
			return false;
		}
		// для Sodium эта работа окончена: можно заказывать следующую
		if (ready.submitTime >= getLastSubmittedFrame()) {
			setRunningJob(null);
		}
		if (mesh == null) {
			ready.destroy(); // новый порядок прозрачного у сетки, на смену которой уже есть другая
		} else {
			dragonfly$drop();
			dragonfly$waiting = mesh;
		}
		return true;
	}

	@Override
	public void dragonfly$showing(ChunkBuildOutput mesh) {
		dragonfly$before = dragonfly$shown();
		dragonfly$shown = dragonfly$built;
		// секции, в которой прежде не было ничего, в списке этого кадра ещё нет
		dragonfly$since = SodiumTerrain.frame() + ((mesh.info.flags & ~getFlags()) == 0 ? 0 : 1);
	}

	@Unique
	private void dragonfly$drop() {
		if (dragonfly$waiting != null) {
			dragonfly$waiting.destroy();
			dragonfly$waiting = null;
		}
	}

	/** Мир её больше не рисует. */
	@Inject(method = "delete", at = @At("HEAD"))
	private void dragonfly$forget(CallbackInfo call) {
		dragonfly$drop();
		dragonfly$holders = null;
	}
}
