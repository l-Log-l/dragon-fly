package dev.dragonfly.create;

import com.zurrtum.create.content.kinetics.KineticNetwork;
import com.zurrtum.create.content.kinetics.base.GeneratingKineticBlockEntity;
import com.zurrtum.create.content.kinetics.base.KineticBlockEntity;
import com.zurrtum.create.foundation.blockEntity.SmartBlockEntity;
import dev.dragonfly.create.mixin.world.KineticBlockEntityAccessor;
import dev.dragonfly.create.mixin.world.TorquePropagatorAccessor;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Вращение при переезде. Сеть Create — это один источник номера и общий счёт: сколько мощности дают и сколько берут. Уехали все вместе — вращение не
 * прерывается ни на тик. Уехала часть — каждая остаётся при своих моторах, а у кого мотора не осталось, останавливается.
 */
final class Drives {
	/** Сети, из которых кто-то уехал. */
	private final Set<KineticNetwork> bereft = Collections.newSetFromMap(new IdentityHashMap<>());

	/** Снимает вал со счёта. Не через {@link KineticNetwork#remove}: тот сказал бы валу, что он встал. */
	void leave(KineticBlockEntity drive) {
		if (!drive.hasNetwork()) {
			return;
		}
		KineticNetwork net = drive.getOrCreateNetwork();
		net.sources.remove(drive);
		net.members.remove(drive);
		if (net.members.isEmpty()) {
			bereft.remove(net);
			Map<Long, KineticNetwork> all = TorquePropagatorAccessor.dragonfly$networks().get(drive.getLevel());
			if (all != null) {
				all.remove(net.id, net);
			}
		} else {
			bereft.add(net);
		}
	}

	/** @param afresh их повернули, и вращение разойдётся по ним заново */
	void settle(Map<SmartBlockEntity, Relocation.Arrived> arrived, boolean afresh) {
		Map<Long, KineticBlockEntity> nets = new HashMap<>();
		List<KineticBlockEntity> cut = new ArrayList<>();
		arrived.forEach((entity, about) -> {
			if (entity instanceof KineticBlockEntity drive) {
				if (drive.hasNetwork()) {
					// счёт откроют заново, по тем, кто приехал: иначе за нею числилась бы и нагрузка оставшихся
					drive.getOrCreateNetwork().initialized = true;
					nets.put(drive.network, drive);
				}
				if (about.cut()) {
					cut.add(drive);
				}
				if (afresh && drive instanceof GeneratingKineticBlockEntity motor) {
					motor.reActivateSource = true;
				}
			}
		});
		for (KineticBlockEntity drive : cut) {
			if (!drive.isRemoved() && drive.hasSource()) {
				// дальше Create сам пройдёт по всем, кто крутился от него, и поищет им другой мотор
				drive.removeSource();
				drive.detachKinetics();
			}
		}
		// со счётом — когда все приехавшие заведутся и запишутся в свою сеть
		Later.in(2, () -> nets.values().forEach(drive -> {
			if (!drive.isRemoved()) {
				drive.networkDirty = true;
			}
		}));
		for (KineticNetwork net : bereft) {
			for (KineticBlockEntity drive : net.members.keySet()) {
				// пусть проверит свой источник сейчас, а не через три секунды
				((KineticBlockEntityAccessor) drive).dragonfly$validateIn(0);
				drive.networkDirty = true;
			}
		}
	}
}
