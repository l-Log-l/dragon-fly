package dev.dragonfly.bench;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Каменная площадка и всё, что на ней стоит. */
final class Arena {
	/** Высота, с которой начинается воздух. */
	static final int GROUND = -60;
	private static final int REACH = 60;
	/** Обновить у игроков, соседей не трогать. */
	private static final int QUIETLY = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

	private record Crate(BlockPos from, BlockPos to, Vec3 velocity, Vec3 spin) {
		Vec3 center() {
			return new Vec3(from.getX() + to.getX() + 1, from.getY() + to.getY() + 1, from.getZ() + to.getZ() + 1).scale(0.5);
		}
	}

	final ServerLevel level;
	final Rival rival;
	private final List<BlockPos> placed = new ArrayList<>();
	private final List<Crate> crates = new ArrayList<>();
	private final Map<Object, Integer> numbers = new IdentityHashMap<>();

	Arena(ServerLevel level, Rival rival) {
		this.level = level;
		this.rival = rival;
		for (BlockPos pos : BlockPos.betweenClosed(-REACH, GROUND - 1, -REACH, REACH, GROUND - 1, REACH)) {
			level.setBlock(pos, Blocks.SMOOTH_STONE.defaultBlockState(), QUIETLY);
		}
		// в мире от прошлого замера могла остаться его последняя сцена
		for (BlockPos pos : BlockPos.betweenClosed(-REACH, GROUND, -REACH, REACH, GROUND + 40, REACH)) {
			if (!level.getBlockState(pos).isAir()) {
				level.setBlock(pos, Blocks.AIR.defaultBlockState(), QUIETLY);
			}
		}
	}

	void set(int x, int y, int z, Block block) {
		BlockPos pos = new BlockPos(x, y, z);
		level.setBlock(pos, block.defaultBlockState(), QUIETLY);
		placed.add(pos);
	}

	void crate(int x, int y, int z, int across, int up, int along, Block block, Vec3 velocity, Vec3 spin) {
		BlockPos from = new BlockPos(x, y, z), to = from.offset(across - 1, up - 1, along - 1);
		for (BlockPos pos : BlockPos.betweenClosed(from, to)) {
			set(pos.getX(), pos.getY(), pos.getZ(), block);
		}
		crates.add(new Crate(from, to, velocity, spin));
	}

	/** Собирает все ящики за один тик и толкает их. Возвращает, скольких мод не собрал. */
	int assemble() {
		Map<Vec3, Crate> waiting = new HashMap<>();
		for (Crate crate : crates) {
			rival.assemble(level, crate.from, crate.to);
			waiting.put(rounded(crate.center()), crate);
		}
		numbers.clear();
		for (Rival.Body body : rival.bodies(level)) {
			numbers.put(body.handle(), numbers.size());
			Crate crate = waiting.remove(rounded(body.center()));
			if (crate == null) {
				throw new IllegalStateException("неизвестная конструкция у " + body.center());
			}
			if (!crate.velocity.equals(Vec3.ZERO) || !crate.spin.equals(Vec3.ZERO)) {
				rival.launch(level, body.handle(), crate.velocity, crate.spin);
			}
		}
		return waiting.size();
	}

	private static Vec3 rounded(Vec3 at) {
		return new Vec3(Math.round(at.x * 2) / 2.0, Math.round(at.y * 2) / 2.0, Math.round(at.z * 2) / 2.0);
	}

	/** Номер конструкции на всю сцену; новые, если она раскололась, получают следующие. */
	int number(Object handle) {
		return numbers.computeIfAbsent(handle, fresh -> numbers.size());
	}

	void clear() {
		rival.clear(level);
		placed.forEach(pos -> level.setBlock(pos, Blocks.AIR.defaultBlockState(), QUIETLY));
		placed.clear();
		crates.clear();
	}
}
