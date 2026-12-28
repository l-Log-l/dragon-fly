package dev.dragonfly.create;

import com.zurrtum.create.client.flywheel.api.visualization.VisualManager;
import com.zurrtum.create.client.flywheel.impl.visualization.VisualManagerImpl;
import com.zurrtum.create.client.flywheel.impl.visualization.VisualizationManagerImpl;
import com.zurrtum.create.client.flywheel.lib.visualization.VisualizationHelper;
import dev.dragonfly.api.Construct;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.Collection;
import java.util.Set;
import net.minecraft.world.entity.Entity;

/**
 * Существа, которых Flywheel забрал у игры: вагонетки, а при разработке и рамки с вещами. Кто из них на корабле, того рисует снова игра: у неё он
 * стоит на рельсах палубы, кренится вместе с ней и отбрасывает на неё тень, а Flywheel видит только мир.
 */
public final class Riders {
	/** Приписаны к хранилищу визуалов существ. */
	public interface Holder {
		Riders dragonfly$riders();
	}

	private final Set<Entity> aboard = new ReferenceOpenHashSet<>();

	/** Рисует ли его сейчас игра, хотя Flywheel и берётся. */
	public static boolean has(Entity entity) {
		return VisualizationManagerImpl.get(entity.level()) instanceof VisualizationManagerImpl manager
				&& manager.entities() instanceof VisualManagerImpl<?, ?> visuals && visuals.getStorage() instanceof Holder holder && holder.dragonfly$riders().aboard.contains(entity);
	}

	/**
	 * Кто взошёл на корабль и кто сошёл. Звать в начале кадра, пока потоки Flywheel стоят: в этом же кадре один перестанет его рисовать, а другая
	 * начнёт.
	 *
	 * @param drawn кого рисует Flywheel
	 */
	public void look(VisualManager<Entity> flywheel, Collection<Entity> drawn) {
		for (Entity entity : drawn) {
			// кого игра рисует и сама, тот нужен обоим: так устроены движущиеся части Create
			if (Construct.under(entity) != null && VisualizationHelper.skipVanillaRender(entity)) {
				aboard.add(entity);
				flywheel.queueRemove(entity);
			}
		}
		aboard.removeIf(entity -> {
			if (entity.isAlive() && Construct.under(entity) != null) {
				return false;
			}
			flywheel.queueAdd(entity);
			return true;
		});
	}
}
