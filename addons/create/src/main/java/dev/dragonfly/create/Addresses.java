package dev.dragonfly.create;

import com.mojang.serialization.Codec;
import com.zurrtum.create.content.contraptions.elevator.ElevatorContactBlockEntity;
import com.zurrtum.create.content.kinetics.base.KineticBlockEntity;
import com.zurrtum.create.foundation.blockEntity.IMultiBlockEntityContainer;
import com.zurrtum.create.foundation.blockEntity.SmartBlockEntity;
import java.util.List;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Rotation;

/**
 * Чужие места в данных блоков Create: откуда вал берёт вращение, кто хозяин у куска ленты, куда смотрит табло. Блоки переехали — и места другие. Те, что
 * Create сам считает от своего блока, здесь не тронуты: они переезжают вместе с ним.
 */
final class Addresses {
	/** Место, которого не бывает: увидев его, бак и хранилище поймут, что их переставили, и соберутся заново. */
	private static final BlockPos NOWHERE = BlockPos.ZERO.below(Integer.MAX_VALUE - 1);
	private static final List<String> PLACES = List.of("Source", "Controller", "LastKnownPos", "MirrorParent", "LastPos", "Breaking", "EarlyTargetPos",
			"LastKnownPosition", "DestroyEffect");
	private static final List<String> LISTS = List.of("MirrorChildren", "Targets", "FilteredTargets", "LinkedGauges");
	/** У табло заказов — на уровень глубже: четыре табло в одном блоке. */
	private static final List<String> PANELS = List.of("top_left", "top_right", "bottom_left", "bottom_right");
	private static final List<String> PANEL_LISTS = List.of("Targeting", "TargetedBy", "TargetedByLinks");

	private Addresses() {
	}

	/** Что в этих данных сказано о чужом блоке; {@code null} — ничего. */
	static BlockPos read(CompoundTag tag, String key) {
		return tag.get(key) instanceof IntArrayTag place && place.size() == 3 ? tag.read(key, BlockPos.CODEC).orElse(null) : null;
	}

	/** @param from где блок стоял */
	static void rewrite(SmartBlockEntity entity, CompoundTag tag, BlockPos from, UnaryOperator<BlockPos> moved, Rotation turn) {
		if (entity instanceof KineticBlockEntity) {
			if (turn != Rotation.NONE) {
				// повёрнутый вал крутится в другую сторону: пусть вращение разойдётся по ним заново
				List.of("Source", "Network", "Speed", "Sequence").forEach(tag::remove);
			}
			tag.getCompound("Network").ifPresent(net -> net.getLong("Id").ifPresent(id -> net.putLong("Id", moved.apply(BlockPos.of(id)).asLong())));
		}
		if (entity instanceof IMultiBlockEntityContainer && turn != Rotation.NONE) {
			// хозяин у них — угловой блок, а после поворота угол другой
			tag.remove("Controller");
			tag.store("LastKnownPos", BlockPos.CODEC, NOWHERE);
		}
		places(tag, moved);
		for (String key : LISTS) {
			tag.getList(key).ifPresent(list -> list(list, moved, turn));
		}
		for (String key : PANELS) {
			tag.getCompound(key).ifPresent(panel -> PANEL_LISTS.forEach(each -> panel.getList(each).ifPresent(list -> list(list, moved, turn))));
		}
		if (entity instanceof ElevatorContactBlockEntity) {
			// этаж лифта записан высотой
			tag.getInt("ColumnTarget").ifPresent(floor -> tag.putInt("ColumnTarget", floor + entity.getBlockPos().getY() - from.getY()));
		}
		tag.getCompound("LastException").ifPresent(trouble -> place(trouble, "Position", moved));
	}

	private static void places(CompoundTag tag, UnaryOperator<BlockPos> moved) {
		PLACES.forEach(key -> place(tag, key, moved));
	}

	static void place(CompoundTag tag, String key, UnaryOperator<BlockPos> moved) {
		BlockPos at = read(tag, key);
		if (at != null && !at.equals(NOWHERE)) {
			tag.store(key, BlockPos.CODEC, moved.apply(at));
		}
	}

	/** В списке — места или пары: место и сторона, место и угол табло. */
	private static void list(ListTag list, UnaryOperator<BlockPos> moved, Rotation turn) {
		for (int i = 0; i < list.size(); i++) {
			Tag one = list.get(i);
			if (one instanceof IntArrayTag place && place.size() == 3) {
				int[] at = place.getAsIntArray();
				BlockPos to = moved.apply(new BlockPos(at[0], at[1], at[2]));
				list.set(i, new IntArrayTag(new int[]{to.getX(), to.getY(), to.getZ()}));
			} else if (one instanceof CompoundTag pair) {
				pair(pair, moved, turn);
			}
		}
	}

	private static void pair(CompoundTag pair, UnaryOperator<BlockPos> moved, Rotation turn) {
		for (String key : List.copyOf(pair.keySet())) {
			Tag part = pair.get(key);
			if (part instanceof IntArrayTag) {
				place(pair, key, moved);
			} else if (part instanceof CompoundTag inner) {
				pair(inner, moved, turn);
			} else if (part instanceof StringTag && turn != Rotation.NONE) {
				Codec<Direction> side = Direction.CODEC;
				pair.read(key, side).ifPresent(way -> pair.store(key, side, turn.rotate(way)));
			}
		}
	}
}
