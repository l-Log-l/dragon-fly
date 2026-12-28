package dev.dragonfly.client.sodium;

import dev.dragonfly.Tuning;
import dev.dragonfly.client.render.Ground;
import dev.dragonfly.client.render.Meshes;
import dev.dragonfly.client.sodium.mixin.RenderSectionManagerAccessor;
import dev.dragonfly.client.sodium.mixin.SodiumWorldRendererAccessor;
import java.util.ArrayList;
import java.util.List;
import net.caffeinemc.mods.sodium.client.gl.device.CommandList;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.BuilderTaskOutput;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.ChunkBuildOutput;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.estimation.UnlimitedResourceBudget;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.executor.ChunkJobCollector;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import org.jspecify.annotations.Nullable;

/** Секции мира, когда его рисует Sodium. */
public final class SodiumTerrain {
	/** {@code -Ddragonfly.fleet=false} — то же, что выключенная {@link Tuning#fleet настройка}, но для сцен, где сверяют картинку. */
	private static final boolean FLEET = !"false".equals(System.getProperty("dragonfly.fleet"));

	/** Кто заведует всеми его секциями, а с ними и нашими. */
	public interface Manager {
		/** {@code null} — рисует он не так, как мы умеем. */
		@Nullable Fleet dragonfly$fleet();
	}

	/** Секция, которая, пока её держат, показывает прежнее. */
	public interface Section extends Ground {
		/** Пришло готовое. {@code true} — показывать это пока нельзя. */
		boolean dragonfly$keep(BuilderTaskOutput ready);

		/** Сейчас покажет эту сетку. */
		void dragonfly$showing(ChunkBuildOutput mesh);
	}

	/** Сетки, которые только что отпустили. */
	private static final List<ChunkBuildOutput> RELEASED = new ArrayList<>();
	/** Сколько раз Sodium забирал готовое: это бывает раз в кадр. */
	private static int frame;

	private SodiumTerrain() {
	}

	private static @Nullable RenderSectionManager manager() {
		SodiumWorldRenderer world = SodiumWorldRenderer.instanceNullable();
		return world == null ? null : ((SodiumWorldRendererAccessor) world).dragonfly$manager();
	}

	private static @Nullable Fleet fleet() {
		return FLEET && Tuning.fleet() && manager() instanceof Manager manager ? manager.dragonfly$fleet() : null;
	}

	/** Кто собирает сетки конструкций, пока мир рисует Sodium. */
	public static Meshes meshes(Meshes otherwise) {
		Fleet fleet = fleet();
		return fleet == null ? otherwise : fleet;
	}

	/** Он нарисовал этим слоем мир: теперь конструкции, той же программой. */
	public static void draw(Painter painter, ChunkRenderMatrices matrices, CommandList commands, TerrainRenderPass pass, boolean sorted) {
		Fleet fleet = fleet();
		if (fleet != null) {
			fleet.draw(painter, matrices, commands, pass, sorted);
		}
	}

	/** Секция этого места; {@code null} — его не рисуют. */
	public static @Nullable Ground at(long node) {
		RenderSectionManager manager = manager();
		return manager == null ? null : (Ground) ((RenderSectionManagerAccessor) manager).dragonfly$sections().get(node);
	}

	/** Заказывает сетку. Вторую, пока не пришла первая, не заказывают: по их порядку видно, что в них успело попасть. */
	public static void order(RenderSection section) {
		RenderSectionManager manager = manager();
		if (manager != null && section.getRunningJob() == null) {
			RenderSectionManagerAccessor access = (RenderSectionManagerAccessor) manager;
			access.dragonfly$order(new ChunkJobCollector(access.dragonfly$ready()::add), section, section.getPendingUpdate(), UnlimitedResourceBudget.INSTANCE, false);
		}
	}

	/** Больше эту сетку не держат: Sodium получит её вместе с остальными в этом же кадре. */
	public static void release(ChunkBuildOutput mesh) {
		RELEASED.add(mesh);
	}

	/** Sodium забрал всё готовое и ещё ничего не показал. */
	public static void sift(List<BuilderTaskOutput> ready) {
		frame++;
		ready.removeIf(one -> ((Section) one.render).dragonfly$keep(one));
		for (ChunkBuildOutput mesh : RELEASED) {
			((Section) mesh.render).dragonfly$showing(mesh);
			ready.add(mesh);
		}
		RELEASED.clear();
	}

	public static int frame() {
		return frame;
	}
}
