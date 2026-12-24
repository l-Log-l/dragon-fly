package dev.dragonfly.client.rubble;

/** То, что разлетелось от удара: где оно, куда летит и долго ли ему ещё быть. */
abstract sealed class Bit permits Puff, Chip, Spark {
	double x, y, z, oldX, oldY, oldZ;
	/** Блоков за тик. */
	double wayX, wayY, wayZ;
	int age;
	final int life;
	/** Сколько света там, где оно сейчас. */
	int light;

	Bit(double x, double y, double z, double wayX, double wayY, double wayZ, int life) {
		this.x = oldX = x;
		this.y = oldY = y;
		this.z = oldZ = z;
		this.wayX = wayX;
		this.wayY = wayY;
		this.wayZ = wayZ;
		this.life = life;
	}

	/** Какая доля жизни прошла. */
	final float gone(float part) {
		return Math.min((age + part) / life, 1);
	}

	final double speed() {
		return Math.sqrt(wayX * wayX + wayY * wayY + wayZ * wayZ);
	}
}
