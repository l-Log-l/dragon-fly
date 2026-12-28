package dev.dragonfly.client.rope;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.net.RopeGonePayload;
import dev.dragonfly.net.RopePayload;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/** Верёвки, которые видит игрок. */
public final class ClientRopes {
	private static final ClientRopes INSTANCE = new ClientRopes();
	private static final RenderType TYPE = RenderTypes.entitySolid(RopeView.SKIN);
	/** Столько новых верёвок укладывают за тик: остальные подождут, а не задержат кадр. */
	private static final int LAYS = 6;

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

	/** Рисует все: места в сетке отсчитаны от глаза. */
	public void draw(MultiBufferSource to, Vec3 eye, Vector3f ahead, float part, double pixel) {
		if (level != null && (!ropes.isEmpty() || !whips.isEmpty())) {
			draw(to.getBuffer(TYPE), null, eye, ahead, part, pixel);
		}
	}

	/** Рисует все в проходе теней шейдер-пака. */
	public void submit(PoseStack poses, SubmitNodeCollector nodes, Vec3 eye, float part, double pixel) {
		if (level != null && (!ropes.isEmpty() || !whips.isEmpty())) {
			nodes.submitCustomGeometry(poses, TYPE, (pose, to) -> draw(to, pose, eye, null, part, pixel));
		}
	}

	/** @param ahead куда смотрит глаз: то, что целиком позади, не рисуется; {@code null} — нужно всё */
	private void draw(VertexConsumer to, PoseStack.@Nullable Pose pose, Vec3 eye, @Nullable Vector3f ahead, float part, double pixel) {
		RopeView view = new RopeView(to, pose, eye, pixel);
		ClientRope aimed = RopeHands.get().aimed();
		for (ClientRope rope : ropes.values()) {
			rope.show(part);
			if (rope.curve.size > 1 && (ahead == null || seen(rope.curve, eye, ahead))) {
				view.draw(level, rope, rope == aimed);
			}
		}
		for (Whip whip : whips) {
			whip.show(part);
			view.draw(whip);
		}
	}

	private static boolean seen(ClientRope.Curve curve, Vec3 eye, Vector3f ahead) {
		for (int i = 0; i < curve.size; i++) {
			if ((curve.at[3 * i] - eye.x) * ahead.x + (curve.at[3 * i + 1] - eye.y) * ahead.y + (curve.at[3 * i + 2] - eye.z) * ahead.z > -0.5) {
				return true;
			}
		}
		return false;
	}
}
