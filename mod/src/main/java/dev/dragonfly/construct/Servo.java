package dev.dragonfly.construct;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.dragonfly.api.physics.Motor;
import dev.dragonfly.api.physics.Way;
import dev.dragonfly.engine.protocol.Orders;

/**
 * Мотор соединения, каким его задал мод: в блоках и градусах.
 *
 * @param most наибольшая сила, Н или Н·м; меньше нуля — в собственных весах того, что он двигает
 */
public record Servo(Kind kind, double to, double speed, double hertz, double damping, float most) implements Motor {
	enum Kind {
		OFF, SPEED, REACH, SPRING
	}

	static final Codec<Servo> CODEC = RecordCodecBuilder.create(i -> i.group(
			Names.codec(Kind.values()).fieldOf("kind").forGetter(Servo::kind),
			Codec.DOUBLE.optionalFieldOf("to", 0.0).forGetter(Servo::to),
			Codec.DOUBLE.optionalFieldOf("speed", 0.0).forGetter(Servo::speed),
			Codec.DOUBLE.optionalFieldOf("hertz", 0.0).forGetter(Servo::hertz),
			Codec.DOUBLE.optionalFieldOf("damping", 0.0).forGetter(Servo::damping),
			Codec.FLOAT.optionalFieldOf("most", 0f).forGetter(Servo::most)
	).apply(i, Servo::new));

	public static final Servo OFF = new Servo(Kind.OFF, 0, 0, 0, 0, 0);
	/** Сколько собственных весов у мотора, которому силы не назвали. */
	private static final float USUAL = -4;

	public static Servo speed(double speed) {
		return new Servo(Kind.SPEED, 0, Numbers.finite(speed, "скорость"), 0, 0, USUAL);
	}

	public static Servo reach(double to, double speed) {
		return new Servo(Kind.REACH, Numbers.finite(to, "место"), Numbers.most(speed, "скорость"), 0, 0, USUAL);
	}

	public static Servo spring(double to, double hertz, double damping) {
		return new Servo(Kind.SPRING, Numbers.finite(to, "место"), 0, Numbers.most(hertz, "частота"), Numbers.most(damping, "затухание"), Float.MAX_VALUE);
	}

	@Override
	public Servo strength(double most) {
		return limited(Numbers.most(most, "сила"));
	}

	@Override
	public Servo weights(double times) {
		return limited(-Numbers.most(times, "сила"));
	}

	private Servo limited(float most) {
		return kind == Kind.OFF ? this : new Servo(kind, to, speed, hertz, damping, most);
	}

	/** Приказывает движку. Там угол — в радианах. */
	void order(Orders orders, long joint, Way way) {
		int axis = way.ordinal();
		float to = (float) (way.turns() ? Math.toRadians(this.to) : this.to), speed = (float) (way.turns() ? Math.toRadians(this.speed) : this.speed);
		switch (kind) {
			case OFF -> orders.idle(joint, axis);
			case SPEED -> orders.motor(joint, axis, speed, most);
			case REACH -> orders.reach(joint, axis, to, speed, most);
			case SPRING -> orders.swing(joint, axis, to, (float) hertz, (float) damping, most);
		}
	}
}
