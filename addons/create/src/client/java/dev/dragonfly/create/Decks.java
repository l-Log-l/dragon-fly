package dev.dragonfly.create;

import com.zurrtum.create.client.flywheel.api.visualization.VisualizationContext;
import dev.dragonfly.api.Construct;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jspecify.annotations.Nullable;

/**
 * Конструкции, на которых есть механизмы Flywheel. Своё место у них только внутри {@code Storage}: он и зовёт отсюда всё, то из своих
 * потоков, то из главного, но никогда не разом.
 */
public final class Decks {
	/** Приписан к хранилищу визуалов. */
	public interface Holder {
		Decks dragonfly$decks();
	}

	private final Map<UUID, Deck> decks = new HashMap<>();
	private final Map<BlockEntity, Deck> homes = new Reference2ObjectOpenHashMap<>();

	/** Откуда отсчитывать место этого механизма: от начала мира или от его корабля. */
	public VisualizationContext context(VisualizationContext world, BlockEntity machine) {
		Deck home = homes.get(machine);
		Construct ship = home == null ? Construct.at(machine.getLevel(), machine.getBlockPos()) : null;
		if (ship == null) {
			return home == null ? world : home;
		}
		Deck deck = decks.computeIfAbsent(ship.uuid(), key -> {
			Deck fresh = new Deck(world, machine);
			fresh.place(world.renderOrigin());
			return fresh;
		});
		deck.enter(machine);
		homes.put(machine, deck);
		return deck;
	}

	/** Звать, когда самого визуала уже нет. */
	public void remove(BlockEntity machine) {
		Deck deck = homes.remove(machine);
		if (deck != null && deck.leave()) {
			decks.values().remove(deck);
			deck.close();
		}
	}

	/** Все визуалы убраны или вот-вот будут заведены заново. */
	public void clear() {
		decks.values().forEach(Deck::close);
		decks.clear();
		homes.clear();
	}

	/** Чьи механизмы в этой клетке; {@code null} — это сам мир. */
	public @Nullable Deck at(Level level, BlockPos cell) {
		Construct ship = Construct.at(level, cell);
		return ship == null ? null : decks.get(ship.uuid());
	}

	/** Ставит всех туда, где они в этом кадре. */
	public void place(Vec3i origin) {
		for (Deck deck : decks.values()) {
			deck.place(origin);
		}
	}

	/** @param dim сюда — секции, где свет пора пересмотреть */
	public void light(LongConsumer dim) {
		long now = System.nanoTime();
		for (Deck deck : decks.values()) {
			deck.dim(now).forEach(dim);
		}
	}
}
