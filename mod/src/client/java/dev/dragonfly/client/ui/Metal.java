package dev.dragonfly.client.ui;

/**
 * Из чего сделано то, за что берутся. Медь — главное на экране и всё, что игрок сменил; патина — как было, никто не трогал: медь зеленеет, когда
 * её не касаются. Остальное — по делу.
 */
public enum Metal {
	COPPER(0xFFE08A55, 0xFFEE9C66, 0xFFF7B07C, 0xFF8E4526, 0xFF36160B),
	PATINA(0xFF7FA394, 0xFF93B6A7, 0xFFA7C4B6, 0xFF3F6156, 0xFF0C1A17),
	/** Второстепенное. */
	SLATE(0xFF2F584D, 0xFF3A6A5D, 0xFF4D8272, 0xFF12251F, 0xFFF6ECD6),
	/** Опасное. */
	BRICK(0xFFB8452F, 0xFFC9573F, 0xFFE07A5E, 0xFF6A2115, 0xFFF6ECD6),
	/** Заперто. */
	STONE(0xFF4A5C56, 0xFF4A5C56, 0xFF5A6E67, 0xFF2C3A35, 0xFF9DB0A8);

	/** Лицо, оно же под мышью, блик по краю, кромка снизу, надпись. */
	final int face, lit, shine, edge, ink;

	Metal(int face, int lit, int shine, int edge, int ink) {
		this.face = face;
		this.lit = lit;
		this.shine = shine;
		this.edge = edge;
		this.ink = ink;
	}

	/**
	 * Кусок такого металла: лицо с бликом, под ним — кромка, которая и делает его толстым.
	 *
	 * @param height вместе с кромкой
	 * @param deep толщина кромки
	 * @param down на сколько его вдавили; меньше нуля — приподнялся
	 */
	Shape lay(Shape to, float x, float y, float width, float height, int cut, float deep, float down, boolean over) {
		float top = y + down, high = height - deep;
		to.plate(x, top + 2 * cut, width, y + height - top - 2 * cut, cut, edge);
		to.plate(x, top, width, high, cut, over ? lit : face);
		to.rect(x + cut, top, x + width - cut, top + 1, shine);
		return to.rect(x, top + cut, x + 1, top + high - cut, 0x80000000 | shine & 0xFFFFFF);
	}
}
