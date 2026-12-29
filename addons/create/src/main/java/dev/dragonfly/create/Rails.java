package dev.dragonfly.create;

import com.zurrtum.create.content.trains.track.ITrackBlock;
import com.zurrtum.create.content.trains.track.TrackPropagator;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.ConstructEvents.Origin;
import java.util.HashMap;
import java.util.Map;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

/** Пути поездов: их схему Create держит отдельно от блоков, и без этого поезд ехал бы по рельсам, которых уже нет. */
final class Rails {
	/** Пути корабля, который садится. */
	private static final Map<BlockPos, BlockState> LANDING = new HashMap<>();

	private Rails() {
	}

	private static Map<BlockPos, BlockState> on(Construct ship) {
		Map<BlockPos, BlockState> found = new HashMap<>();
		ship.forEachBlock((pos, state) -> {
			if (state.getBlock() instanceof ITrackBlock) {
				found.put(pos.immutable(), state);
			}
		});
		return found;
	}

	static void appeared(Construct ship, Origin origin) {
		if (origin == Origin.ASSEMBLED && ship.level() instanceof ServerLevel level) {
			Map<BlockPos, BlockState> tracks = on(ship);
			// только что собран и ещё не сдвинулся: каждый блок там же, где был
			tracks.forEach((pos, state) -> TrackPropagator.onRailRemoved(level, BlockPos.containing(ship.toWorld(pos)), state));
			tracks.forEach((pos, state) -> TrackPropagator.onRailAdded(level, pos, state));
		}
	}

	static void fold(Construct ship) {
		if (ship.landing()) {
			LANDING.putAll(on(ship));
		}
	}

	static void relocated(ServerLevel level, UnaryOperator<BlockPos> moved) {
		Map<BlockPos, BlockState> down = new HashMap<>();
		LANDING.entrySet().removeIf(track -> {
			BlockPos to = moved.apply(track.getKey());
			boolean lands = !to.equals(track.getKey());
			if (lands) {
				TrackPropagator.onRailRemoved(level, track.getKey(), track.getValue());
				down.put(to, level.getBlockState(to));
			}
			return lands;
		});
		down.forEach((pos, state) -> TrackPropagator.onRailAdded(level, pos, state));
	}
}
