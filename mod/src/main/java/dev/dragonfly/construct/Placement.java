package dev.dragonfly.construct;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;

/** Переезд клеток: {@code from} встаёт на место {@code to}, остальные — вокруг неё, повернувшись на четверти оборота. */
public record Placement(Vec3i from, Rotation turn, Vec3i to) {
	static final Codec<Placement> CODEC = RecordCodecBuilder.create(i -> i.group(
			Vec3i.CODEC.fieldOf("from").forGetter(Placement::from),
			Rotation.CODEC.fieldOf("turn").forGetter(Placement::turn),
			Vec3i.CODEC.fieldOf("to").forGetter(Placement::to)
	).apply(i, Placement::new));

	/** Все на прежних местах. */
	public static final Placement STAY = shift(Vec3i.ZERO);
	/** У сильнее накренившейся конструкции палуба уже не пол: 45°. */
	public static final double UPRIGHT = Math.sqrt(0.5);

	public static Placement shift(Vec3i by) {
		return new Placement(Vec3i.ZERO, Rotation.NONE, by);
	}

	public long of(long cell) {
		int x = BlockPos.getX(cell) - from.getX(), y = BlockPos.getY(cell) - from.getY() + to.getY(), z = BlockPos.getZ(cell) - from.getZ();
		return switch (turn) {
			case NONE -> BlockPos.asLong(to.getX() + x, y, to.getZ() + z);
			case CLOCKWISE_90 -> BlockPos.asLong(to.getX() - z, y, to.getZ() + x);
			case CLOCKWISE_180 -> BlockPos.asLong(to.getX() - x, y, to.getZ() - z);
			case COUNTERCLOCKWISE_90 -> BlockPos.asLong(to.getX() + z, y, to.getZ() - x);
		};
	}

	public BlockPos of(BlockPos cell) {
		return BlockPos.of(of(cell.asLong()));
	}

	/** Обратный переезд. */
	public Placement back() {
		Rotation back = switch (turn) {
			case CLOCKWISE_90 -> Rotation.COUNTERCLOCKWISE_90;
			case COUNTERCLOCKWISE_90 -> Rotation.CLOCKWISE_90;
			default -> turn;
		};
		return new Placement(to, back, from);
	}

	/** То же место, но сдвинутое. */
	Placement moved(Vec3i by) {
		return new Placement(from, turn, to.offset(by));
	}

	/** Поза конструкции с нулём {@code from}, в которой её блоки видны ровно там, куда переезжают. */
	public Frame frame() {
		// клетка поворачивается вокруг своей середины, а конструкция — вокруг угла
		Vec3 middle = quarter(turn).out(0.5, 0, 0.5);
		return new Frame(to.getX() + 0.5 - middle.x, to.getY(), to.getZ() + 0.5 - middle.z, quarter(turn).turn());
	}

	/** Поза, в которой всё лишь повёрнуто на столько четвертей. */
	static Frame quarter(Rotation turn) {
		return new Frame(0, 0, 0, new Quaterniond().rotateY(-Math.PI / 2 * turn.ordinal()));
	}

	/** На сколько четвертей она примерно повёрнута вокруг вертикали. */
	static Rotation quarter(Frame frame) {
		Rotation best = Rotation.NONE;
		for (Rotation turn : Rotation.values()) {
			if (Math.abs(frame.turn().dot(quarter(turn).turn())) > Math.abs(frame.turn().dot(quarter(best).turn()))) {
				best = turn;
			}
		}
		return best;
	}

	/** Ближайший поворот, при котором её блоки стоят вровень с блоками мира, хоть бы и на боку: таких двадцать четыре. */
	public static Quaterniond square(Quaterniondc turn) {
		Quaterniond best = new Quaterniond();
		for (int i = 0; i < 64; i++) {
			Quaterniond next = new Quaterniond().rotationXYZ(Math.PI / 2 * (i & 3), Math.PI / 2 * (i >> 2 & 3), Math.PI / 2 * (i >> 4));
			if (Math.abs(next.dot(turn)) > Math.abs(best.dot(turn)) + 1e-9) {
				best = next;
			}
		}
		return best;
	}

	/** Где в мире клетки конструкции, если она стоит так: примерно, до блока и до четверти оборота. */
	static Placement about(Vec3i zero, Frame frame) {
		return new Placement(zero, quarter(frame), BlockPos.containing(frame.out(0.5, 0.5, 0.5)));
	}

	/**
	 * Место на сетке мира, ближайшее к позе конструкции. Поворачивать блоки игра умеет только вокруг вертикали, поэтому опрокинутая
	 * сначала встанет на киль — там, где лежит, и вокруг самой длинной своей стороны: так её краям идти ближе всего.
	 *
	 * @param zero её нуль
	 * @param box  коробка её блоков, от нуля
	 */
	public static Placement nearest(Vec3i zero, Frame frame, AABB box) {
		Frame lies = new Frame(0, 0, 0, frame.turn());
		AABB size = AABB.ofSize(Vec3.ZERO, box.getXsize(), box.getYsize(), box.getZsize());
		Rotation best = quarter(frame);
		for (Rotation turn : Rotation.values()) {
			if (lies.apart(quarter(turn), size) < lies.apart(quarter(best), size) - 1e-6) {
				best = turn;
			}
		}
		Vec3 middle = box.getCenter();
		Vec3 off = frame.out(middle.x, middle.y, middle.z).subtract(new Placement(zero, best, Vec3i.ZERO).frame().out(middle.x, middle.y, middle.z));
		return new Placement(zero, best, new Vec3i((int) Math.round(off.x), (int) Math.round(off.y), (int) Math.round(off.z)));
	}
}
