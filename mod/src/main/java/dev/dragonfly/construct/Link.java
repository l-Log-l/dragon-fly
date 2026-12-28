package dev.dragonfly.construct;

import dev.dragonfly.api.physics.Loss;
import dev.dragonfly.engine.EngineWorld;
import dev.dragonfly.engine.protocol.Orders;
import it.unimi.dsi.fastutil.ints.IntLinkedOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import org.jspecify.annotations.Nullable;

/** То, что связывает два места: шарнир или верёвка. Где у него концы и работает ли оно, решает {@link Links}, а какое оно — оно само. */
abstract class Link {
	final UUID uuid;
	Anchor a, b;
	/** Кто его ведёт. */
	Links links;
	/** Номер в движке; 0 — сейчас его там нет. */
	long handle;
	/** Нет ли его уже — или так и не вышло. */
	boolean gone;

	Link(UUID uuid, Anchor a, Anchor b) {
		this.uuid = uuid;
		this.a = a;
		this.b = b;
	}

	/** Места двора, без которых ему не работать. */
	IntSet plots() {
		IntSet plots = new IntLinkedOpenHashSet(2);
		if (a.plot() != Anchor.WORLD) {
			plots.add(a.plot());
		}
		if (b.plot() != Anchor.WORLD) {
			plots.add(b.plot());
		}
		return plots;
	}

	/** Держится ли оно за что-нибудь из этих клеток. */
	boolean rides(LongSet cells) {
		return !a.air() && cells.contains(a.cell().asLong()) || !b.air() && cells.contains(b.cell().asLong());
	}

	/**
	 * Блоки из этих клеток переехали, а за ними и концы.
	 *
	 * @param ship какое место мира они заняли; {@code null} — переехали не в мир
	 */
	void moved(LongSet went, Placement there, @Nullable BoundingBox ship) {
		a = !a.air() && went.contains(a.cell().asLong()) ? a.moved(there, ship) : a;
		b = !b.air() && went.contains(b.cell().asLong()) ? b.moved(there, ship) : b;
	}

	/** Блок в этой клетке стал другим. {@code false} — держаться за него больше нельзя. */
	boolean reshaped(BlockPos pos) {
		return true;
	}

	/** Можно ли завести его прямо сейчас. {@code one} и {@code two} — конструкции его концов; {@code null} — это мир или её пока нет. */
	boolean fits(@Nullable ServerConstruct one, @Nullable ServerConstruct two) {
		return one != two && Links.ready(a, one) && Links.ready(b, two);
	}

	/** Заводит его в движке под номером {@link #handle}. Тела обеих конструкций там уже есть; {@code null} — это мир. */
	abstract void put(Orders orders, @Nullable ServerConstruct one, @Nullable ServerConstruct two);

	/** Убирает из движка. */
	abstract void cut(Orders orders);

	/** Узнаёт у движка, в каком он положении, и запоминает: заново его заведут таким же. */
	abstract void look(EngineWorld engine);

	/** Сейчас его не станет, а пока ещё известно, где оно было. */
	void last(Loss why) {
	}

	/** Рассказывает модам, что его больше нет. */
	abstract void farewell(Loss why);
}
