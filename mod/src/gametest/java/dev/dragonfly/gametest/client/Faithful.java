package dev.dragonfly.gametest.client;

import static dev.dragonfly.gametest.client.Deck.check;

import dev.dragonfly.api.client.ClientConstructEvents;
import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Frame;
import dev.dragonfly.construct.ServerConstruct;
import dev.dragonfly.construct.ServerConstructs;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.protocol.BodyView;
import dev.dragonfly.net.MotionPayload;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Одно и то же ли видят игрок, его движок и сервер. Если нет, палуба останется на экране, а стоять на ней будет нельзя, и заметит это лишь
 * тот, кто на неё наступит. Поэтому движок игрока сверяется в каждой сцене каждый тик, а с сервером — под конец, когда всё замерло.
 */
final class Faithful {
	/** За столько тиков показанное догоняет сервер. */
	private static final int CATCH_UP = 60;
	private static final BodyView VIEW = new BodyView();
	/** О ком модам сказали, что она появилась, но ещё не сказали, что её нет. */
	private static final Set<dev.dragonfly.api.Construct> TOLD = new HashSet<>();
	private static boolean watching;

	/** Конструкция глазами сервера. */
	private record Truth(Frame frame, float mass) {
	}

	private Faithful() {
	}

	/** С этого мига и до конца игры. */
	static void watch() {
		if (!watching) {
			watching = true;
			ClientTickEvents.END_CLIENT_TICK.register(Faithful::look);
			ClientConstructEvents.APPEARED.register(one -> check(one.exists() && TOLD.add(one), "о появлении %s сказано не вовремя", one.uuid()));
			ClientConstructEvents.GONE.register(one -> check(!one.exists() && TOLD.remove(one), "о том, что нет %s, сказано не вовремя", one.uuid()));
		}
	}

	private static void look(Minecraft client) {
		if (client.level == null) {
			check(TOLD.isEmpty(), "игрок ушёл, а моды думают, что видно конструкций: %d", TOLD.size());
			return;
		}
		int seen = dev.dragonfly.api.Construct.all(client.level).size();
		check(TOLD.size() == seen, "конструкций видно %d, а модам сказано о %d", seen, TOLD.size());
		ClientConstructs constructs = ClientConstructs.of(client.level);
		for (ClientConstruct one : constructs.all()) {
			if (one.whole()) {
				BodyView body = body(constructs, one);
				check(body != null, "конструкцию %x игрок видит, а его движок о ней не знает", one.id);
				check(body.pose.equals(one.frame().pose()), "конструкцию %x игрок видит в %s, а его движок — в %s", one.id, one.frame().pose(), body.pose);
			}
		}
	}

	private static @Nullable BodyView body(ClientConstructs constructs, Construct one) {
		EngineWorld engine = constructs.engine();
		engine.questions().body(one.id);
		ByteBuffer answer = engine.ask();
		if (answer.get() == 0) {
			return null;
		}
		VIEW.read(answer);
		return VIEW;
	}

	/** Всё замерло: у игрока конструкции стоят там же, где на сервере, и блоки в них те же. */
	static void rest(ClientGameTestContext context, TestServerContext server) {
		String apart = null;
		for (int t = 0; t < CATCH_UP; t++) {
			context.waitTick();
			Map<Long, Truth> truth = server.computeOnServer(minecraft -> {
				Map<Long, Truth> all = new HashMap<>();
				minecraft.getAllLevels().forEach(level -> {
					for (ServerConstruct one : ServerConstructs.of(level).all()) {
						if (one.embodied()) {
							all.put(one.id, new Truth(one.frame(), one.mass()));
						}
					}
				});
				return all;
			});
			apart = context.computeOnClient(client -> client.level == null ? null : apart(ClientConstructs.of(client.level), truth));
			if (apart == null) {
				return;
			}
		}
		check(false, "%s", apart);
	}

	/** Поза, какой её доносит до игрока сеть: в пути поворот сжимают. */
	private static Frame sent(Frame frame) {
		ByteBuf wire = Unpooled.buffer();
		MotionPayload.CODEC.encode(wire, new MotionPayload(0, List.of(new MotionPayload.Motion(0, frame.pose(), Vec3.ZERO, Vec3.ZERO, Vec3.ZERO, List.of()))));
		return Frame.of(MotionPayload.CODEC.decode(wire).motions().getFirst().pose());
	}

	private static @Nullable String apart(ClientConstructs constructs, Map<Long, Truth> truth) {
		for (ClientConstruct one : constructs.all()) {
			Truth real = truth.get(one.id);
			if (real == null) {
				return "конструкцию %x игрок видит, а на сервере её нет".formatted(one.id);
			}
			if (!one.whole()) {
				return "конструкция %x пришла к игроку не вся".formatted(one.id);
			}
			Frame sent = sent(real.frame);
			if (!one.frame().same(sent)) {
				return "конструкцию %x игрок видит в %s, а сервер сказал о %s".formatted(one.id, one.frame().pose(), sent.pose());
			}
			BodyView body = body(constructs, one);
			if (body == null || Math.abs(body.mass - real.mass) > 1e-3 * real.mass) {
				return "конструкция %x на сервере весит %.1f, а у движка игрока %s".formatted(one.id, real.mass, body == null ? "её нет" : body.mass);
			}
		}
		return null;
	}
}
