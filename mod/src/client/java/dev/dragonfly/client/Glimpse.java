package dev.dragonfly.client;

import dev.dragonfly.construct.Frame;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.entity.Stance;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Кадр между тиками. Конструкции переставляют тех, кто на них, раз в тик и сразу, а видно должно быть плавно. Поэтому, пока
 * кадр рисуется, и они, и все их пассажиры стоят там, где они в этот миг: камера, прицел, имена и чужие моды видят одно и то же.
 * Потом всё возвращается бит в бит.
 */
public final class Glimpse implements AutoCloseable {
	private final ClientConstructs constructs;
	private final float part;
	private final List<Stance> moved = new ArrayList<>();

	public Glimpse(ClientLevel level, float part) {
		constructs = ClientConstructs.of(level);
		this.part = part;
		constructs.show(part);
		for (Entity entity : constructs.walking().carried()) {
			Ride ride = Ride.of(entity);
			if (ride != null && !entity.isRemoved() && entity.level() == level) {
				move(entity, constructs.get(ride.host()), ride.slip().scale(1 - part));
			}
		}
		for (Entity rider : constructs.walking().seated()) {
			if (!rider.isRemoved() && rider.level() == level && Ride.host(rider) instanceof ClientConstruct ship) {
				move(rider, ship, Vec3.ZERO);
			}
		}
	}

	private void move(Entity entity, @Nullable ClientConstruct host, Vec3 slip) {
		Vec3 by = slip;
		float turn = 0;
		if (host != null && host.moving()) {
			Frame exact = host.exact(), shown = host.frame();
			Vec3 at = new Vec3(between(entity.xo, entity.getX()), between(entity.yo, entity.getY()), between(entity.zo, entity.getZ()));
			by = by.add(Ride.moved(entity, at, exact, shown)).subtract(at);
			turn = exact.yawTo(shown);
		}
		moved.add(new Stance(entity));
		Stance.shift(entity, by, turn);
		for (Entity passenger : entity.getPassengers()) {
			move(passenger, host, slip);
		}
	}

	private double between(double from, double to) {
		return from + (to - from) * part;
	}

	@Override
	public void close() {
		moved.forEach(Stance::restore);
		constructs.hide();
	}
}
