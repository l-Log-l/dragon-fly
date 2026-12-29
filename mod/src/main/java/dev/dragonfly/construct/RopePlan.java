package dev.dragonfly.construct;

import dev.dragonfly.api.physics.Hook;
import dev.dragonfly.api.physics.Rope;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Верёвка, которую только задумали. */
public final class RopePlan implements Rope.Plan {
	/** Длину не назвали. */
	private static final float LOOSE = -1;

	private final Spot a, b;
	private float length = LOOSE, strength = Float.MAX_VALUE;
	private ItemStack drops = ItemStack.EMPTY;
	private boolean fixed;
	private @Nullable Identifier look;

	public RopePlan(Hook a, Hook b) {
		this.a = (Spot) a;
		this.b = (Spot) b;
	}

	@Override
	public RopePlan length(double blocks) {
		length = ServerRope.longest(blocks);
		return this;
	}

	@Override
	public RopePlan strength(double most) {
		strength = Numbers.most(most, "прочность");
		return this;
	}

	@Override
	public RopePlan drops(ItemStack stack) {
		drops = stack.copy();
		return this;
	}

	@Override
	public RopePlan fixed() {
		fixed = true;
		return this;
	}

	@Override
	public RopePlan look(Identifier look) {
		this.look = look;
		return this;
	}

	@Override
	public Rope add(ServerLevel level) {
		Links links = ServerConstructs.of(level).links();
		boolean holds = links.holds(a.pos()) && links.holds(b.pos());
		Knot from = holds ? Knot.hook(level, a) : loose(a), to = holds ? Knot.hook(level, b) : loose(b);
		double apart = Constructs.toWorld(level, from.at()).distanceTo(Constructs.toWorld(level, to.at()));
		float rest = length == LOOSE ? (float) Math.min(Rigging.loose(apart), Cord.LONGEST) : length;
		ServerRope rope = new ServerRope(UUID.randomUUID(), Cord.spin(), from.anchor(), to.anchor(), from.kind(), to.kind(), rest, strength, List.of(), drops.copy(), fixed, look);
		links.add(rope, holds && apart <= Cord.LONGEST);
		return rope;
	}

	/** Держаться там не за что, но сказать, где это, верёвка должна и тогда. */
	private static Knot loose(Spot spot) {
		Vec3 at = spot.at();
		return new Knot(spot.pos() == null ? BlockPos.containing(at) : spot.pos(), at, spot.pos() == null ? Knot.Kind.AIR : Knot.Kind.FACE);
	}
}
