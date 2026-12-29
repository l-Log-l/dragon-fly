package dev.dragonfly.construct;

import dev.dragonfly.net.RopeGonePayload;
import dev.dragonfly.net.RopePayload;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Кому из игроков какие верёвки показаны и что о них ещё не сказано. */
final class Strands {
	/** Дальше этого верёвку не видно, блоков; пропадает она чуть дальше, чем появляется, чтобы на границе не мигать. */
	private static final double FAR = 160, SLACK = 16;
	/** Раз во сколько тиков смотреть, кто к ней подошёл. */
	private static final int LOOK = 10;

	private final ServerLevel level;
	private final ServerConstructs constructs;

	Strands(ServerLevel level, ServerConstructs constructs) {
		this.level = level;
		this.constructs = constructs;
	}

	/** Конец тика: рассказывает, что переменилось. */
	void tell(List<Cord> cords) {
		boolean look = level.getGameTime() % LOOK == 0;
		for (Cord cord : cords) {
			if (look || cord.fresh) {
				cord.fresh = false;
				watch(cord);
			}
			if (cord.stirred && !cord.watchers.isEmpty()) {
				RopePayload now = message(cord);
				if (now != null && !now.like(cord.told)) {
					cord.told = now;
					cord.watchers.forEach(player -> ServerPlayNetworking.send(player, now));
				}
			}
			cord.stirred = false;
		}
	}

	/** Смотрит, кто её теперь видит. */
	private void watch(Cord cord) {
		List<Vec3> path = null;
		for (ServerPlayer player : level.players()) {
			boolean sees = cord.watchers.contains(player);
			path = path == null ? cord.path() : path;
			if (sees(player, cord, path, sees ? SLACK : 0) == sees) {
				continue;
			}
			if (sees) {
				cord.watchers.remove(player);
				ServerPlayNetworking.send(player, new RopeGonePayload(cord.thread, constructs.step(), -1));
				continue;
			}
			RopePayload now = message(cord);
			if (now != null) {
				cord.told = now;
				cord.watchers.add(player);
				ServerPlayNetworking.send(player, now);
			}
		}
		cord.watchers.removeIf(player -> player.level() != level || player.hasDisconnected());
	}

	/** Показаны ли ему все корабли, за которые она держится, и не слишком ли она далеко. */
	private boolean sees(ServerPlayer player, Cord cord, List<Vec3> path, double margin) {
		if (!ServerPlayNetworking.canSend(player, RopePayload.TYPE) || !cord.plots().intStream().allMatch(plot -> {
			ServerConstruct ship = constructs.onPlot(plot);
			return ship != null && ship.watchers.containsKey(player);
		})) {
			return false;
		}
		double most = Math.min(FAR, Math.min(player.requestedViewDistance(), level.getServer().getPlayerList().getViewDistance()) * 16) + margin;
		Vec3 eyes = player.getEyePosition();
		for (int i = 1; i < path.size(); i++) {
			if (nearest(path.get(i - 1), path.get(i), eyes).distanceToSqr(eyes) < most * most) {
				return true;
			}
		}
		return false;
	}

	/** Ближайшее к этому месту на отрезке. */
	static Vec3 nearest(Vec3 from, Vec3 to, Vec3 at) {
		Vec3 way = to.subtract(from);
		double size = way.lengthSqr();
		return size < 1e-12 ? from : from.lerp(to, Math.clamp(at.subtract(from).dot(way) / size, 0, 1));
	}

	/** {@code null} — рассказать о ней пока нечего: корабля, за который она держится, здесь ещё нет. */
	private @Nullable RopePayload message(Cord cord) {
		List<RopePayload.Node> nodes = new ArrayList<>(cord.kinks.size() + 2);
		nodes.add(RopePayload.Node.of(cord.a.cell(), cord.a.at()));
		cord.kinks.forEach(kink -> nodes.add(RopePayload.Node.of(kink.cell(), kink.at())));
		nodes.add(RopePayload.Node.of(cord.b.cell(), cord.b.at()));
		if (!cord.plots().intStream().allMatch(plot -> constructs.onPlot(plot) != null)) {
			return null;
		}
		HeldRope held = cord instanceof HeldRope one ? one : null;
		float strain = cord.handle == 0 || cord.strength == Float.MAX_VALUE ? 0 : Math.min(cord.tension / cord.strength, 1);
		return new RopePayload(cord.thread, constructs.step(), held == null ? -1 : held.holder.getId(), held == null ? 0 : held.hand, cord.kind(0), cord.kind(1), nodes, cord.rest, strain,
				cord instanceof ServerRope rope && rope.fixed, cord instanceof ServerRope rope ? Optional.ofNullable(rope.look) : Optional.empty());
	}

	/** Верёвки сейчас не станет. {@code at} — где она разошлась, в мире; {@code null} — её просто убрали. */
	void gone(Cord cord, @Nullable Vec3 at) {
		if (!cord.watchers.isEmpty()) {
			RopeGonePayload message = new RopeGonePayload(cord.thread, constructs.step(), at == null ? -1 : part(cord.path(), at));
			cord.watchers.stream().filter(player -> !player.hasDisconnected()).forEach(player -> ServerPlayNetworking.send(player, message));
			cord.watchers.clear();
		}
	}

	/** Игрок уходит из этого измерения и всё, что здесь видел, забудет сам. */
	void left(List<Cord> cords, ServerPlayer player) {
		cords.forEach(cord -> cord.watchers.remove(player));
	}

	/** На какой доле своей длины она ближе всего к этому месту. */
	private static float part(List<Vec3> path, Vec3 at) {
		double all = Cord.length(path), gone = 0, best = 0, least = Double.MAX_VALUE;
		for (int i = 1; i < path.size(); i++) {
			Vec3 near = nearest(path.get(i - 1), path.get(i), at);
			if (near.distanceToSqr(at) < least) {
				least = near.distanceToSqr(at);
				best = gone + near.distanceTo(path.get(i - 1));
			}
			gone += path.get(i).distanceTo(path.get(i - 1));
		}
		return all < 1e-6 ? 0 : (float) (best / all);
	}
}
