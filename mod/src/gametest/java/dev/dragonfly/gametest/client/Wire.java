package dev.dragonfly.gametest.client;

import dev.dragonfly.net.BlowPayload;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Queue;
import java.util.Random;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import org.jspecify.annotations.Nullable;

/** Провод между игроком и сервером. Считает, каких пакетов мода сколько прошло, и держит каждый пакет в пути столько тиков, сколько велено. */
public final class Wire {
	/** Натянутый провод: через него пойдёт следующее подключение. */
	public static volatile @Nullable Wire stretched;

	/** Сколько каких пакетов мода прошло в обе стороны. */
	final Map<String, Integer> passed = new ConcurrentSkipListMap<>();
	/** О каких ударах сказал клиент. */
	final Queue<BlowPayload> blows = new ConcurrentLinkedQueue<>();
	private final AtomicLong now = new AtomicLong();
	private volatile int lag, jitter;
	private volatile @Nullable Strand strand;

	/** С этой минуты пакет идёт {@code lag} тиков и ещё сколько-то, но не больше {@code jitter}. Порядок не меняется: так ведёт себя TCP. */
	void lag(int lag, int jitter) {
		this.lag = lag;
		this.jitter = jitter;
	}

	void tick() {
		now.incrementAndGet();
		Strand strand = this.strand;
		if (strand != null) {
			strand.channel.eventLoop().execute(strand::pass);
		}
	}

	public ChannelDuplexHandler strand() {
		return strand = new Strand();
	}

	private void count(Object packet) {
		CustomPacketPayload payload = switch (packet) {
			case BundlePacket<?> bundle -> {
				bundle.subPackets().forEach(this::count);
				yield null;
			}
			case ClientboundCustomPayloadPacket custom -> custom.payload();
			case ServerboundCustomPayloadPacket custom -> custom.payload();
			default -> null;
		};
		if (payload != null && payload.type().id().getNamespace().equals("dragonfly")) {
			passed.merge(payload.type().id().getPath(), 1, Integer::sum);
		}
		if (payload instanceof BlowPayload blow) {
			blows.add(blow);
		}
	}

	private record Parcel(long due, Runnable arrive) {
	}

	/** Одно подключение. Всё здесь происходит в его потоке. */
	private final class Strand extends ChannelDuplexHandler {
		private final Queue<Parcel> in = new ArrayDeque<>(), out = new ArrayDeque<>();
		private final Random random = new Random(1);
		private Channel channel;

		@Override
		public void handlerAdded(ChannelHandlerContext context) {
			channel = context.channel();
		}

		@Override
		public void channelRead(ChannelHandlerContext context, Object packet) {
			count(packet);
			send(in, packet, () -> context.fireChannelRead(packet));
		}

		@Override
		public void write(ChannelHandlerContext context, Object packet, ChannelPromise sent) {
			count(packet);
			send(out, packet, () -> context.writeAndFlush(packet, sent));
		}

		private void send(Queue<Parcel> way, Object packet, Runnable arrive) {
			if (way.isEmpty() && (lag == 0 || !(packet instanceof Packet))) {
				arrive.run();
			} else {
				way.add(new Parcel(now.get() + lag + random.nextInt(jitter + 1), arrive));
			}
		}

		private void pass() {
			pass(in);
			pass(out);
		}

		private void pass(Queue<Parcel> way) {
			while (!way.isEmpty() && way.peek().due <= now.get()) {
				way.poll().arrive.run();
			}
		}
	}
}
