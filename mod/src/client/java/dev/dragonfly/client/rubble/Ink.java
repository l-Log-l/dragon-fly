package dev.dragonfly.client.rubble;

/** Куда ложится прозрачное: пыль, стёкла, а без шейдер-пака и искры. Всё это — грани о четырёх углах, от дальней к ближней. */
public interface Ink {
	/** Дальше — новая грань, и на экране она шириной примерно в столько точек. {@code fine} — точки у её картинки мелкие. */
	void next(float pixels, boolean fine);

	/**
	 * Угол грани, по порядку.
	 *
	 * @param frame который кадр картинки, с пометкой
	 * @param marks остальные пометки: их разбирает шейдер
	 */
	void corner(int corner, float x, float y, float z, int color, float u, float v, int frame, int marks, int light, float normalX, float normalY, float normalZ);

	void draw();
}
