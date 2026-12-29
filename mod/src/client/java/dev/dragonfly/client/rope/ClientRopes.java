package dev.dragonfly.client.rope;

import dev.dragonfly.Faults;
import dev.dragonfly.api.client.RopeLook;
import dev.dragonfly.api.client.Scene;
import dev.dragonfly.api.client.SeenRope;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.net.RopeGonePayload;
import dev.dragonfly.net.RopePayload;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Верёвки, которые видит игрок. */
public final class ClientRopes {
	private static final ClientRopes INSTANCE = new ClientRopes();
	private static final RenderType TYPE = RenderTypes.entitySolid(RopeView.SKIN);
	/** Столько новых верёвок укладывают за тик: остальные подождут, а не задержат кадр. */
	private static final int LAYS = 6;
	private static final Map<Identifier, RopeLook> LOOKS = new ConcurrentHashMap<>();
	/** Настолько узлы и толщина выступают за её линию. */
	private static final double EDGE = 0.2;

	/** Весть о том, чего на экране ещё не случилось: корабли видны с небольшим опозданием, и верёвки — вместе с ними. */
	private record Told(ClientLevel level, int step, Runnable act) {
	}

	private final List<Told> told = new ArrayList<>();
	private final Int2ObjectLinkedOpenHashMap<ClientRope> ropes = new Int2ObjectLinkedOpenHashMap<>();
	private final List<Whip> whips = new ArrayList<>();
	private @Nullable ClientLevel level;
	private Bumps bumps;

	private ClientRopes() {
	}

	/** {@link RopeLook#register}. */
	public static void look(Identifier id, RopeLook look) {
		LOOKS.put(id, look);
	}

	/** Кто рисует эту верёвку; {@code null} — мы. */
	private static @Nullable RopeLook look(ClientRope rope) {
		return rope.told().look().map(LOOKS::get).orElse(null);
	}

	/** Чужой вид. Ошибка в нём не должна оборвать кадр. */
	private static void draw(RopeLook look, Scene scene, List<Vec3> path, boolean bright) {
		Faults.call(look, () -> look.draw(scene, path, bright));
	}

	public static ClientRopes get() {
		return INSTANCE;
	}

	/** Верёвка появилась или стала другой. */
	public void hear(ClientLevel level, RopePayload payload) {
		told.add(new Told(level, payload.step(), () -> {
			ClientRope rope = ropes.get(payload.thread());
			if (rope == null) {
				ropes.put(payload.thread(), new ClientRope(level, payload));
			} else {
				rope.hear(payload);
			}
		}));
	}

	/** Её не стало. */
	public void hear(ClientLevel level, RopeGonePayload payload) {
		told.add(new Told(level, payload.step(), () -> {
			ClientRope rope = ropes.remove(payload.thread());
			if (rope != null && payload.part() >= 0) {
				for (int end = 0; end < 2; end++) {
					Whip whip = rope.tied(end) ? rope.torn(payload.part(), end == 1) : null;
					if (whip != null) {
						whips.add(whip);
					}
				}
			}
		}));
	}

	Collection<ClientRope> all() {
		return ropes.values();
	}

	/** Те, что уже легли на место. */
	public List<SeenRope> seen() {
		return ropes.values().stream().filter(rope -> rope.curve.size > 1).<SeenRope>map(rope -> rope).toList();
	}

	List<Whip> whips() {
		return whips;
	}

	public void tick(Minecraft client) {
		if (level != client.level) {
			level = client.level;
			bumps = level == null ? null : new Bumps(level);
			ropes.clear();
			whips.clear();
			// вести о новом мире приходят раньше его первого тика
			told.removeIf(one -> one.level != level);
		}
		if (level == null || client.isPaused()) {
			return;
		}
		ClientConstructs constructs = ClientConstructs.of(level);
		told.removeIf(one -> {
			boolean now = constructs.shown() >= one.step;
			if (now) {
				one.act.run();
			}
			return now;
		});
		bumps.forget();
		boolean runs = level.tickRateManager().runsNormally();
		int lays = LAYS;
		for (ClientRope rope : ropes.values()) {
			// остановленное время держит и верёвки, кроме той, что в руке: игрок-то ходит
			if ((runs || rope.told().holder() != -1 || rope.curve.size == 0) && rope.tick(bumps, lays > 0)) {
				lays--;
			}
		}
		if (runs) {
			whips.removeIf(whip -> !whip.tick(bumps));
		}
	}

	/** Складывает в кадр те, что в нём видно. */
	public void draw(Scene scene) {
		if (level != scene.level()) {
			return;
		}
		float part = scene.partialTick();
		List<ClientRope> seen = new ArrayList<>();
		ClientRope aimed = RopeHands.get().aimed();
		for (ClientRope rope : ropes.values()) {
			rope.show(part);
			if (rope.curve.size > 1 && scene.sees(rope.curve.box().inflate(EDGE))) {
				RopeLook look = look(rope);
				if (look == null) {
					seen.add(rope);
				} else {
					draw(look, scene, rope.path(), rope == aimed || rope.bright());
				}
			}
		}
		List<Whip> torn = new ArrayList<>();
		for (Whip whip : whips) {
			whip.show(part);
			RopeLook look = look(whip.rope);
			if (look == null) {
				torn.add(whip);
			} else {
				draw(look, scene, whip.curve.path(), false);
			}
		}
		if (seen.isEmpty() && torn.isEmpty()) {
			return;
		}
		Vec3 eye = scene.camera().pos;
		scene.nodes().submitCustomGeometry(scene.poses(), TYPE, (pose, to) -> {
			RopeView view = new RopeView(to, pose, eye, pixel());
			seen.forEach(rope -> view.draw(level, rope, rope == aimed || rope.bright()));
			torn.forEach(view::draw);
		});
	}

	/** Сколько блоков закрывает точка экрана, если до неё блок. */
	private static double pixel() {
		Minecraft client = Minecraft.getInstance();
		return 2 * Math.tan(Math.toRadians(client.options.fov().get()) / 2) / client.getWindow().getHeight();
	}
}
