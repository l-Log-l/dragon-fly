package dev.dragonfly.net;

import io.netty.buffer.ByteBuf;
import java.util.function.IntFunction;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ByIdMap;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;

/**
 * От игрока с грави-пушкой: что он сделал. Куда он смотрит, сервер знает и так.
 *
 * @param body  кого он взял, толкнул или закрепил под прицелом; 0 — того, кого держит
 * @param at    за какую точку, от нуля конструкции: чуть глубже поверхности блока, чтобы было видно, чей он
 * @param reach как далеко от глаз её держать, блоков
 * @param deck  на какой конструкции он стоит; 0 — ни на какой
 * @param turn  как её повернуть: от поворота этой палубы, а на земле — в осях мира
 */
public record GunPayload(Act act, long body, Vec3 at, float reach, long deck, Quaternionfc turn) implements CustomPacketPayload {
	public enum Act {
		/** Взял. */
		TAKE,
		/** Повёл дальше: другое расстояние или другой поворот. */
		LEAD,
		DROP, THROW,
		/** Толкнул того, кто под прицелом. */
		PUSH,
		/** Закрепил — или отпустил закреплённого. */
		PIN;

		private static final IntFunction<Act> BY_ID = ByIdMap.continuous(Act::ordinal, values(), ByIdMap.OutOfBoundsStrategy.ZERO);
	}

	public static final Type<GunPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "gun"));
	public static final StreamCodec<ByteBuf, GunPayload> CODEC = StreamCodec.composite(ByteBufCodecs.idMapper(Act.BY_ID, Act::ordinal), GunPayload::act,
			ByteBufCodecs.VAR_LONG, GunPayload::body, Vec3.STREAM_CODEC, GunPayload::at, ByteBufCodecs.FLOAT, GunPayload::reach,
			ByteBufCodecs.VAR_LONG, GunPayload::deck, ByteBufCodecs.QUATERNIONF, GunPayload::turn, GunPayload::new);

	/** О том, кого он уже держит. */
	public static GunPayload held(Act act, float reach, long deck, Quaternionfc turn) {
		return new GunPayload(act, 0, Vec3.ZERO, reach, deck, turn);
	}

	/** О том, кто под прицелом. */
	public static GunPayload aimed(Act act, long body, Vec3 at) {
		return new GunPayload(act, body, at, 0, 0, new Quaternionf());
	}

	@Override
	public Type<GunPayload> type() {
		return TYPE;
	}
}
