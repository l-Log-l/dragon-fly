package dev.dragonfly.client.isle;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.dragonfly.DragonFly;
import java.io.BufferedReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Коробка блоков: островок, плот, ящик. Снаружи — воздух. */
final class Grid {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/isle");
	static final BlockState AIR = Blocks.AIR.defaultBlockState();

	final int wide, high, deep;
	private final BlockState[] states;

	Grid(int wide, int high, int deep) {
		this.wide = wide;
		this.high = high;
		this.deep = deep;
		states = new BlockState[wide * high * deep];
		Arrays.fill(states, AIR);
	}

	private Grid(Grid from) {
		wide = from.wide;
		high = from.high;
		deep = from.deep;
		states = from.states.clone();
	}

	static Grid of(BlockState one) {
		Grid grid = new Grid(1, 1, 1);
		grid.set(0, 0, 0, one);
		return grid;
	}

	Grid copy() {
		return new Grid(this);
	}

	boolean has(int x, int y, int z) {
		return x >= 0 && x < wide && y >= 0 && y < high && z >= 0 && z < deep;
	}

	BlockState get(int x, int y, int z) {
		return has(x, y, z) ? states[(y * deep + z) * wide + x] : AIR;
	}

	void set(int x, int y, int z, BlockState state) {
		if (has(x, y, z)) {
			states[(y * deep + z) * wide + x] = state;
		}
	}

	boolean isEmpty() {
		return Arrays.stream(states).allMatch(BlockState::isAir);
	}

	/**
	 * Читает рисунок из {@code assets/dragonfly/isle}: сначала какая буква какой блок, потом слои. Испорченный ресурспаком рисунок — не повод
	 * ронять экран: чего не понять, там пусто.
	 */
	static Grid read(String name) {
		List<List<String>> layers = new ArrayList<>();
		Map<Character, BlockState> letters = new HashMap<>();
		try (BufferedReader from = Minecraft.getInstance().getResourceManager().openAsReader(DragonFly.id("isle/" + name + ".txt"))) {
			List<String> layer = null;
			for (String line = from.readLine(); line != null; line = from.readLine()) {
				if (line.startsWith("= ")) {
					int y = Integer.parseInt(line.substring(2).strip());
					while (layers.size() <= y) {
						layers.add(new ArrayList<>());
					}
					layer = layers.get(y);
				} else if (layer != null && !line.isBlank()) {
					layer.add(line);
				} else if (layer == null && line.length() > 2 && line.charAt(1) == ' ') {
					letters.put(line.charAt(0), BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, line.substring(2).strip(), false).blockState());
				}
			}
		} catch (IOException | CommandSyntaxException | NumberFormatException broken) {
			LOG.warn("Рисунок {} не прочитать: {}", name, broken.toString());
		}
		int wide = 1, deep = 1;
		for (List<String> layer : layers) {
			deep = Math.max(deep, layer.size());
			wide = Math.max(wide, layer.stream().mapToInt(String::length).max().orElse(0));
		}
		Grid grid = new Grid(Math.min(wide, 16), Math.clamp(layers.size(), 1, 32), Math.min(deep, 16));
		for (int y = 0; y < layers.size(); y++) {
			for (int z = 0; z < layers.get(y).size(); z++) {
				String row = layers.get(y).get(z);
				for (int x = 0; x < row.length(); x++) {
					grid.set(x, y, z, letters.getOrDefault(row.charAt(x), AIR));
				}
			}
		}
		return grid;
	}
}
