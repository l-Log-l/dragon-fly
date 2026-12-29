package dev.dragonfly.construct;

import it.unimi.dsi.fastutil.objects.Object2FloatMap;
import it.unimi.dsi.fastutil.objects.Object2FloatOpenHashMap;

/** С какой силой сейчас работают устройства конструкции: сервер знает это от движка, а игрок — от сервера. */
public final class Works {
	/**
	 * @param cell клетка двора
	 * @param slot которое это устройство у своего блока
	 */
	public record Place(long cell, int slot) {
	}

	/** Кто молчит, того здесь нет. */
	private final Object2FloatOpenHashMap<Place> forces = new Object2FloatOpenHashMap<>();

	public float force(long cell, int slot) {
		return forces.isEmpty() ? 0 : forces.getFloat(new Place(cell, slot));
	}

	/** @return сменилась ли сила */
	public boolean set(Place place, float force) {
		return (force == 0 ? forces.removeFloat(place) : forces.put(place, force)) != force;
	}

	public Object2FloatMap<Place> all() {
		return forces;
	}
}
