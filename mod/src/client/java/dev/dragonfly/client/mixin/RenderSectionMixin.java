package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.dragonfly.client.render.Swap;
import java.util.ArrayList;
import java.util.List;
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
abstract class RenderSectionMixin implements Swap.Held {
	/** Дольше этого подряд её не держат, тиков: там, где корабли собирают один за другим, она бы замерла насовсем. */
	@Unique
	private static final int DRAGONFLY$MOST = 100;

	/** Кто её держит: {@code null} — никто. */
	@Unique
	private @Nullable List<Swap> dragonfly$holders;
	@Unique
	private double dragonfly$since;
	/** Что она собрала за это время, по порядку. */
	@Unique
	private @Nullable List<SectionMesh> dragonfly$waiting;

	@Shadow
	public abstract SectionMesh getSectionMesh();

	@Shadow
	protected abstract void setSectionMesh(SectionMesh mesh);

	@Override
	public boolean dragonfly$hold(Swap swap, double now) {
		synchronized (this) {
			if (dragonfly$holders == null) {
				dragonfly$holders = new ArrayList<>();
				dragonfly$waiting = new ArrayList<>();
				dragonfly$since = now;
			}
			return now - dragonfly$since < DRAGONFLY$MOST && dragonfly$holders.add(swap);
		}
	}

	@Override
	public void dragonfly$show(Swap swap) {
		synchronized (this) {
			if (dragonfly$holders != null && dragonfly$holders.remove(swap) && dragonfly$holders.isEmpty()) {
				List<SectionMesh> waiting = dragonfly$waiting;
				dragonfly$holders = null;
				dragonfly$waiting = null;
				for (SectionMesh mesh : waiting) {
					setSectionMesh(mesh); // прежнюю игра закроет сама
				}
			}
		}
	}

	@Override
	public SectionMesh dragonfly$last() {
		synchronized (this) {
			return dragonfly$waiting == null || dragonfly$waiting.isEmpty() ? getSectionMesh() : dragonfly$waiting.getLast();
		}
	}

	@WrapMethod(method = "setSectionMesh")
	private void dragonfly$wait(SectionMesh mesh, Operation<Void> original) {
		synchronized (this) {
			if (dragonfly$waiting == null) {
				original.call(mesh);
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
