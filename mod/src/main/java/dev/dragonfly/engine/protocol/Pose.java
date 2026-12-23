package dev.dragonfly.engine.protocol;

import java.nio.ByteBuffer;
import org.joml.Quaterniondc;

/**
 * Место и поворот тела: где в мире его нулевой угол. Координаты — номер блока в старших 32 битах и доля блока в младших, поэтому
 * точность одна и у нуля, и на краю мира. Поворот — кватернион, единица равна 2³⁰.
 */
public record Pose(long x, long y, long z, int turnX, int turnY, int turnZ, int turnW) {
	private static final double BLOCK = 0x1p32;
	private static final double UNIT = 0x1p30;

	public static final Pose ZERO = new Pose(0, 0, 0, 0, 0, 0, 1 << 30);

	public static Pose of(double x, double y, double z, Quaterniondc turn) {
		double scale = UNIT / Math.sqrt(turn.lengthSquared());
		return new Pose(fixed(x), fixed(y), fixed(z), (int) Math.rint(turn.x() * scale), (int) Math.rint(turn.y() * scale), (int) Math.rint(turn.z() * scale),
				(int) Math.rint(turn.w() * scale));
	}

	/** Блоки → координата движка. */
	public static long fixed(double blocks) {
		return Math.round(blocks * BLOCK);
	}

	/** Координата движка → блоки. */
	public static double blocks(long fixed) {
		return fixed / BLOCK;
	}

	public static double unit(int part) {
		return part / UNIT;
	}

	public static Pose read(ByteBuffer b) {
		return new Pose(b.getLong(), b.getLong(), b.getLong(), b.getInt(), b.getInt(), b.getInt(), b.getInt());
	}

	public void write(ByteBuffer b) {
		b.putLong(x).putLong(y).putLong(z).putInt(turnX).putInt(turnY).putInt(turnZ).putInt(turnW);
	}
}
