package dev.dragonfly.client.rope;

import dev.dragonfly.net.RopePayload;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Обрывок лопнувшей верёвки: отлетает к своему узлу, хлещет и тает с оборванного конца. */
final class Whip {
	/** Столько тиков он цел, и за столько ещё тает. */
	private static final int WHOLE = 16, FADES = 24;
	/** Отлетает оборванный конец с такой скоростью, блоков за тик: сама по себе и насколько быстрее, если верёвка была натянута до предела. */
	private static final double FLIES = 0.15, SNAPS = 1.6;
	/** Насколько при этом её бросает вбок. */
	private static final double ASIDE = 0.45;

	private final ClientLevel level;
	private final Twine twine;
	private final double length;
	private final RopePayload.Node node;
	private final long[] fast;
	/** Какие у него бока и толщина — те же, что были у верёвки. */
	final ClientRope rope;
	final ClientRope.Curve curve = new ClientRope.Curve();
	private final int[] lights;
	private Vec3 place;
	private int age;

	/** @param last конец ли это той верёвки, а не её начало */
	Whip(ClientLevel level, ClientRope rope, Twine twine, double length, boolean last) {
		this.level = level;
		this.rope = rope;
		this.twine = twine;
		this.length = length;
		node = last ? rope.told().nodes().getLast() : rope.told().nodes().getFirst();
		fast = new long[] {node.cell().asLong()};
		place = twine.now(0);
		lights = new int[twine.links + 1];
		RandomSource random = level.getRandom();
		double snap = (FLIES + SNAPS * Math.sqrt(rope.told().strain())) / Twine.STEPS;
		Vec3 aside = new Vec3(random.nextGaussian(), random.nextGaussian(), random.nextGaussian()).scale(ASIDE);
		for (int i = 1; i <= twine.links; i++) {
			Vec3 back = twine.now(i - 1).subtract(twine.now(i)).normalize();
			// волна разгрузки ещё не дошла до узла: чем дальше от разрыва, тем верёвка тише
			double part = Mth.square((double) i / twine.links);
			twine.pace(i, back.add(aside.scale(part)).scale(snap * part));
		}
		light();
	}

	/** {@code false} — растаял. */
	boolean tick(Bumps bumps) {
		Vec3 next = ClientRope.place(level, node);
		place = next == null ? place : next;
		AABB box = new AABB(place, place);
		for (int i = 0; i <= twine.links; i++) {
			box = box.minmax(new AABB(twine.now(i), twine.now(i)));
		}
		bumps.around(box, fast);
		twine.step(place, null, length, bumps);
		light();
		return ++age < WHOLE + FADES;
	}

	private void light() {
		BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos();
		for (int i = 0; i <= twine.links; i++) {
			Vec3 at = twine.now(i);
			lights[i] = LevelRenderer.getLightColor(level, cell.set(at.x, at.y, at.z));
		}
		lights[0] = lights[1];
	}

	void show(float part) {
		curve.clear();
		Vec3 from = ClientRope.place(level, node);
		double left = 1 - Mth.clamp((age + part - WHOLE) / FADES, 0, 1), last = left * twine.links;
		for (int i = 0; i <= twine.links && i < last + 1; i++) {
			int at = curve.next(length * Math.min(i, last) / twine.links, lights[i]);
			twine.shown(i, part, from == null ? place : from, null, curve.at, at);
			for (int k = at; k < at + 3 && i > last; k++) {
				curve.at[k] = Mth.lerp(last - i + 1, curve.at[k - 3], curve.at[k]);
			}
		}
	}
}
