package dev.dragonfly.device;

import dev.dragonfly.Faults;
import dev.dragonfly.api.device.Device;
import dev.dragonfly.api.device.Devices;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Какие блоки что делают с конструкцией: что сказали моды и что — датапаки. */
public final class DeviceBook {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/api");
	private static final Map<Block, Devices.Source> SOURCES = new Reference2ObjectOpenHashMap<>();
	/** Что сказано в датапаках о каждом состоянии блока. Это важнее слов мода. */
	private static Map<Block, Map<BlockState, List<@Nullable Fitting>>> written = Map.of();
	/** Растёт, когда о каком-то блоке говорят иначе. */
	private static int edition;

	private DeviceBook() {
	}

	public static void define(Block block, Devices.Source source) {
		if (block.defaultBlockState().isAir()) {
			throw new IllegalArgumentException("Устройство стоит на блоке, а это воздух: " + block);
		}
		if (SOURCES.put(block, source) != null) {
			LOG.info("О блоке {} сказали ещё раз: теперь он делает то, что велено последним", block);
		}
		edition++;
	}

	static void write(Map<Block, Map<BlockState, List<@Nullable Fitting>>> now) {
		written = now;
		edition++;
	}

	/** Которая это по счёту книга: в новой о блоках сказано иначе, и спросить надо обо всех. */
	public static int edition() {
		return edition;
	}

	/** Может ли этот блок что-нибудь делать. */
	public static boolean known(BlockState state) {
		return SOURCES.containsKey(state.getBlock()) || written.containsKey(state.getBlock());
	}

	/** Что он делает сейчас; на месте {@code null} — ничего. Ошибся мод — ничего и не делает, а в журнале видно, чей это мод. */
	public static List<@Nullable Fitting> ask(ServerLevel level, BlockPos pos, BlockState state) {
		Map<BlockState, List<@Nullable Fitting>> said = written.get(state.getBlock());
		if (said != null) {
			return said.getOrDefault(state, List.of());
		}
		Devices.Source source = SOURCES.get(state.getBlock());
		if (source == null) {
			return List.of();
		}
		Answer answer = new Answer();
		Faults.call(source, () -> answer.fittings = fittings(source.device(level, pos, state)));
		return answer.fittings;
	}

	private static final class Answer {
		private List<@Nullable Fitting> fittings = List.of();
	}

	/** Раскладывает описание по одному. */
	static List<@Nullable Fitting> fittings(@Nullable Device device) {
		if (device == null) {
			return List.of();
		}
		List<@Nullable Fitting> all = device instanceof Fitting one ? List.of(one) : Several.of(device).all();
		for (Fitting one : all) {
			if (one != null) {
				one.check();
			}
		}
		return all.stream().allMatch(one -> one == null) ? List.of() : Collections.unmodifiableList(all);
	}
}
