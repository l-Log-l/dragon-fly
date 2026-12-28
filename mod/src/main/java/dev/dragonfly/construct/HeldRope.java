package dev.dragonfly.construct;

import dev.dragonfly.api.physics.Loss;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Верёвка, один конец которой в руке у игрока. На диск она не ложится: моток всё ещё у него в сумке, и пропасть здесь нечему. */
final class HeldRope extends Cord {
	/** Рука, которая сдвинулась меньше, не сдвинулась, блоков. */
	private static final double STILL = 1 / 256.0;

	final ServerPlayer holder;
	/** Который из концов у него. */
	final int hand;
	/** Сколько блоков верёвки, по последнему счёту, ещё в мотке. */
	int left = Integer.MAX_VALUE;

	/** @param rest сколько её выдать, чтобы в руке она никого не тянула, блоков */
	HeldRope(int thread, ServerPlayer holder, int hand, Knot tied, float rest, float strength, List<Kink> kinks) {
		super(UUID.randomUUID(), thread, hand == 0 ? grip(holder).anchor() : tied.anchor(), hand == 0 ? tied.anchor() : grip(holder).anchor(),
				hand == 0 ? Knot.Kind.AIR : tied.kind(), hand == 0 ? tied.kind() : Knot.Kind.AIR, rest, strength, kinks);
		this.holder = holder;
		this.hand = hand;
	}

	/** Где его рука. */
	private static Knot grip(ServerPlayer holder) {
		Vec3 at = holder.getRopeHoldPosition(1);
		return new Knot(BlockPos.containing(at), at, Knot.Kind.AIR);
	}

	/** Узел на другом её конце. */
	Knot tied() {
		return knot(1 - hand);
	}

	/** Конец идёт за рукой. */
	void follow() {
		Knot now = grip(holder);
		if (now.at().distanceToSqr(end(hand).at()) > STILL * STILL) {
			hook(hand, now);
		}
	}

	/** Сколько её было бы нужно, если завязать этот конец здесь: в мире, блоков. */
	double span(Vec3 there) {
		List<Vec3> path = path();
		path.set(hand == 0 ? 0 : path.size() - 1, there);
		return length(path);
	}

	@Override
	void last(Loss why) {
		// отвязалась — от блока, выскользнула — из руки
		links.rigging().gone(this, why == Loss.REMOVED ? null : links.world(end(why == Loss.UNHOOKED ? 1 - hand : hand).at()));
	}

	/** Для модов её ещё не было. */
	@Override
	void farewell(Loss why) {
	}
}
