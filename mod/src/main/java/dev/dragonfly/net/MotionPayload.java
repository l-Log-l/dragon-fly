package dev.dragonfly.net;

import dev.dragonfly.construct.Rooms;
import dev.dragonfly.engine.protocol.Pose;
import io.netty.buffer.ByteBuf;
import java.util.List;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;

/** Где конструкции на шаге физики {@code step}. Кого здесь нет, тот с прошлого шага не двигался, а если нет никого, следующей вести не ждать. */
public record MotionPayload(int step, List<Motion> motions) implements CustomPacketPayload {
	/**
	 * @param velocity скорость центра масс
	 * @param center где он сам, от нуля конструкции
	 * @param fills что налито в её отсеки; о каком не сказано, тот сух
	 */
	public record Motion(long id, Pose pose, Vec3 velocity, Vec3 spin, Vec3 center, List<Rooms.Fill> fills) {
		static final StreamCodec<ByteBuf, Motion> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_LONG, Motion::id, PoseCodec.POSE, Motion::pose, PoseCodec.RATE,
				Motion::velocity, PoseCodec.RATE, Motion::spin, PoseCodec.RATE, Motion::center, RoomsPayload.FILL.apply(ByteBufCodecs.list()), Motion::fills, Motion::new);

		public Motion {
			// сухих большинство, и по одному и тому же списку видно, что в них ничего не сменилось
			fills = List.copyOf(fills);
		}
	}

	public static final Type<MotionPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("dragonfly", "motion"));
	public static final StreamCodec<ByteBuf, MotionPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, MotionPayload::step,
			Motion.CODEC.apply(ByteBufCodecs.list()), MotionPayload::motions, MotionPayload::new);

	@Override
	public Type<MotionPayload> type() {
		return TYPE;
	}
}
