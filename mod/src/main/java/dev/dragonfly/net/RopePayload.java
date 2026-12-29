package dev.dragonfly.net;

import dev.dragonfly.construct.Knot;
import io.netty.buffer.ByteBuf;
import java.util.List;
import java.util.Optional;
import java.util.function.IntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ByIdMap;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * Верёвка, какой её рисовать.
 *
 * @param thread номер нити: пока её перевязывают, он тот же
 * @param step   после какого шага движка она такая
 * @param holder номер существа, у которого в руке один из концов; −1 — оба завязаны
 * @param hand   который это конец: 0 — первый, 1 — второй
 * @param from   как держится первый конец
 * @param to     и второй
 * @param nodes  концы и все изгибы по порядку
 * @param rest   сколько её выдано, блоков
 * @param strain как сильно она натянута: 1 — вот-вот лопнет
 * @param fixed  руками её не взять: так велел мод
 * @param look   кто её рисует, если не основа
 */
public record RopePayload(int thread, int step, int holder, int hand, Knot.Kind from, Knot.Kind to, List<Node> nodes, float rest, float strain, boolean fixed, Optional<Identifier> look) implements CustomPacketPayload {
	/**
	 * @param cell клетка мира или двора
	 * @param off  место от её угла, блоков
	 */
	public record Node(BlockPos cell, Vector3fc off) {
		static final StreamCodec<ByteBuf, Node> CODEC = StreamCodec.composite(BlockPos.STREAM_CODEC, Node::cell, ByteBufCodecs.VECTOR3F, Node::off, Node::new);

		public static Node of(BlockPos cell, Vec3 at) {
			return new Node(cell, new Vector3f((float) (at.x - cell.getX()), (float) (at.y - cell.getY()), (float) (at.z - cell.getZ())));
		}

		/** В мире или во дворе, как и сама клетка. */
		public Vec3 at() {
			// не cell.getX() + off.x(): это считалось бы во float, а двор за тридцать миллионов блоков
			return Vec3.atLowerCornerOf(cell).add(off.x(), off.y(), off.z());
		}
	}

	/** Меньше этого на глаз не отличить: блоков и доли прочности. */
	private static final float SAME = 1 / 64f, STEADY = 1 / 32f;

	private static final IntFunction<Knot.Kind> KIND = ByIdMap.continuous(Knot.Kind::ordinal, Knot.Kind.values(), ByIdMap.OutOfBoundsStrategy.ZERO);
	private static final StreamCodec<ByteBuf, Knot.Kind> KNOT = ByteBufCodecs.idMapper(KIND, Knot.Kind::ordinal);

	public static final Type<RopePayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "rope"));
	public static final StreamCodec<ByteBuf, RopePayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, RopePayload::thread, ByteBufCodecs.VAR_INT, RopePayload::step,
			ByteBufCodecs.INT, RopePayload::holder, ByteBufCodecs.VAR_INT, RopePayload::hand, KNOT, RopePayload::from, KNOT, RopePayload::to,
			Node.CODEC.apply(ByteBufCodecs.list()), RopePayload::nodes, ByteBufCodecs.FLOAT, RopePayload::rest, ByteBufCodecs.FLOAT, RopePayload::strain,
			ByteBufCodecs.BOOL, RopePayload::fixed, ByteBufCodecs.optional(Identifier.STREAM_CODEC), RopePayload::look, RopePayload::new);

	/** Не отличить ли её на вид от этой. Где рука, игрок знает и сам. */
	public boolean like(RopePayload other) {
		if (holder != other.holder || hand != other.hand || from != other.from || to != other.to || nodes.size() != other.nodes.size()
				|| Math.abs(rest - other.rest) > SAME || Math.abs(strain - other.strain) > STEADY || (strain == 0) != (other.strain == 0)) {
			return false;
		}
		int held = holder == -1 ? -1 : hand == 0 ? 0 : nodes.size() - 1;
		for (int i = 0; i < nodes.size(); i++) {
			if (i != held && nodes.get(i).at().distanceToSqr(other.nodes.get(i).at()) > SAME * SAME) {
				return false;
			}
		}
		return true;
	}

	@Override
	public Type<RopePayload> type() {
		return TYPE;
	}
}
