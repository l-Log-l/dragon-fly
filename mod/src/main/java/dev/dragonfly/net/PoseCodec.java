package dev.dragonfly.net;

import dev.dragonfly.engine.protocol.Pose;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.phys.Vec3;

/**
 * Позы и скорости в пакетах: 24 байта на позу и по шесть на скорость, вращение и центр масс.
 *
 * <p>Место — до 1/65536 блока, шесть байт на ось. Поворот — три меньшие части кватерниона по 15 бит: наибольшую находят по
 * единичной длине; ошибка на сотне блоков от нуля — пара миллиметров.
 */
final class PoseCodec {
	private static final int DROPPED = 16;
	private static final int BITS = 15;
	/** Ни одна из трёх меньших частей не больше √½ целого. */
	private static final double MOST = Math.sqrt(0.5);
	private static final double SCALE = ((1 << BITS - 1) - 1) / MOST;

	static final StreamCodec<ByteBuf, Pose> POSE = StreamCodec.of(PoseCodec::write, PoseCodec::read);
	/** Вектор тремя половинными числами: у скоростей и центра масс важны три знака, а не семь. */
	static final StreamCodec<ByteBuf, Vec3> RATE = StreamCodec.of((b, v) -> {
		b.writeShort(Float.floatToFloat16((float) v.x));
		b.writeShort(Float.floatToFloat16((float) v.y));
		b.writeShort(Float.floatToFloat16((float) v.z));
	}, b -> new Vec3(Float.float16ToFloat(b.readShort()), Float.float16ToFloat(b.readShort()), Float.float16ToFloat(b.readShort())));

	private PoseCodec() {
	}

	private static void place(ByteBuf b, long fixed) {
		long part = fixed + (1L << DROPPED - 1) >> DROPPED;
		b.writeShort((int) (part >> 32));
		b.writeInt((int) part);
	}

	private static long place(ByteBuf b) {
		long high = b.readShort();
		return (high << 32 | b.readUnsignedInt()) << DROPPED;
	}

	private static void write(ByteBuf b, Pose pose) {
		place(b, pose.x());
		place(b, pose.y());
		place(b, pose.z());
		double[] q = {Pose.unit(pose.turnX()), Pose.unit(pose.turnY()), Pose.unit(pose.turnZ()), Pose.unit(pose.turnW())};
		int largest = 0;
		for (int i = 1; i < 4; i++) {
			if (Math.abs(q[i]) > Math.abs(q[largest])) {
				largest = i;
			}
		}
		// кватернион с другим знаком — тот же поворот: наибольшую часть можно считать положительной
		double sign = q[largest] < 0 ? -SCALE : SCALE;
		long packed = largest;
		for (int i = 0; i < 4; i++) {
			if (i != largest) {
				packed = packed << BITS | Math.round(q[i] * sign) & (1 << BITS) - 1;
			}
		}
		b.writeShort((int) (packed >> 32));
		b.writeInt((int) packed);
	}

	private static Pose read(ByteBuf b) {
		long x = place(b), y = place(b), z = place(b);
		long packed = (long) b.readUnsignedShort() << 32 | b.readUnsignedInt();
		int largest = (int) (packed >> 3 * BITS) & 3;
		double[] q = new double[4];
		double rest = 1;
		for (int i = 3, shift = 0; i >= 0; i--) {
			if (i != largest) {
				int part = (int) (packed >> shift) << 32 - BITS >> 32 - BITS;
				q[i] = part / SCALE;
				rest -= q[i] * q[i];
				shift += BITS;
			}
		}
		q[largest] = Math.sqrt(Math.max(rest, 0));
		return new Pose(x, y, z, turn(q[0]), turn(q[1]), turn(q[2]), turn(q[3]));
	}

	private static int turn(double part) {
		return (int) Math.rint(part * 0x1p30);
	}
}
