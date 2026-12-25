package dev.dragonfly.client.light;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.Later;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Собственный свет одной конструкции: считается в фоне заново, когда сменились её блоки или она перевернулась. */
public final class OwnLight {
	/** Больше секций с блоками не считать: на это ушли бы сотни мегабайт. */
	private static final int MOST = 1500;
	/** «Вверх» меняется, когда другая сторона смотрит в небо заметно прямее. */
	private static final double SURE = 0.1;

	private final ClientConstruct construct;
	private final Later<ShipLight> light = new Later<>("dragonfly_light");
	private Direction up = Direction.UP;

	/** Чей свет лежит на видеокарте и где: место каждой его страницы. */
	private @Nullable ShipLight stored;
	private int[] slots = {};

	public OwnLight(ClientConstruct construct) {
		this.construct = construct;
	}

	/** В ней сменился блок. */
	public void changed() {
		light.changed();
	}

	/** Сменился корпус: по прежнему в сухом трюме видно море. */
	public void refitted() {
		light.wrong();
	}

	/** Свет, каким он известен сейчас; {@code null} — ещё не сосчитан. */
	@Nullable ShipLight get() {
		return light.get();
	}

	/** Сосчитан ли он хоть раз. */
	public boolean known() {
		return light.known();
	}

	/** Сосчитан ли он для нынешних блоков. */
	public boolean fresh() {
		return light.fresh();
	}

	/** Раз в кадр: забирает досчитанное, заказывает новое. */
	public void refresh() {
		turn();
		light.refresh(() -> {
			List<Spread.Blocks> blocks = new ArrayList<>();
			construct.blocks((at, section) -> blocks.add(new Spread.Blocks(at, section.getStates().copy())));
			var hull = construct.rooms().cells();
			Direction sky = up;
			return blocks.isEmpty() || blocks.size() > MOST ? null : () -> Spread.of(blocks, hull, sky);
		});
	}

	private void turn() {
		Vec3 sky = construct.frame().turnIn(new Vec3(0, 1, 0));
		Direction next = Direction.getApproximateNearest(sky);
		if (next != up && next.getUnitVec3().dot(sky) > up.getUnitVec3().dot(sky) + SURE) {
			up = next;
			light.changed();
		}
	}

	/** Место каждой страницы {@link #get()} на видеокарте. Туда уходит только то, что сменилось. */
	int[] store(LightBuffer buffer) {
		ShipLight light = get();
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
