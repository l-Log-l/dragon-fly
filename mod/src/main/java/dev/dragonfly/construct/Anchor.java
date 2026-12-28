package dev.dragonfly.construct;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.dragonfly.engine.protocol.Pose;
import dev.dragonfly.yard.Yard;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.jspecify.annotations.Nullable;

/**
 * Конец соединения: за какую клетку он держится и где возле неё сама точка. Клетка переехала — едет и он.
 *
 * @param cell клетка мира или двора
 * @param off  от середины клетки до точки
 * @param turn как повёрнуты оси соединения относительно осей этого места
 * @param air  держится не за блок, а за само место мира
 * @param ship какое место мира заняла конструкция, на которой он был, когда она села; {@code null} — он не с неё
 */
record Anchor(BlockPos cell, Vec3 off, Quaterniondc turn, boolean air, @Nullable BoundingBox ship) {
	/** Вместо места двора у того, кто держится за мир. */
	static final int WORLD = -1;

	private static final Quaterniondc STRAIGHT = new Quaterniond();
	private static final Codec<Quaterniondc> TURN = Codec.DOUBLE.listOf(4, 4)
			.xmap(all -> new Quaterniond(all.get(0), all.get(1), all.get(2), all.get(3)), turn -> List.of(turn.x(), turn.y(), turn.z(), turn.w()));

	static final Codec<Anchor> CODEC = RecordCodecBuilder.create(i -> i.group(
			BlockPos.CODEC.fieldOf("cell").forGetter(Anchor::cell),
			Vec3.CODEC.optionalFieldOf("off", Vec3.ZERO).forGetter(Anchor::off),
			TURN.optionalFieldOf("turn", STRAIGHT).forGetter(Anchor::turn),
			Codec.BOOL.optionalFieldOf("air", false).forGetter(Anchor::air),
			BoundingBox.CODEC.optionalFieldOf("ship").forGetter(anchor -> Optional.ofNullable(anchor.ship))
	).apply(i, (cell, off, turn, air, ship) -> new Anchor(cell, off, turn, air, ship.orElse(null))));

	/** @param at точка — в мире или во дворе, как и сама клетка */
	static Anchor of(BlockPos cell, Vec3 at, Quaterniondc turn, boolean air) {
		return new Anchor(cell, at.subtract(Vec3.atCenterOf(cell)), turn, air, null);
	}

	Vec3 at() {
		return Vec3.atCenterOf(cell).add(off);
	}

	/** На каком он месте двора; {@link #WORLD} — в мире. */
	int plot() {
		return Yard.contains(cell) ? Yard.plot(cell.getX(), cell.getZ()) : WORLD;
	}

	Spot spot() {
		return new Spot(air ? null : cell, at());
	}

	/** Где он и как повёрнут, если считать от этой клетки: от нуля конструкции или мира. */
	Pose pose(Vec3i zero) {
		Vec3 from = Vec3.atCenterOf(cell.subtract(zero)).add(off);
		return Pose.of(from.x, from.y, from.z, turn);
	}

	/**
	 * Он же после переезда.
	 *
	 * @param ship какое место мира заняла вся его конструкция; {@code null} — переехала не в мир
	 */
	Anchor moved(Placement there, @Nullable BoundingBox ship) {
		Frame quarter = Placement.quarter(there.turn());
		return new Anchor(there.of(cell), quarter.turnOut(off), quarter.turn().mul(turn, new Quaterniond()), air, ship);
	}
}
