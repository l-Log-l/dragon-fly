package dev.dragonfly.client.rope;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.dragonfly.DragonFly;
import dev.dragonfly.client.rope.ClientRope.Curve;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Knot;
import dev.dragonfly.construct.Post;
import dev.dragonfly.net.RopePayload;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * Рисует верёвку: гибкую квадратную трубку в две точки толщиной, свитую из косых прядей, узел на грани и витки вокруг столба. Всё из одной
 * картинки, а рисуется как существа, поэтому свет, туман и шейдер-паки ложатся на неё сами.
 */
final class RopeView {
	static final Identifier SKIN = DragonFly.id("textures/entity/rope.png");
	/** Картинка в точках. На ней три полосы по восемь: пряди, они же бледнее и почти ровный цвет — для дали, где пряди рябили бы. */
	private static final float WIDE = 32, HIGH = 32;
	private static final int STRIP = 8, STRIPS = 3;
	/** Точек картинки в блоке. */
	private static final int DENSE = 16;
	/** Тоньше стольких точек экрана верёвка не бывает: вдали она иначе распалась бы на штрихи. */
	private static final double LEAST = 1.1;
	/** Прямой кусок, который отходит от своих точек меньше, чем на столько точек экрана, рисуется одним отрезком — но не длиннее стольких звеньев. */
	private static final double PLAIN = 0.25;
	private static final int LONGEST = 8;
	/** Узел на грани — кубик, а виток выступает от столба на столько блоков. */
	private static final double KNOT = 2.25 / DENSE, WRAP = 1.6 / DENSE, BULGE = 0.35 / DENSE;
	private static final int TURNS = 3;

	private final VertexConsumer to;
	/** Куда всё это перенести; {@code null} — оно и так считается от глаза. */
	private final PoseStack.@Nullable Pose pose;
	private final Vec3 eye;
	/** Сколько блоков закрывает точка экрана, если до неё блок. */
	private final double pixel;
	private int overlay = OverlayTexture.NO_OVERLAY;

	// какие точки остались после прореживания, угол трубки за углом и направления
	private int[] kept = new int[64];
	private final Vector3f on = new Vector3f(), next = new Vector3f(), side = new Vector3f(), up = new Vector3f(), cut = new Vector3f(), out = new Vector3f();
	private final Vector3f[] here = {new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f()}, there = {new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f()};

	RopeView(VertexConsumer to, PoseStack.Pose pose, Vec3 eye, double pixel) {
		this.to = to;
		this.pose = (pose.pose().properties() & Matrix4fc.PROPERTY_IDENTITY) != 0 ? null : pose;
		this.eye = eye;
		this.pixel = pixel;
	}

	/** @param aimed под прицелом ли она */
	void draw(ClientLevel level, ClientRope rope, boolean aimed) {
		overlay = aimed ? OverlayTexture.pack(0.3f, false) : OverlayTexture.NO_OVERLAY;
		Curve curve = rope.curve;
		tube(curve, rope.side, !rope.tied(0), !rope.tied(1));
		RopePayload told = rope.told();
		for (int end = 0; end < 2; end++) {
			if (rope.tied(end)) {
				int at = end == 0 ? 0 : curve.size - 1;
				knot(level, end == 0 ? told.from() : told.to(), (end == 0 ? told.nodes().getFirst() : told.nodes().getLast()).cell(), curve.at(at), curve.light[at]);
			}
		}
		overlay = OverlayTexture.NO_OVERLAY;
	}

	void draw(Whip whip) {
		tube(whip.curve, whip.rope.side, false, true);
	}

	// трубка

	private void tube(Curve curve, Vector3f first, boolean openFirst, boolean openLast) {
		int last = thin(curve);
		if (last < 1) {
			return;
		}
		way(curve, 0, on);
		face(first);
		corners(curve, kept[0], here);
		if (openFirst) {
			cap(curve, kept[0], here, -1);
		}
		for (int i = 0; i < last; i++) {
			int a = kept[i], b = kept[i + 1];
			corners(curve, b, there);
			boolean turns = i + 1 < last;
			if (turns) {
				// на изгибе оба отрезка обрезаны одной плоскостью и сходятся без щели
				way(curve, i + 1, next);
				cut.set(on).add(next);
				turns = cut.lengthSquared() > 1e-4f;
				if (turns) {
					cut.normalize();
					for (Vector3f corner : there) {
						corner.fma(-corner.dot(cut) / Math.max(cut.dot(on), 0.4f), on);
					}
				}
			}
			for (int face = 0; face < 4; face++) {
				int edge = face + 1 & 3;
				out.set((face & 1) == 0 ? up : side).mul(face == 0 || face == 3 ? 1 : -1);
				corner(curve, a, here[edge], face + 1);
				corner(curve, a, here[face], face);
				corner(curve, b, there[face], face);
				corner(curve, b, there[edge], face + 1);
			}
			if (turns) {
				// рамка следующего — отражение этой в той же плоскости: так трубка вдоль себя не закручивается
				side.fma(-2 * side.dot(cut), cut);
				up.fma(-2 * up.dot(cut), cut);
				on.set(next);
			}
			for (int corner = 0; corner < 4; corner++) {
				here[corner].set(there[corner]);
			}
		}
		if (openLast) {
			cap(curve, kept[last], here, 1);
		}
	}

	/** Убирает точки, без которых ничего не изменится: прямой верёвке звенья ни к чему. Возвращает номер последней из оставшихся. */
	private int thin(Curve curve) {
		if (kept.length < curve.size) {
			kept = new int[curve.size * 2];
		}
		int last = -1;
		for (int i = 0; i < curve.size; i++) {
			boolean ends = i == 0 || i == curve.size - 1;
			if (!ends && (curve.at(i).distanceToSqr(curve.at(kept[last])) < 1e-6 || plain(curve, kept[last], i))) {
				continue;
			}
			if (i == curve.size - 1 && last > 0 && curve.at(i).distanceToSqr(curve.at(kept[last])) < 1e-6) {
				last--;
			}
			kept[++last] = i;
		}
		return last == 1 && curve.at(kept[0]).distanceToSqr(curve.at(kept[1])) < 1e-6 ? 0 : last;
	}

	private boolean plain(Curve curve, int from, int i) {
		if (i - from >= LONGEST || curve.light[i] != curve.light[from] || curve.light[i] != curve.light[i + 1]) {
			return false;
		}
		Vec3 a = curve.at(from), way = curve.at(i + 1).subtract(a), off = curve.at(i).subtract(a);
		double most = PLAIN * pixel * curve.at(i).distanceTo(eye);
		// средние точки отходят дальше крайней, а запоминать их незачем: хватит запаса
		return off.cross(way).lengthSqr() * Math.max(i - from, 1) < most * most * way.lengthSqr() && off.dot(way) > 0;
	}

	private void way(Curve curve, int i, Vector3f into) {
		int a = 3 * kept[i], b = 3 * kept[i + 1];
		into.set(curve.at[b] - curve.at[a], curve.at[b + 1] - curve.at[a + 1], curve.at[b + 2] - curve.at[a + 2]).normalize();
	}

	/** Поворачивает её плоской гранью вверх. Чем она отвеснее, тем меньше это значит, и отвесная стоит так же, как стояла кадром раньше. */
	private void face(Vector3f was) {
		float flat = (float) Math.sqrt(on.x * on.x + on.z * on.z);
		side.set(-on.z, 0, on.x);
		if (side.dot(was) < 0) {
			side.negate();
		}
		float keeps = (1 - flat) * (1 - flat) + 1e-4f;
		side.fma(keeps, was).fma(-keeps * was.dot(on), on);
		if (side.lengthSquared() < 1e-6f) {
			side.set(Math.abs(on.x) < 0.7f ? 1 : 0, Math.abs(on.x) < 0.7f ? 0 : 1, 0).fma(-(Math.abs(on.x) < 0.7f ? on.x : on.y), on);
		}
		side.normalize();
		was.set(side);
		side.cross(on, up);
	}

	private void corners(Curve curve, int i, Vector3f[] into) {
		float wide = (float) Math.max(ClientRope.THICK / 2, LEAST / 2 * pixel * curve.at(i).distanceTo(eye));
		for (int corner = 0; corner < 4; corner++) {
			into[corner].set(side).mul(corner == 0 || corner == 3 ? wide : -wide).fma(corner < 2 ? wide : -wide, up);
		}
	}

	private void corner(Curve curve, int i, Vector3f off, int around) {
		vertex(curve.at[3 * i] - eye.x + off.x, curve.at[3 * i + 1] - eye.y + off.y, curve.at[3 * i + 2] - eye.z + off.z,
				strip(curve.at(i)) + around * STRIP / 4f, curve.along[i] * DENSE, curve.light[i]);
	}

	/** Полоса картинки для такой дали. */
	private int strip(Vec3 at) {
		double size = 1.0 / DENSE / (pixel * at.distanceTo(eye));
		return (size >= 1 ? 0 : size >= 0.5 ? 1 : STRIPS - 1) * STRIP;
	}

	private void cap(Curve curve, int i, Vector3f[] corners, int way) {
		out.set(on).mul(way);
		for (int k = 0; k < 4; k++) {
			int corner = way > 0 ? 3 - k : k;
			Vector3f off = corners[corner];
			vertex(curve.at[3 * i] - eye.x + off.x, curve.at[3 * i + 1] - eye.y + off.y, curve.at[3 * i + 2] - eye.z + off.z, corner == 0 || corner == 3 ? 2 : 0, corner < 2 ? 2 : 0, curve.light[i]);
		}
	}

	private void vertex(double x, double y, double z, float u, float v, int light) {
		if (pose == null) {
			to.addVertex((float) x, (float) y, (float) z).setColor(-1).setUv(u / WIDE, v / HIGH).setOverlay(overlay).setLight(light).setNormal(out.x, out.y, out.z);
		} else {
			to.addVertex(pose, (float) x, (float) y, (float) z).setColor(-1).setUv(u / WIDE, v / HIGH).setOverlay(overlay).setLight(light).setNormal(pose, out.x, out.y, out.z);
		}
	}

	// узлы

	private void knot(ClientLevel level, Knot.Kind kind, BlockPos cell, Vec3 at, int light) {
		Construct ship = Constructs.at(level, cell);
		Vector3f[] axes = new Vector3f[3];
		for (Direction.Axis axis : Direction.Axis.VALUES) {
			Vec3 way = Vec3.ZERO.with(axis, 1);
			axes[axis.ordinal()] = (ship == null ? way : ship.frame().turnOut(way)).toVector3f();
		}
		Vec3 from = at.subtract(eye);
		Post post = kind == Knot.Kind.POST ? Post.of(level, cell) : null;
		if (post != null) {
			wrap(post, axes, from, light);
		} else if (kind == Knot.Kind.FACE) {
			for (int axis = 0; axis < 3; axis++) {
				for (int way = -1; way < 2; way += 2) {
					wall(from, axes, axis, way, new double[] {KNOT, KNOT, KNOT}, 0, 0, light);
				}
			}
		}
	}

	/** Витки вокруг столба: один над другим, и пряди в них идут вокруг, как верёвка и намотана. */
	private void wrap(Post post, Vector3f[] axes, Vec3 from, int light) {
		int along = post.axis().ordinal();
		AABB box = post.box();
		for (int turn = 0; turn < TURNS; turn++) {
			double bulge = WRAP + (turn % 2 == 0 ? 0 : BULGE), at = (turn - (TURNS - 1) / 2.0) * ClientRope.THICK;
			double[] half = {box.getXsize() / 2 + bulge, box.getYsize() / 2 + bulge, box.getZsize() / 2 + bulge};
			half[along] = ClientRope.THICK / 2;
			Vec3 middle = from.add(new Vec3(axes[along]).scale(at));
			double round = 0;
			for (int face = 0; face < 4; face++) {
				// грани обходят столб по кругу, и рисунок переходит с одной на другую
				int axis = (along + 1 + (face & 1)) % 3, way = face == 0 || face == 3 ? 1 : -1;
				wall(middle, axes, axis, way, half, along + 1, round, light);
				round += 2 * half[3 - along - axis];
			}
			wall(middle, axes, along, 1, half, 0, turn, light);
			wall(middle, axes, along, -1, half, 0, turn, light);
		}
	}

	/**
	 * Одна грань коробки.
	 *
	 * @param around поперёк какой оси, считая с единицы, идёт верёвка; ноль — всё равно
	 * @param start  сколько её уже намотано до этой грани
	 */
	private void wall(Vec3 middle, Vector3f[] axes, int axis, int way, double[] half, int around, double start, int light) {
		int a = (axis + 1) % 3, b = (axis + 2) % 3;
		if (around == a + 1) {
			a = b;
			b = around - 1;
		}
		// теперь b — поперёк верёвки, если она здесь куда-то идёт
		boolean flips = (a == (axis + 1) % 3) != way > 0;
		out.set(axes[axis]).mul(way);
		int strip = strip(middle.add(eye));
		for (int k = 0; k < 4; k++) {
			int corner = flips ? 3 - k : k;
			double x = corner == 1 || corner == 2 ? 1 : -1, y = corner > 1 ? 1 : -1;
			double alongA = x * half[a], alongB = y * half[b], up = way * half[axis];
			vertex(middle.x + axes[a].x * alongA + axes[b].x * alongB + axes[axis].x * up, middle.y + axes[a].y * alongA + axes[b].y * alongB + axes[axis].y * up,
					middle.z + axes[a].z * alongA + axes[b].z * alongB + axes[axis].z * up, strip + (float) (alongB + half[b]) * DENSE, (float) (start + alongA + half[a]) * DENSE, light);
		}
	}
}
