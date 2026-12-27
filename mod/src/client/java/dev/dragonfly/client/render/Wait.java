package dev.dragonfly.client.render;

/** Ждёт, пока секция мира соберёт сетку с тем, что в ней сменилось. */
final class Wait {
	final Ground section;
	final long node;
	/** Ждут ли, пока она эту сетку покажет, или хватит и того, что собрала. */
	private final boolean shown;
	/** Сколько сеток у неё было, когда её в последний раз видели устаревшей. */
	private int old;
	/** Сменилось ли в ней хоть что-нибудь и собрано ли уже новое. */
	private boolean changed, over;

	Wait(Ground section, boolean shown) {
		this.section = section;
		this.shown = shown;
		node = section.dragonfly$node();
		look();
	}

	/**
	 * Звать в начале кадра и ещё раз, когда готовые сетки уже забрали, а новых не заказывали: тогда у чистой секции новая сетка — точно с тем,
	 * чего ждут. Sodium сначала заказывает и только потом забирает, зато не заказывает ничего, пока не вернулось прежнее.
	 */
	void look() {
		boolean dirty = section.dragonfly$dirty();
		changed |= dirty;
		if (section.dragonfly$node() != node) {
			over = true; // игрок ушёл, и она занята другим местом
		} else if (dirty || !changed) {
			old = section.dragonfly$built();
		} else if ((shown ? section.dragonfly$shown() : section.dragonfly$built()) > old) {
			over = true;
		}
	}

	/** Ждать от неё больше нечего. */
	boolean over() {
		return over || !changed;
	}
}
