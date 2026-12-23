package dev.dragonfly.client.light;

import dev.dragonfly.client.ClientConstruct;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.Direction;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Собственный свет одной конструкции: считается в фоне заново, когда сменились её блоки или она перевернулась. */
public final class OwnLight {
	private static final Logger LOG = LoggerFactory.getLogger("dragonfly/light");
	/** Больше секций с блоками не считать: на это ушли бы сотни мегабайт. */
	private static final int MOST = 1500;
	/** Сколько отдыхать после счёта: во столько раз дольше его самого. Мигающая лампа большого корабля не займёт собой поток. */
	private static final int REST = 4;
	/** «Вверх» меняется, когда другая сторона смотрит в небо заметно прямее. */
	private static final double SURE = 0.1;

	private record Done(ShipLight light, long took) {
	}

	private final ClientConstruct construct;
	private @Nullable ShipLight light;
	private @Nullable CompletableFuture<Done> next;
	private boolean stale = true;
	private Direction up = Direction.UP;
	private long rested = System.nanoTime();

	/** Чей свет лежит на видеокарте и где: место каждой его страницы. */
	private @Nullable ShipLight stored;
	private int[] slots = {};

	public OwnLight(ClientConstruct construct) {
		this.construct = construct;
	}

	/** В ней сменился блок. */
	public void changed() {
		stale = true;
	}

	/** Свет, каким он известен сейчас; {@code null} — ещё не сосчитан. */
	@Nullable ShipLight get() {
		return light;
	}

	/** Раз в кадр: забирает досчитанное, заказывает новое. */
	void refresh() {
		if (next != null && next.isDone()) {
			try {
				Done done = next.join();
				light = done.light;
				rested = System.nanoTime() + done.took * REST;
			} catch (RuntimeException problem) {
				LOG.error("Свет конструкции {} не сосчитан", construct.id, problem);
			}
			next = null;
		}
		turn();
		if (!stale || next != null || System.nanoTime() - rested < 0) {
			return;
		}
		stale = false;
		List<Spread.Blocks> blocks = new ArrayList<>();
		construct.blocks((at, section) -> blocks.add(new Spread.Blocks(at, section.getStates().copy())));
		if (blocks.isEmpty() || blocks.size() > MOST) {
			light = null;
			return;
		}
		Direction sky = up;
		next = CompletableFuture.supplyAsync(() -> {
			long start = System.nanoTime();
			return new Done(Spread.of(blocks, sky), System.nanoTime() - start);
		}, Util.backgroundExecutor().forName("dragonfly_light"));
	}

	private void turn() {
		Vec3 sky = construct.frame().turnIn(new Vec3(0, 1, 0));
		Direction next = Direction.getApproximateNearest(sky);
		if (next != up && next.getUnitVec3().dot(sky) > up.getUnitVec3().dot(sky) + SURE) {
			up = next;
			stale = true;
		}
	}

	/** Место каждой страницы {@link #get()} на видеокарте. Туда уходит только то, что сменилось. */
	int[] store(LightBuffer buffer) {
		if (stored == light) {
			return slots;
		}
		int[] places = new int[light == null ? 0 : light.pages.length];
		for (int i = 0; i < places.length; i++) {
			byte[] page = light.pages[i];
			if (page == null) {
				continue;
			}
			int old = stored == null ? -1 : stored.index(light.lowX + i % light.sizeX, light.lowY + i / light.sizeX / light.sizeZ, light.lowZ + i / light.sizeX % light.sizeZ);
			int slot = old < 0 ? 0 : slots[old];
			boolean same = slot != 0 && Arrays.equals(page, stored.pages[old]);
			if (slot == 0) {
				slot = buffer.take();
			} else {
				slots[old] = 0;
			}
			if (slot != 0 && !same) {
				buffer.write(slot, page);
			}
			places[i] = slot;
		}
		release(buffer);
		stored = light;
		slots = places;
		return slots;
	}

	/** Конструкции больше нет. */
	void release(LightBuffer buffer) {
		for (int slot : slots) {
			buffer.give(slot);
		}
		slots = new int[0];
		stored = null;
	}
}
