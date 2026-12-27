package dev.dragonfly.client.render;

import dev.dragonfly.construct.Frame;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * Часть конструкции, которую видно в этом кадре.
 *
 * @param frame где её конструкция
 * @param zero  нуль конструкции во дворе
 * @param eye   глаз от этого нуля, в её осях
 * @param ship  её номер в {@link dev.dragonfly.client.light.Shine}; 0 — не поместилась
 * @param near  конструкции рядом, по байту на номер, а у непоместившейся — свет мира вокруг: лампы и небо
 */
public record Shown(Piece piece, Frame frame, BlockPos zero, Vec3 eye, int ship, int near) {
	/** Квадрат расстояния от глаза до её середины. */
	public double distance() {
		return eye.distanceToSqr(piece.x() + 8, piece.y() + 8, piece.z() + 8);
	}
}
