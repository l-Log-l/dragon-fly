package dev.dragonfly.client.isle;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * Откуда смотрят. Угол зрения узкий, а отошли далеко: островок выглядит моделью на столе, а не местом, где стоишь.
 *
 * @param eye из мира — в −1…1 холста
 * @param wide размер холста, точек меню
 * @param from откуда смотрят
 */
record View(Matrix4f eye, float wide, float high, Vector3f from) {
	private static final float ANGLE = (float) Math.toRadians(14);

	/**
	 * @param yaw вокруг, радиан
	 * @param pitch насколько сверху, радиан
	 * @param scale точек меню на блок у середины
	 * @param middle что в середине холста
	 */
	static View of(float yaw, float pitch, float scale, float wide, float high, Vector3f middle) {
		float far = high / scale / 2 / (float) Math.tan(ANGLE / 2);
		Matrix4f eye = new Matrix4f().perspective(ANGLE, wide / high, far - 40, far + 60).translate(0, 0, -far).rotateX(pitch).rotateY(-yaw).translate(-middle.x, -middle.y, -middle.z);
		Vector3f from = new Vector3f(0, 0, far).rotateX(-pitch).rotateY(yaw).add(middle);
		return new View(eye, wide, high, from);
	}

	/** Где на холсте это место, точек меню от левого верхнего угла; z — как далеко. */
	Vector3f place(float x, float y, float z) {
		Vector4f at = eye.transform(new Vector4f(x, y, z, 1));
		return new Vector3f((at.x / at.w + 1) / 2 * wide, (1 - at.y / at.w) / 2 * high, at.w);
	}

	/** Куда смотрит эта точка холста: направление от {@link #from}. */
	Vector3f way(float x, float y) {
		Vector3f there = new Matrix4f(eye).invert().transformProject(new Vector3f(2 * x / wide - 1, 1 - 2 * y / high, 1));
		return there.sub(from).normalize();
	}
}
