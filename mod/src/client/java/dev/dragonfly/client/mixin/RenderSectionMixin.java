package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.client.render.Ground;
import dev.dragonfly.client.render.Holders;
import dev.dragonfly.client.render.Swap;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Секция мира, которую можно попросить пока показывать прежнее.
 *
 * <p>Начальных значений у полей нет нарочно: {@code reset} зовёт ещё конструктор. А замок нужен потому, что готовую сетку изредка отдаёт не
 * главный поток, а тот, что её считал.
 */
@Mixin(SectionRenderDispatcher.RenderSection.class)
abstract class RenderSectionMixin implements Ground {
	/** Кто её держит: {@code null} — никто. */
	@Unique
	private @Nullable Holders dragonfly$holders;
	/** Что она собрала за это время, по порядку. */
	@Unique
	private @Nullable List<SectionMesh> dragonfly$waiting;
	@Unique
	private int dragonfly$showed;

	@Shadow
	public abstract SectionMesh getSectionMesh();

	@Shadow
	protected abstract void setSectionMesh(SectionMesh mesh);

	@Shadow
	public abstract long getSectionNode();

	@Shadow
	public abstract boolean isDirty();

	@Shadow
	public abstract void setNotDirty();

	@Shadow
	public abstract void rebuildSectionAsync(RenderRegionCache cache);

	@Override
	public long dragonfly$node() {
		return getSectionNode();
	}

	@Override
	public boolean dragonfly$shows() {
		SectionMesh mesh = getSectionMesh();
		return mesh.hasRenderableLayers() || !mesh.getRenderableBlockEntities().isEmpty();
	}

	@Override
	public boolean dragonfly$dirty() {
		return isDirty();
	}

	@Override
	public void dragonfly$order(Supplier<RenderRegionCache> cache) {
		rebuildSectionAsync(cache.get());
		setNotDirty();
	}

	@Override
	public int dragonfly$built() {
		synchronized (this) {
			return dragonfly$waiting == null ? dragonfly$showed : dragonfly$showed + dragonfly$waiting.size();
		}
	}

	@Override
	public int dragonfly$shown() {
		synchronized (this) {
			return dragonfly$showed;
		}
	}

	@Override
	public boolean dragonfly$hold(Swap swap, double now) {
		synchronized (this) {
			if (dragonfly$holders == null) {
				dragonfly$holders = new Holders(now);
				dragonfly$waiting = new ArrayList<>();
			}
			return dragonfly$holders.add(swap, now);
		}
	}

	@Override
	public void dragonfly$show(Swap swap) {
		synchronized (this) {
			if (dragonfly$holders != null && dragonfly$holders.remove(swap)) {
				List<SectionMesh> waiting = dragonfly$waiting;
				dragonfly$holders = null;
				dragonfly$waiting = null;
				for (SectionMesh mesh : waiting) {
					setSectionMesh(mesh); // прежнюю игра закроет сама
				}
			}
		}
	}

	@WrapMethod(method = "setSectionMesh")
	private void dragonfly$wait(SectionMesh mesh, Operation<Void> original) {
		synchronized (this) {
			if (dragonfly$waiting == null) {
				original.call(mesh);
				dragonfly$showed++;
			} else {
				dragonfly$waiting.add(mesh);
			}
		}
	}

	/** Дальше она показывает другое место. */
	@Inject(method = "reset", at = @At("HEAD"))
	private void dragonfly$forget(CallbackInfo call) {
		synchronized (this) {
			if (dragonfly$waiting != null) {
				dragonfly$waiting.forEach(SectionMesh::close);
				dragonfly$holders = null;
				dragonfly$waiting = null;
			}
		}
	}
}
