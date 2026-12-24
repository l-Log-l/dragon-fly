package dev.dragonfly.client.sound;

/** Быстрое преобразование Фурье над {@code size} комплексными числами, на месте. */
final class Fourier {
	final int size;
	private final float[] cos, sin;

	/** @param size степень двойки */
	Fourier(int size) {
		this.size = size;
		cos = new float[size / 2];
		sin = new float[size / 2];
		for (int i = 0; i < size / 2; i++) {
			cos[i] = (float) Math.cos(2 * Math.PI * i / size);
			sin[i] = (float) -Math.sin(2 * Math.PI * i / size);
		}
	}

	void run(float[] re, float[] im) {
		for (int i = 1, j = 0; i < size; i++) {
			int bit = size >> 1;
			for (; (j & bit) != 0; bit >>= 1) {
				j ^= bit;
			}
			j ^= bit;
			if (i < j) {
				float swap = re[i];
				re[i] = re[j];
				re[j] = swap;
				swap = im[i];
				im[i] = im[j];
				im[j] = swap;
			}
		}
		for (int half = 1, stride = size >> 1; half < size; half <<= 1, stride >>= 1) {
			for (int start = 0; start < size; start += 2 * half) {
				for (int i = 0, turn = 0; i < half; i++, turn += stride) {
					int a = start + i, b = a + half;
					float x = re[b] * cos[turn] - im[b] * sin[turn], y = re[b] * sin[turn] + im[b] * cos[turn];
					re[b] = re[a] - x;
					im[b] = im[a] - y;
					re[a] += x;
					im[a] += y;
				}
			}
		}
	}

	/** Обратное: то же самое, если поменять местами части. */
	void back(float[] re, float[] im) {
		run(im, re);
		float scale = 1f / size;
		for (int i = 0; i < size; i++) {
			re[i] *= scale;
			im[i] *= scale;
		}
	}
}
