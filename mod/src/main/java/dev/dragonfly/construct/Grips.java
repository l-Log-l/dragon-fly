package dev.dragonfly.construct;

import dev.dragonfly.Tuning;
import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.net.GripPayload;
import dev.dragonfly.net.GunPayload;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Грави-пушки измерения: кто какую конструкцию несёт, бросает, толкает и закрепляет в воздухе. */
public final class Grips {
	/** Ближе и дальше этого конструкцию не держат, блоков. */
	public static final double NEAREST = 2, FARTHEST = 128;
	/** Ближе этого не держат палубу, на которой стоят: до неё и так рукой подать. */
	private static final double UNDERFOOT = 0.5;
	/** Бросок самой тяжёлой и самой лёгкой, блоков в секунду. */
	private static final double HEAVE = 15, FLING = 40;
	/** Толчок без хватки — самой тяжёлой и самой лёгкой, блоков в секунду. */
	private static final double SHOVE = 4, KICK = 14;
	/** Быстрее толчок в край её не закрутит, радиан в секунду. */
	private static final double WHIRL = 3;
	/** Столько тиков между толчками. */
	private static final int REST = 5;
	/** Столько тиков за удары конструкции в ответе тот, кто её отпустил. */
	private static final int ANSWERS = 200;

	/** Кто отпустил её последним и до какого тика он за неё в ответе. */
	private record Throw(ServerPlayer by, long until) {
	}

	private final ServerLevel level;
	private final ServerConstructs constructs;
	private final Map<ServerPlayer, Grip> grips = new Reference2ObjectOpenHashMap<>();
	private final Map<ServerConstruct, Throw> thrown = new Reference2ObjectOpenHashMap<>();

	Grips(ServerLevel level, ServerConstructs constructs) {
		this.level = level;
		this.constructs = constructs;
	}

	/** Как близко её можно подвести. {@code aboard} — он сам стоит на ней. */
	public static double nearest(boolean aboard) {
		return aboard ? UNDERFOOT : NEAREST;
	}

	/** Что он несёт; {@code null} — ничего. */
	public @Nullable ServerConstruct held(ServerPlayer player) {
		Grip grip = grips.get(player);
		return grip == null ? null : grip.construct;
	}

	/** Кто её несёт; {@code null} — никто. */
	public static @Nullable ServerPlayer holder(ServerConstruct construct) {
		return construct.grip == null ? null : construct.grip.player;
	}

	/** Кто недавно её бросил, толкнул или уронил: за то, кого она собьёт, в ответе он. {@code null} — никто. */
	public @Nullable ServerPlayer thrower(ServerConstruct construct) {
		Throw last = thrown.get(construct);
		return last == null || last.by.isRemoved() || last.by.level() != level ? null : last.by;
	}

	/** Кто в ответе за то, что она натворит: тот, кто её несёт, а если никто — кто недавно отпустил. */
	public @Nullable ServerPlayer blamed(ServerConstruct construct) {
		ServerPlayer holder = holder(construct);
		return holder == null ? thrower(construct) : holder;
	}

	private void blame(ServerPlayer player, ServerConstruct construct) {
		thrown.put(construct, new Throw(player, level.getGameTime() + ANSWERS));
	}

	/** Игрок что-то сделал грави-пушкой. Прислать он может что угодно, поэтому верить можно только проверенному. */
	public void act(ServerPlayer player, GunPayload what) {
		Grip grip = grips.get(player);
		ServerConstruct construct = what.body() == 0 ? held(player) : constructs.get(what.body());
		double turned = what.turn().lengthSquared();
		if (construct == null || !Grip.armed(player) || !Float.isFinite(what.reach()) || !Double.isFinite(what.at().lengthSqr()) || !(turned > 0.5 && turned < 2)) {
			return;
		}
		boolean own = grip != null && grip.construct == construct;
		Vec3 at = what.body() == 0 ? grip.at : what.at();
		try {
			switch (what.act()) {
				case TAKE -> take(player, construct, at, what);
				case PUSH -> push(player, construct, at);
				case PIN -> pin(player, construct, at);
				case LEAD -> {
					if (own) {
						grip.lead(what);
					}
				}
				case DROP -> {
					if (own) {
						release(construct);
						play(player, SoundEvents.AMETHYST_BLOCK_PLACE, 0.8f);
					}
				}
				case THROW -> {
					if (own) {
						hurl(player, construct);
					}
				}
			}
		} catch (AssemblyException refused) {
			player.displayClientMessage(refused.reason(), true);
			ServerPlayNetworking.send(player, message(construct, true));
		}
	}

	/** Вправе ли он её тронуть. */
	private void allow(ServerPlayer player, ServerConstruct construct, Vec3 at) throws AssemblyException {
		Assembly.allow(player);
		if (!Tuning.MOVE.get()) {
			throw Assembly.refusal("stopped");
		}
		ServerPlayer holder = holder(construct);
		if (holder != null && holder != player) {
			throw Assembly.refusal("taken", holder.getDisplayName());
		}
		if (!construct.embodied() || construct.frozen()) {
			throw Assembly.refusal("frozen");
		}
		Grip.reachable(player, construct, at);
		if (!construct.box().inflate(1).contains(at) || !level.mayInteract(player, construct.zero.offset(BlockPos.containing(at))) || !ConstructEvents.GRAB.invoker().grab(player, construct)) {
			throw Assembly.refusal("forbidden");
		}
	}

	private void take(ServerPlayer player, ServerConstruct construct, Vec3 at, GunPayload how) throws AssemblyException {
		allow(player, construct, at);
		ServerConstruct before = held(player);
		if (before != null) {
			release(before);
		}
		constructs.letGo(construct);
		constructs.calm(construct);
		constructs.pin(construct, false);
		Grip grip = new Grip(constructs, player, construct, at);
		grip.lead(how);
		hold(grip);
		play(player, SoundEvents.AMETHYST_BLOCK_RESONATE, 1.2f);
	}

	private void hold(Grip grip) {
		grips.put(grip.player, grip);
		grip.construct.grip = grip;
		care(grip.construct, true);
	}

	/** Её больше никто не держит. */
	void release(ServerConstruct construct) {
		Grip grip = construct.grip;
		if (grip != null) {
			grips.remove(grip.player);
			construct.grip = null;
			grip.release();
			blame(grip.player, construct);
			care(construct, false);
		}
	}

	/**
	 * Пока её несут, удары не ломают ни её, ни то, что она задела: иначе каждая поднятая постройка осыпалась бы о соседний угол. Существ
	 * она тоже лишь отодвигает.
	 */
	private void care(ServerConstruct construct, boolean careful) {
		construct.regripped = true;
		construct.order(constructs.orders(), orders -> orders.gentle(construct.id, careful));
	}

	/** Бросок. */
	private void hurl(ServerPlayer player, ServerConstruct construct) {
		Vec3 at = construct.grip.at;
		release(construct);
		shove(player, construct, at, HEAVE, FLING, Vec3.ZERO);
	}

	/** Толчок того, что под прицелом. */
	private void push(ServerPlayer player, ServerConstruct construct, Vec3 at) throws AssemblyException {
		if (player.getCooldowns().isOnCooldown(player.getMainHandItem())) {
			return;
		}
		allow(player, construct, at);
		if (construct.pinned) {
			throw Assembly.refusal("pinned");
		}
		release(construct);
		constructs.letGo(construct);
		constructs.calm(construct);
		shove(player, construct, at, SHOVE, KICK, construct.frame().turnOut(at.subtract(construct.center())));
	}

	/**
	 * Прибавляет скорости туда, куда он смотрит.
	 *
	 * @param at  в какую её точку, от нуля
	 * @param arm насколько это в стороне от центра масс: удар в край ещё и закрутит
	 */
	private void shove(ServerPlayer player, ServerConstruct construct, Vec3 at, double heavy, double light, Vec3 arm) {
		Vec3 kick = player.getLookAngle().scale(Mth.lerp(Grasp.lightness(construct.weight()), heavy, light));
		// как длинный брус: он противится повороту сильнее всего
		Vec3 whirl = arm.cross(kick).scale(12 / Mth.square(construct.size()));
		double fast = whirl.length();
		constructs.launch(construct, construct.velocity().add(kick), construct.spin().add(fast > WHIRL ? whirl.scale(WHIRL / fast) : whirl));
		blame(player, construct);
		player.getCooldowns().addCooldown(player.getMainHandItem(), REST);
		play(player, SoundEvents.WIND_CHARGE_BURST.value(), 1.4f);
		Vec3 place = construct.frame().out(at.x, at.y, at.z);
		level.sendParticles(ParticleTypes.GUST, place.x, place.y, place.z, 1, 0, 0, 0, 0);
	}

	private void pin(ServerPlayer player, ServerConstruct construct, Vec3 at) throws AssemblyException {
		allow(player, construct, at);
		boolean pinned = construct.grip != null || !construct.pinned;
		constructs.pin(construct, pinned);
		play(player, pinned ? SoundEvents.LODESTONE_PLACE : SoundEvents.LODESTONE_BREAK, 1.3f);
		player.displayClientMessage(Component.translatable(pinned ? "construct.dragonfly.pinned" : "construct.dragonfly.unpinned"), true);
	}

	private void play(ServerPlayer player, SoundEvent sound, float pitch) {
		level.playSound(null, player.getX(), player.getEyeY(), player.getZ(), sound, SoundSource.PLAYERS, 0.8f, pitch);
	}

	/** Раз в тик, когда конструкции уже встали на новые места. */
	void tick() {
		thrown.values().removeIf(last -> last.until < level.getGameTime());
		for (Grip grip : List.copyOf(grips.values())) {
			try {
				if (grip.holds()) {
					grip.pull();
				} else {
					release(grip.construct);
				}
			} catch (AssemblyException torn) {
				release(grip.construct);
				grip.player.displayClientMessage(torn.reason(), true);
			}
		}
	}

	/** От неё отломился кусок. Если рука была на нём, дальше игрок несёт его, а остальное падает. */
	void part(ServerConstruct whole, ServerConstruct piece) {
		Throw last = thrown.get(whole);
		if (last != null) {
			thrown.put(piece, last);
		}
		Grip grip = whole.grip;
		if (grip != null && !level.getBlockState(piece.zero.offset(BlockPos.containing(grip.at))).isAir()) {
			release(whole);
			hold(grip.onto(piece));
		}
	}

	/** Что о её хватке знать игрокам. */
	static GripPayload message(ServerConstruct construct, boolean refused) {
		Grip grip = construct.grip;
		return new GripPayload(construct.id, grip == null ? GripPayload.NOBODY : grip.player.getId(), grip == null ? Vec3.ZERO : grip.at, (float) construct.weight(), construct.pinned, refused);
	}
}
