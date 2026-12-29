package dev.dragonfly.create;

import com.zurrtum.create.AllBlocks;
import com.zurrtum.create.api.connectivity.ConnectivityHandler;
import com.zurrtum.create.content.kinetics.belt.BeltBlock;
import com.zurrtum.create.content.kinetics.belt.BeltBlockEntity;
import com.zurrtum.create.foundation.blockEntity.IMultiBlockEntityContainer;
import com.zurrtum.create.foundation.blockEntity.SmartBlockEntity;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;

/** Баки, хранилища и ленты, которые порвало: часть уехала, а часть нет. Целые переезжают как есть. */
final class Vessels {
	private Vessels() {
	}

	static void mend(ServerLevel level, Map<SmartBlockEntity, Relocation.Arrived> arrived, UnaryOperator<BlockPos> moved) {
		Set<BlockPos> bereft = new HashSet<>();
		List<Runnable> work = new ArrayList<>();
		arrived.forEach((entity, about) -> {
			if (!Relocation.vessel(entity)) {
				return;
			}
			IMultiBlockEntityContainer part = (IMultiBlockEntityContainer) entity;
			BlockPos host = about.controller();
			if (moved.apply(host).equals(host)) {
				// хозяин остался: эта часть отныне сама по себе, а тот пересчитает, что у него осталось
				bereft.add(host);
				work.add(() -> part.removeController(true));
			} else if (part.isController() && !whole(level, part, entity)) {
				work.add(() -> {
					split(entity);
					// кто остался на старом месте, тот без хозяина
					cells(part, about.from(), cell -> {
						BlockEntity rest = level.getBlockEntity(cell);
						if (rest != null && rest.getType() == entity.getType() && ((IMultiBlockEntityContainer) rest).getController().equals(about.from())) {
							((IMultiBlockEntityContainer) rest).removeController(true);
						}
					});
				});
			}
		});
		for (BlockPos host : bereft) {
			if (level.getBlockEntity(host) instanceof IMultiBlockEntityContainer container) {
				work.add(() -> split((BlockEntity) container));
			}
		}
		work.forEach(Runnable::run);
	}

	/** Все ли его части с ним. */
	private static boolean whole(ServerLevel level, IMultiBlockEntityContainer host, BlockEntity entity) {
		boolean[] whole = {true};
		cells(host, entity.getBlockPos(), cell -> whole[0] &= level.getBlockEntity(cell) instanceof IMultiBlockEntityContainer part
				&& part.getController().equals(entity.getBlockPos()));
		return whole[0];
	}

	/** Клетки бака или хранилища, если его угол — здесь. */
	private static void cells(IMultiBlockEntityContainer host, BlockPos corner, Consumer<BlockPos> each) {
		int length = host.getHeight(), width = host.getWidth();
		for (int i = 0; i < length; i++) {
			for (int j = 0; j < width; j++) {
				for (int k = 0; k < width; k++) {
					each.accept(switch (host.getMainConnectionAxis()) {
						case X -> corner.offset(i, j, k);
						case Y -> corner.offset(j, i, k);
						case Z -> corner.offset(j, k, i);
					});
				}
			}
		}
	}

	@SuppressWarnings("unchecked")
	private static <T extends BlockEntity & IMultiBlockEntityContainer> void split(BlockEntity entity) {
		ConnectivityHandler.splitMulti((T) entity);
	}

	/**
	 * Порванная лента: и то, что уехало, и то, что осталось, рассыпается, как если бы её разрубили, — Create чинить ленты не умеет.
	 *
	 * @param left кто снят со старого места
	 */
	static void tear(ServerLevel level, List<BeltBlockEntity> left, Collection<SmartBlockEntity> arrived) {
		Set<BlockPos> torn = new HashSet<>();
		for (BeltBlockEntity belt : left) {
			ends(belt, next -> {
				if (level.getBlockState(next).is(AllBlocks.BELT)) {
					torn.add(next);
				}
			});
		}
		for (SmartBlockEntity entity : arrived) {
			if (entity instanceof BeltBlockEntity belt) {
				ends(belt, next -> {
					if (!level.getBlockState(next).is(AllBlocks.BELT)) {
						torn.add(belt.getBlockPos());
					}
				});
			}
		}
		for (BlockPos pos : torn) {
			if (level.getBlockState(pos).is(AllBlocks.BELT)) {
				level.destroyBlock(pos, true);
			}
		}
	}

	/** Соседи этого куска по ленте. */
	private static void ends(BeltBlockEntity belt, Consumer<BlockPos> each) {
		for (int i = 0; i < 2; i++) {
			BlockPos next = BeltBlock.nextSegmentPosition(belt.getBlockState(), belt.getBlockPos(), i == 0);
			if (next != null) {
				each.accept(next);
			}
		}
	}
}
