package dev.dragonfly.client.rope;

import dev.dragonfly.api.client.SeenRope;
import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.Knot;
import dev.dragonfly.net.RopePayload;
import dev.dragonfly.yard.Yard;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/** Верёвка у игрока. Где её узлы и изгибы, говорит сервер, а как она между ними висит, решается здесь. */
final class ClientRope implements SeenRope {
	/** Толщина, блоков: та же, что у движка. */
	static final double THICK = 1 / 8.0;
	/** Какой длины звено и сколько их бывает в пролёте. */
	private static final double LINK = 0.45;
	private static final int MOST = 160;
	/** Из руки её выдают понемногу: она чуть длиннее пути — во столько раз и ещё на столько блоков. */
	private static final double PLAY = 1.03, SPARE = 0.15;
	/** За тик из пролёта в соседний переходит не больше стольких блоков. */
	private static final double PASSES = 0.15;
	/** Если за столько тиков она ни разу не сдвинулась дальше этого, её больше не считают. */
	private static final double CALM = 2e-3;
	private static final int DOZES = 20;
	/** Раз во столько тиков спящую трогают: вдруг из-под неё вынули блок или рядом зажгли свет. */
	private static final int PROBE = 20;
	/** Столько тиков её укладывают, прежде чем показать. */
	private static final int SETTLES = 40;

	/** Какой её видно: места точек в мире, сколько верёвки до каждой и сколько там света. */
	static final class Curve {
		/** Все точки по порядку, в мире. */
		List<Vec3> path() {
			return IntStream.range(0, size).mapToObj(this::at).toList();
		}

		/** Угол между звеньями скругляют, когда косинус поворота меньше первого, а от второго — вовсю: дугой в такую долю каждого из звеньев. */
		private static final double ROUND = 0.96, SHARP = 0.7, ARC = 0.42;
		int size;
		double[] at = new double[3 * 64];
		float[] along = new float[64];
		int[] light = new int[64];

		void clear() {
			size = 0;
		}

		/** Место под ещё одну точку. */
		int next(double along, int light) {
			if (size == this.light.length) {
				at = Arrays.copyOf(at, 6 * size);
				this.along = Arrays.copyOf(this.along, 2 * size);
				this.light = Arrays.copyOf(this.light, 2 * size);
			}
			this.along[size] = (float) along;
			this.light[size] = light;
			return 3 * size++;
		}

		/** Точки одного пролёта, каждая — на своём месте. {@code first} — первую тоже: у следующих пролётов она уже есть. */
		void add(double[] points, int links, double along, double length, int[] lights, boolean first) {
			double link = length / links;
			for (int i = first ? 0 : 1; i <= links; i++) {
				int p = 3 * i;
				double turn = i == 0 || i == links ? 1 : turn(points, p), arc = ARC * Mth.clamp((ROUND - turn) / (ROUND - SHARP), 0, 1);
				int pieces = arc < 0.02 ? 0 : turn > 0 ? 2 : 3;
				for (int piece = 0; piece <= pieces; piece++) {
					double part = pieces == 0 ? 0.5 : (double) piece / pieces, back = pieces == 0 ? 0 : arc * (1 - part) * (1 - part), on = pieces == 0 ? 0 : arc * part * part;
					int to = next(along + link * (i + arc * (2 * part - 1)), lights[i]);
					for (int k = 0; k < 3; k++) {
						double here = points[p + k];
						at[to + k] = here + (back == 0 ? 0 : (points[p + k - 3] - here) * back) + (on == 0 ? 0 : (points[p + k + 3] - here) * on);
					}
				}
			}
		}

		/** Косинус поворота в этой точке. */
		private static double turn(double[] points, int p) {
			double way = 0, in = 0, out = 0;
			for (int k = p; k < p + 3; k++) {
				double a = points[k] - points[k - 3], b = points[k + 3] - points[k];
				way += a * b;
				in += a * a;
				out += b * b;
			}
			return in * out < 1e-18 ? 1 : way / Math.sqrt(in * out);
		}

		Vec3 at(int i) {
			return new Vec3(at[3 * i], at[3 * i + 1], at[3 * i + 2]);
		}

		AABB box() {
			double[] low = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE}, high = {-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
			for (int i = 0; i < 3 * size; i++) {
				low[i % 3] = Math.min(low[i % 3], at[i]);
				high[i % 3] = Math.max(high[i % 3], at[i]);
			}
			return new AABB(low[0], low[1], low[2], high[0], high[1], high[2]);
		}
	}

	private final ClientLevel level;
	private RopePayload told;
	/** Сменились ли её изгибы. */
	private boolean fresh = true;
	/** Где в этом тике узлы и изгибы. */
	private Vec3 @Nullable [] places;
	private Twine[] spans = {};
	/** Сколько верёвки в каждом пролёте. */
	private double[] lengths = {};
	/** Сколько света у каждой точки каждого пролёта. */
	private int[][] lights = {};
	/** Сколько тиков она живёт и сколько из них подряд не шевелится. */
	private int age, still;
	/** До какого тика она подсвечена по просьбе мода. */
	private int bright = -1;
	/** Какой её видели в последнем кадре; пустая — её не видно. */
	final Curve curve = new Curve();
	/** Место под точки одного пролёта. */
	private double[] points = {};
	/** Куда смотрит бок первого отрезка: у отвесной верёвки его больше неоткуда взять. */
	final Vector3f side = new Vector3f(1, 0, 0);

	ClientRope(ClientLevel level, RopePayload told) {
		this.level = level;
		this.told = told;
	}

	@Override
	public int thread() {
		return told.thread();
	}

	@Override
	public void highlight() {
		bright = age + 1;
	}

	boolean bright() {
		return bright >= age;
	}

	@Override
	public List<Vec3> path() {
		return curve.path();
	}

	RopePayload told() {
		return told;
	}

	void hear(RopePayload next) {
		fresh |= next.nodes().size() != told.nodes().size();
		told = next;
	}

	/** Который из узлов у кого-то в руке; −1 — никакой. */
	private int held() {
		return told.holder() == -1 ? -1 : told.hand() == 0 ? 0 : told.nodes().size() - 1;
	}

	/** Держится ли конец за блок. */
	boolean tied(int end) {
		return (end == 0 ? 0 : told.nodes().size() - 1) != held() && (end == 0 ? told.from() : told.to()) != Knot.Kind.AIR;
	}

	/** Уснула ли она: пока ничего не меняется, её не считают. */
	boolean still() {
		return still >= DOZES;
	}

	/** Сколько её всего, блоков, — какой её видно. */
	double length() {
		return Arrays.stream(lengths).sum();
	}

	/** Где сейчас этот узел: в тике — там, куда пришёл его корабль, а в кадре — там, где корабль видно. {@code null} — корабля здесь нет. */
	private @Nullable Vec3 place(int i, float part) {
		Entity holder = i == held() ? level.getEntity(told.holder()) : null;
		return holder == null ? place(level, told.nodes().get(i)) : holder.getRopeHoldPosition(part);
	}

	static @Nullable Vec3 place(ClientLevel level, RopePayload.Node node) {
		Vec3 at = node.at();
		if (!Yard.contains(at.x)) {
			return at;
		}
		ClientConstruct ship = ClientConstructs.of(level).whose(at.x, at.z);
		return ship == null ? null : ship.toWorld(at);
	}

	// тик

	/** Новый тик. {@code lays} — можно ли сейчас впервые её уложить: это дольше, чем вести. {@code true} — уложили. */
	boolean tick(Bumps bumps, boolean lays) {
		age++;
		List<RopePayload.Node> nodes = told.nodes();
		Vec3[] next = new Vec3[nodes.size()];
		for (int i = 0; i < next.length; i++) {
			next[i] = place(i, 1);
			if (next[i] == null) {
				if (places == null || fresh) {
					// чей это корабль, ещё не известно
					return false;
				}
				next[i] = places[i];
			}
		}
		boolean first = spans.length == 0;
		if (first && !lays) {
			return false;
		}
		double[] shares = shares(next);
		boolean stirs = fresh || first || still < DOZES || (age + told.thread()) % PROBE == 0;
		for (int i = 0; i < next.length && !stirs; i++) {
			stirs = next[i].distanceToSqr(places[i]) > 1e-8 || i < shares.length && Math.abs(shares[i] - lengths[i]) > 1e-4;
		}
		if (!stirs) {
			places = next;
			return false;
		}
		bumps.around(around(next), fast());
		if (first) {
			lay(next, shares, bumps);
		} else {
			if (fresh || coarse(shares)) {
				respan(next, shares);
			}
			for (int i = 0; i < spans.length; i++) {
				lengths[i] = Math.max(lengths[i] + Mth.clamp(shares[i] - lengths[i], -PASSES, PASSES), next[i].distanceTo(next[i + 1]));
				spans[i].step(next[i], next[i + 1], lengths[i], bumps);
			}
		}
		places = next;
		fresh = false;
		light();
		double speed = Arrays.stream(spans).mapToDouble(Twine::speed).max().orElse(0);
		still = speed < CALM ? still + 1 : 0;
		if (still()) {
			Arrays.stream(spans).forEach(Twine::rest);
		}
		return first;
	}

	/** Сколько верёвки в каком пролёте. Скользит она по изгибам свободно и натянута всюду одинаково, поэтому длинный пролёт провисает куда сильнее короткого. */
	private double[] shares(Vec3[] places) {
		double[] shares = new double[places.length - 1], wide = new double[shares.length];
		double path = 0, all = 0;
		for (int i = 0; i < shares.length; i++) {
			Vec3 way = places[i + 1].subtract(places[i]);
			shares[i] = way.length();
			wide[i] = Math.pow(way.horizontalDistance(), 3);
			path += shares[i];
			all += wide[i];
		}
		double spare = told.holder() == -1 ? Math.max(told.rest() - path, 0) : path * (PLAY - 1) + SPARE;
		for (int i = 0; i < shares.length; i++) {
			shares[i] += spare * (all > 1e-3 ? wide[i] / all : path > 1e-3 ? shares[i] / path : 1.0 / shares.length);
		}
		return shares;
	}

	private static int links(double length) {
		return Mth.clamp(Mth.ceil(length / LINK), 2, MOST);
	}

	/** Не слишком ли звенья стали длинными или короткими. */
	private boolean coarse(double[] shares) {
		for (int i = 0; i < shares.length; i++) {
			int links = spans[i].links, wants = links(shares[i]);
			if (Math.abs(wants - links) > Math.max(2, links / 4)) {
				return true;
			}
		}
		return false;
	}

	private void lay(Vec3[] places, double[] shares, Bumps bumps) {
		spans = new Twine[shares.length];
		lengths = shares;
		for (int i = 0; i < spans.length; i++) {
			spans[i] = Twine.loose(places[i], places[i + 1], shares[i], links(shares[i]), told.thread() + i);
			spans[i].settle(places[i], places[i + 1], shares[i], SETTLES, bumps);
		}
	}

	/** Изгибов стало больше или меньше: та же верёвка, но делится на пролёты иначе. Отсчитывают её от того конца, который завязан. */
	private void respan(Vec3[] places, double[] shares) {
		double had = length(), has = Arrays.stream(shares).sum(), start = held() == 0 ? had - has : 0;
		Twine[] next = new Twine[shares.length];
		for (int i = 0; i < next.length; i++) {
			int links = links(shares[i]);
			double[] points = new double[3 * (links + 1)];
			Vec3[] paces = new Vec3[links + 1];
			Vec3 first = null, last = sample(start + shares[i], null);
			for (int k = 0; k <= links; k++) {
				Vec3[] pace = new Vec3[1];
				Vec3 at = sample(start + shares[i] * k / links, pace);
				first = first == null ? at : first;
				double along = (double) k / links;
				at = at.add(places[i].subtract(first).lerp(places[i + 1].subtract(last), along));
				points[3 * k] = at.x;
				points[3 * k + 1] = at.y;
				points[3 * k + 2] = at.z;
				paces[k] = pace[0];
			}
			next[i] = new Twine(points);
			for (int k = 1; k < links; k++) {
				next[i].pace(k, paces[k]);
			}
			start += shares[i];
		}
		spans = next;
		lengths = shares;
	}

	/** Место на стольких блоках от начала — и сколько она там прошла за шаг. */
	private Vec3 sample(double along, Vec3 @Nullable [] pace) {
		int span = 0;
		while (span < spans.length - 1 && along > lengths[span]) {
			along -= lengths[span++];
		}
		Twine twine = spans[span];
		double at = Mth.clamp(along / Math.max(lengths[span], 1e-9), 0, 1) * twine.links;
		int i = Math.min((int) at, twine.links - 1);
		if (pace != null) {
			pace[0] = twine.pace(i).lerp(twine.pace(i + 1), at - i);
		}
		return twine.now(i).lerp(twine.now(i + 1), at - i);
	}

	private AABB around(Vec3[] places) {
		AABB box = new AABB(places[0], places[0]);
		for (Vec3 place : places) {
			box = box.minmax(new AABB(place, place));
		}
		for (Twine span : spans) {
			for (int i = 0; i <= span.links; i++) {
				Vec3 at = span.now(i);
				box = box.minmax(new AABB(at, at));
			}
		}
		// ниже этого она и свисать не может
		return spans.length == 0 ? box.expandTowards(0, -told.rest(), 0) : box;
	}

	/** Клетки, в которых она завязана внутри самого блока: сквозь них она проходит. */
	private long[] fast() {
		long from = fast(told.from(), told.nodes().getFirst()), to = fast(told.to(), told.nodes().getLast());
		return new long[] {from, to};
	}

	private static long fast(Knot.Kind kind, RopePayload.Node node) {
		return kind == Knot.Kind.CORE || kind == Knot.Kind.POST ? node.cell().asLong() : Long.MIN_VALUE;
	}

	private void light() {
		if (lights.length != spans.length) {
			lights = new int[spans.length][];
		}
		BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos();
		for (int i = 0; i < spans.length; i++) {
			int links = spans[i].links;
			if (lights[i] == null || lights[i].length != links + 1) {
				lights[i] = new int[links + 1];
			}
			for (int k = 0; k <= links; k++) {
				Vec3 at = spans[i].now(k);
				lights[i][k] = LevelRenderer.getLightColor(level, cell.set(at.x, at.y, at.z));
			}
		}
		// узел бывает и внутри блока, а там темно
		int last = spans.length - 1, end = spans[last].links;
		lights[0][0] = lights[0][1];
		lights[last][end] = lights[last][end - 1];
	}

	// кадр

	/** Собирает её такой, какой её видно в эту долю тика. */
	void show(float part) {
		curve.clear();
		Vec3 from = spans.length == 0 || places == null ? null : seen(0, part);
		double along = held() == 0 ? -length() : 0;
		for (int i = 0; i < spans.length && from != null; i++) {
			Vec3 to = seen(i + 1, part);
			Twine span = spans[i];
			if (points.length < 3 * span.links + 3) {
				points = new double[3 * MOST + 3];
			}
			for (int k = 0; k <= span.links; k++) {
				span.shown(k, part, from, to, points, 3 * k);
			}
			curve.add(points, span.links, along, lengths[i], lights[i], i == 0);
			along += lengths[i];
			from = to;
		}
	}

	private Vec3 seen(int i, float part) {
		Vec3 at = fresh ? null : place(i, part);
		return at == null ? places[i] : at;
	}

	/** Верёвки не стало. Обрывок до этого места, считая от начала или от конца, — такой, какой его видно. */
	@Nullable Whip torn(double part, boolean fromEnd) {
		double length = length(), cut = length * part, its = fromEnd ? length - cut : cut;
		if (spans.length == 0 || its < LINK) {
			return null;
		}
		int links = links(its);
		double[] points = new double[3 * (links + 1)];
		for (int i = 0; i <= links; i++) {
			double along = its * i / links;
			Vec3 at = sample(fromEnd ? length - along : along, null);
			points[3 * i] = at.x;
			points[3 * i + 1] = at.y;
			points[3 * i + 2] = at.z;
		}
		return new Whip(level, this, new Twine(points), its, fromEnd);
	}
}
