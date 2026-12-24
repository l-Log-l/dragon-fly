package dev.dragonfly.client.light;

import com.mojang.blaze3d.systems.RenderPass;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;

/** Какие секции кадра рисует {@link ShipShader}, а не шейдер игры: конструкции и мир рядом с ними. В каждом слое они идут подряд. */
public final class Lit {
	/** Приписан к {@link ChunkSectionsToRender}. */
	public interface Holder {
		void dragonfly$lit(Lit lit);
	}

	public interface Drawing<T> {
		void draw(Collection<RenderPass.Draw<T>> draws, Collection<String> uniforms);
	}

	private record Ends(RenderPass.Draw<?> first, RenderPass.Draw<?> last) {
	}

	private final Shine shine;
	private final Map<ChunkSectionLayer, Ends> ours = new EnumMap<>(ChunkSectionLayer.class);

	public Lit(Shine shine) {
		this.shine = shine;
	}

	/** Наши в этом слое — от одной до другой. */
	public void ours(ChunkSectionLayer layer, RenderPass.Draw<?> first, RenderPass.Draw<?> last) {
		ours.put(layer, new Ends(first, last));
	}

	/** Рисует слой, меняя конвейер там, где начинаются и кончаются наши. */
	public <T> void draw(RenderPass pass, ChunkSectionLayer layer, Collection<RenderPass.Draw<T>> draws, Collection<String> uniforms, Drawing<T> original) {
		Ends ends = ours.get(layer);
		if (ends == null) {
			original.draw(draws, uniforms);
			return;
		}
		List<RenderPass.Draw<T>> all = draws instanceof List<RenderPass.Draw<T>> list ? list : List.copyOf(draws);
		int from = -1, to = -1;
		for (int i = 0; i < all.size(); i++) {
			// игра могла перевернуть слой: какая из двух теперь первая, неизвестно
			if (all.get(i) == ends.first || all.get(i) == ends.last) {
				from = from < 0 ? i : from;
				to = i + 1;
			}
		}
		if (from > 0) {
			original.draw(all.subList(0, from), uniforms);
		}
		List<String> names = new ArrayList<>(uniforms);
		names.add(Shine.SECTION);
		pass.setPipeline(ShipShader.of(layer, shine.molten(), shine.waving()));
		shine.bind(pass);
		original.draw(all.subList(from, to), names);
		if (to < all.size()) {
			pass.setPipeline(layer.pipeline());
			original.draw(all.subList(to, all.size()), uniforms);
		}
	}
}
