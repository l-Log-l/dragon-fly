package dev.dragonfly.construct;

import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Волна, которая проходит по конструкции, когда её собирают или сажают: блок за блоком подпрыгивает и садится на место, как будто его
 * только что приклеили. Блоки при этом никуда не деваются — это лишь то, что видят игроки. Сервер знает о ней одно: сколько ждать.
 *
 * @param heart   клетка двора, от которой она расходится: стапель, киль или блок под киянкой
 * @param reach   сколько блоков от неё до самого дальнего угла
 * @param landing посадка: волна идёт от краёв к сердцу
 * @param glued   склеено клеем: в швах виден мёд
 */
public record Wave(BlockPos heart, float reach, boolean landing, boolean glued) {
	public static final StreamCodec<ByteBuf, Wave> STREAM_CODEC = StreamCodec.composite(BlockPos.STREAM_CODEC, Wave::heart, ByteBufCodecs.FLOAT, Wave::reach,
			ByteBufCodecs.BOOL, Wave::landing, ByteBufCodecs.BOOL, Wave::glued, Wave::new);

	/** За сколько секунд волна доходит до края: маленькой лодке хватает мига, большому кораблю — чуть больше секунды. */
	private static final double LEAST = 0.4, MOST = 1.2, START = 0.3, PER_BLOCK = 1 / 40.0;
	/** Настолько вразнобой начинают соседи, столько блок в прыжке и столько ещё подрагивает, с. */
	public static final double JITTER = 0.06, HOP = 0.26, SETTLE = 0.24;
	/** Во столько раз быстрее идёт посадка: корабль уже дома, и ждать нечего. */
	private static final double LANDING = 1 / 0.6;
	/** Игрок видит конструкцию позже, чем она есть, и мог не успеть собрать картинку: столько тиков запаса. */
	private static final int SPARE = 4;

	/** Волна по всей этой конструкции. */
	public static Wave over(Construct construct, BlockPos heart, boolean landing, boolean glued) {
		Vec3 from = Vec3.atCenterOf(heart.subtract(construct.zero));
		AABB box = construct.solid();
		double x = Math.max(from.x - box.minX, box.maxX - from.x), y = Math.max(from.y - box.minY, box.maxY - from.y), z = Math.max(from.z - box.minZ, box.maxZ - from.z);
		return new Wave(heart, (float) Math.sqrt(x * x + y * y + z * z), landing, glued);
	}

	/** Во сколько раз быстрее обычного идут её часы. */
	public double pace() {
		return landing ? LANDING : 1;
	}

	/** За сколько секунд её часов фронт доходит от сердца до края. */
	public double spread() {
		return Math.clamp(START + reach * PER_BLOCK, LEAST, MOST);
	}

	/** Сколько она идёт вся, в секундах её часов. */
	public double length() {
		return spread() + JITTER + HOP + SETTLE;
	}

	/** Сколько тиков конструкции стоять на месте, пока игроки её досматривают. */
	int ticks() {
		return (int) Math.ceil(length() / pace() * 20) + SPARE;
	}
}
