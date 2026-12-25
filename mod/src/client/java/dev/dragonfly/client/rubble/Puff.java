package dev.dragonfly.client.rubble;

import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;

/** Клуб пыли. Чем дальше он прокатился, тем больше набрал воздуха — и тем он шире и прозрачнее: пыли в нём сколько было. */
final class Puff extends Bit {
	/** Столько разных клубов на картинке и столько у каждого кадров. */
	static final int KINDS = 8, FRAMES = 8;
	/** На столько он раздаётся за каждый пройденный блок: так набирает воздух любой клуб, который катится сам. */
	private static final float GATHERS = 0.2f;
	/** С такой полуширины при рождении у клуба видны и самые мелкие его бугорки. */
	private static final float LARGE = 1.2f;

	final int color;
	/** Полширины при рождении и сейчас, блоков. */
	final float born;
	float size, oldSize;
	private final float thick;
	final float lift;
	/** Во сколько раз мельче вихри у крупного клуба, если мерить их его шириной. */
	final float tight;
	final int kind;
	final boolean mirrored;
	private final float roll, spin;
	/** Если пыли на экране слишком много, первыми пропадают те, у кого это число больше. От 0 до 1. */
	final float rank;
	private float path;

	Puff(double x, double y, double z, double wayX, double wayY, double wayZ, Look look, int color, float size, int life, RandomSource random) {
		super(x, y, z, wayX, wayY, wayZ, life);
		this.color = color;
		this.born = this.size = oldSize = size;
		thick = look.thick() * Mth.nextFloat(random, 0.75f, 1);
		lift = look.lift();
		tight = Math.min(0.6f / size, 1);
		kind = random.nextInt(KINDS);
		mirrored = random.nextBoolean();
		// поворачивать сильнее нельзя: у картинки есть верх, и он светлее низа
		roll = Mth.nextFloat(random, -0.6f, 0.6f);
		spin = Mth.nextFloat(random, -0.008f, 0.008f);
		rank = random.nextFloat();
	}

	/** Набирает воздух: толкает он теперь больше, чем прежде, и оттого едет медленнее. По бокам у него такие же, и растёт он только вверх и вперёд. */
	void gather() {
		float before = born + GATHERS * path;
		path += (float) speed();
		float now = born + GATHERS * path, keeps = before * before / (now * now);
		wayX *= keeps;
		wayY *= keeps;
		wayZ *= keeps;
		oldSize = size;
		size = now + 0.4f * born * (1 - (float) Math.exp(-age / 12f));
	}

	boolean large() {
		return born > LARGE;
	}

	float roll(float part) {
		return roll + spin * (age + part);
	}

	/** Насколько он плотен: сначала вырывается, потом редеет. */
	float film(float part) {
		float gone = gone(part), wide = Mth.lerp(part, oldSize, size);
		return thick * Math.min((age + part) / 2, 1) * Math.min(1, (float) Math.pow(1.7f * born / wide, 1.1)) * Mth.sqrt(1 - gone);
	}

	/** Какая его часть уже растаяла: сперва самые тонкие края. */
	float melts(float part) {
		float gone = gone(part);
		return 0.03f + 0.55f * gone * gone * gone;
	}
}
