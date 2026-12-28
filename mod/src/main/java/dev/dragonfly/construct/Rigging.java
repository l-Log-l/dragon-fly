package dev.dragonfly.construct;

import dev.dragonfly.api.physics.Loss;
import dev.dragonfly.content.Contents;
import dev.dragonfly.net.RopeTouchPayload;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalItemTags;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Такелаж измерения: у кого из игроков конец верёвки в руке, что с верёвками делают руками, какие из них горят.
 *
 * <p>Пока конец в руке, это обычная верёвка движка, и ложится она так, как с ней прошли: обошли столб — она вокруг столба. Завязали и второй
 * конец — нить осталась та же.
 */
public final class Rigging {
	/** Столько блоков верёвки в мотке. */
	public static final float COIL = 64;
	/** Запас сверх мотка: пока конец в руке, верёвка никого не должна тянуть. */
	private static final float ROOM = 8;
	/** Прочность, Н: такой груз, тонн двести, держит пеньковый канат в восьмую долю метра толщиной. */
	private static final float STRENGTH = 2e6f;
	/** С такого остатка игроку говорят, сколько её ещё есть, блоков. */
	private static final int SCARCE = 16;
	/** Завязанная верёвка чуть длиннее пути: во столько раз и ещё на столько блоков. */
	private static final double SLACK = 1.02, SPARE = 0.1;
	/** Руками её тянут с такой скоростью, блоков в секунду, и с такой силой, Н: тонны четыре. Каменный блок поднять можно, железный — нет. */
	private static final float PACE = 1.25f, HANDS = 40_000;
	/** Кнопка, которую держат, щёлкает раз в четыре тика; столько тиков руки тянут после щелчка. */
	private static final int GRIP = 6;
	/** Раз во сколько тиков смотреть, не горит ли верёвка, и на который раз она перегорает. */
	private static final int SNIFF = 10, BURNS = 5;
	/** Насколько дальше обычного достают до верёвки: как она висит, сервер знает лишь примерно, а корабль ещё и летит. */
	private static final double REACH = 1.5, LATE = 0.3;

	private final ServerLevel level;
	private final Links links;
	private final Strands strands;
	private final Map<ServerPlayer, HeldRope> held = new Reference2ObjectOpenHashMap<>();
	/** Сколько осмотров подряд верёвка в огне. */
	private final Reference2IntOpenHashMap<ServerRope> burning = new Reference2IntOpenHashMap<>();

	Rigging(ServerLevel level, ServerConstructs constructs, Links links) {
		this.level = level;
		this.links = links;
		strands = new Strands(level, constructs);
	}

	/** Сколько верёвки выдать, чтобы на таком пути она чуть провисла. */
	static double loose(double path) {
		return path * SLACK + SPARE;
	}

	/** У него ли конец верёвки. */
	public boolean holds(ServerPlayer player) {
		return held.containsKey(player);
	}

	// вязать

	/** Щёлкнули мотком по блоку: завязали один конец, потом другой — или, если блок тот же самый, всё смотали. */
	public void press(ServerPlayer player, BlockHitResult hit, ItemStack coil) {
		BlockPos cell = hit.getBlockPos();
		Knot knot = Knot.click(level, hit);
		HeldRope rope = held.get(player);
		if (rope != null && rope.tied().cell().equals(cell)) {
			wind(player);
		} else if (knot == null) {
			say(player, "nothing");
		} else if (!level.mayInteract(player, cell)) {
			say(player, "forbidden");
		} else if (rope == null) {
			rope = new HeldRope(Cord.spin(), player, 1, knot, COIL + ROOM, STRENGTH, List.of());
			held.put(player, rope);
			links.add(rope, true);
			sound(knot.at(), SoundEvents.LEAD_TIED);
		} else if (rope.span(links.world(knot.at())) > COIL) {
			say(player, "short", (int) COIL);
		} else {
			tie(rope, knot, coil);
		}
	}

	private void tie(HeldRope rope, Knot knot, ItemStack coil) {
		held.remove(rope.holder);
		float rest = (float) loose(rope.span(links.world(knot.at())));
		Knot from = rope.hand == 0 ? knot : rope.tied(), to = rope.hand == 0 ? rope.tied() : knot;
		ServerRope tied = new ServerRope(UUID.randomUUID(), rope.thread, from.anchor(), to.anchor(), from.kind(), to.kind(), rest, rope.strength, rope.kinks,
				coil.copyWithCount(1), false);
		links.swap(rope, tied);
		tied.hook(rope.hand, knot);
		tied.pay(rest);
		coil.consume(1, rope.holder);
		sound(knot.at(), SoundEvents.LEAD_TIED);
	}

	/** Сматывает верёвку, конец которой у него в руке. {@code false} — в руке ничего нет. */
	public boolean wind(ServerPlayer player) {
		HeldRope rope = held.remove(player);
		if (rope == null) {
			return false;
		}
		sound(rope.tied().at(), SoundEvents.LEAD_UNTIED);
		links.lose(rope, Loss.REMOVED);
		return true;
	}

	// трогать

	/** Игрок что-то сделал с верёвкой под прицелом. Прислать он может что угодно, поэтому верить можно только проверенному. */
	public void touch(ServerPlayer player, RopeTouchPayload what) {
		ServerRope rope = links.ropes().stream().filter(one -> one.thread == what.thread()).findFirst().orElse(null);
		if (rope == null || rope.fixed || player.isSpectator() || !player.isAlive() || !player.mayBuild() || !reaches(player, rope, what.at())) {
			return;
		}
		ItemStack tool = player.getMainHandItem();
		switch (what.act()) {
			case TAKE -> {
				if (tool.isEmpty() || tool.is(Contents.ROPE)) {
					take(player, rope, what.at());
				}
			}
			case HAUL, SLACK -> {
				if (tool.isEmpty() && allowed(player, rope)) {
					rope.haul(what.act() == RopeTouchPayload.Act.HAUL ? PACE : -PACE, HANDS, COIL, level.getGameTime() + GRIP);
				}
			}
			case CUT -> {
				if (cuts(tool) && allowed(player, rope)) {
					tool.hurtAndBreak(1, player, EquipmentSlot.MAINHAND);
					sound(what.at(), SoundEvents.SHEARS_SNIP);
					rope.cut(what.at(), player.position().add(0, 0.25, 0));
				}
			}
		}
	}

	/** Режет ли это верёвку. */
	public static boolean cuts(ItemStack tool) {
		return tool.is(ConventionalItemTags.SHEAR_TOOLS) || tool.is(ItemTags.SWORDS) || tool.is(ItemTags.AXES);
	}

	/** Достаёт ли он до неё и проходит ли она вообще там, где он говорит. Натянутая идёт прямо, а провисшая — где угодно, куда хватает длины. */
	private boolean reaches(ServerPlayer player, ServerRope rope, Vec3 at) {
		double late = REACH;
		for (int end = 0; end < 2; end++) {
			ServerConstruct ship = links.on(rope.end(end).cell());
			late = Math.max(late, REACH + (ship == null ? 0 : ship.velocity().length() * LATE));
		}
		// не число не пройдёт ни одной проверки
		if (!(player.getEyePosition().distanceTo(at) <= player.blockInteractionRange() + REACH)) {
			return false;
		}
		List<Vec3> path = rope.path();
		double spare = Math.max(rope.rest - Cord.length(path), 0);
		for (int i = 1; i < path.size(); i++) {
			Vec3 from = path.get(i - 1), to = path.get(i);
			if (at.distanceTo(from) + at.distanceTo(to) <= from.distanceTo(to) + spare + 2 * late) {
				return true;
			}
		}
		return false;
	}

	/** Вправе ли он трогать то, за что она держится. */
	private boolean allowed(ServerPlayer player, ServerRope rope) {
		for (int end = 0; end < 2; end++) {
			if (!rope.end(end).air() && !level.mayInteract(player, rope.end(end).cell())) {
				say(player, "forbidden");
				return false;
			}
		}
		return true;
	}

	/** Отвязывает ближний к этому месту конец и берёт его в руку. */
	private void take(ServerPlayer player, ServerRope rope, Vec3 at) {
		Vec3 first = links.world(rope.a.at()), last = links.world(rope.b.at());
		int end = first.distanceToSqr(at) <= last.distanceToSqr(at) ? 0 : 1;
		if (rope.end(end).air() || !allowed(player, rope)) {
			return;
		}
		if (held.containsKey(player)) {
			say(player, "busy");
			return;
		}
		sound(end == 0 ? first : last, SoundEvents.LEAD_UNTIED);
		if (!rope.drops().is(Contents.ROPE)) {
			// чужую в руке не удержать: её просто отвязали
			rope.untie(end);
			return;
		}
		HeldRope now = new HeldRope(rope.thread, player, end, rope.knot(1 - end), COIL + ROOM, rope.strength, rope.kinks);
		links.swap(rope, now);
		now.hook(end, now.knot(end));
		now.pay(COIL + ROOM);
		held.put(player, now);
		ItemStack coil = rope.drops().copy();
		if (!player.hasInfiniteMaterials() || !carries(player)) {
			if (player.getMainHandItem().isEmpty()) {
				player.setItemInHand(InteractionHand.MAIN_HAND, coil);
			} else {
				player.getInventory().placeItemBackInInventory(coil);
			}
		}
	}

	private static boolean carries(ServerPlayer player) {
		return player.getInventory().contains(stack -> stack.is(Contents.ROPE));
	}

	// тик

	/** Конец тика: концы идут за руками, руки устают, а огонь делает своё. */
	void tick() {
		for (HeldRope rope : List.copyOf(held.values())) {
			lead(rope);
		}
		boolean sniff = level.getGameTime() % SNIFF == 0;
		for (ServerRope rope : links.ropes()) {
			rope.ease(level.getGameTime());
			if (sniff && !rope.fixed) {
				burn(rope);
			}
		}
		if (sniff) {
			burning.keySet().removeIf(rope -> rope.gone);
		}
	}

	private void lead(HeldRope rope) {
		ServerPlayer player = rope.holder;
		if (rope.gone) {
			// блока, за который она была завязана, больше нет
			held.remove(player);
			say(player, "loose");
			return;
		}
		if (player.level() != level || player.isRemoved() || player.hasDisconnected() || !player.isAlive() || player.isSpectator() || !carries(player)) {
			held.remove(player);
			links.lose(rope, Loss.REMOVED);
			return;
		}
		rope.follow();
		int left = Mth.floor(COIL - rope.span());
		if (left < 0) {
			held.remove(player);
			links.lose(rope, Loss.BROKEN);
			say(player, "short", (int) COIL);
			sound(player.position(), SoundEvents.LEAD_UNTIED);
		} else if (left < SCARCE && left != rope.left) {
			say(player, "left", left);
		}
		rope.left = left;
	}

	private void burn(ServerRope rope) {
		List<Vec3> path = rope.handle == 0 ? List.of() : rope.path();
		Vec3 fire = fire(path);
		if (fire == null) {
			burning.removeInt(rope);
		} else if (burning.addTo(rope, 1) + 1 >= BURNS) {
			burning.removeInt(rope);
			// моток упадёт там, где огня нет
			boolean second = path.getLast().distanceToSqr(fire) > path.getFirst().distanceToSqr(fire);
			sound(fire, SoundEvents.FIRE_EXTINGUISH);
			rope.cut(fire, second ? path.getLast() : path.getFirst());
		}
	}

	/** Где на этом пути огонь или лава; {@code null} — нигде. */
	private @Nullable Vec3 fire(List<Vec3> path) {
		for (int i = 1; i < path.size(); i++) {
			Vec3 from = path.get(i - 1), to = path.get(i);
			int steps = Mth.ceil(from.distanceTo(to) * 2);
			for (int step = 0; step <= steps; step++) {
				Vec3 at = from.lerp(to, steps == 0 ? 0 : (double) step / steps);
				if (hot(BlockPos.containing(at))) {
					return at;
				}
				for (Construct ship : Constructs.of(level).about(at.x, at.y, at.z)) {
					if (hot(BlockPos.containing(ship.toYard(at)))) {
						return at;
					}
				}
			}
		}
		return null;
	}

	private boolean hot(BlockPos pos) {
		if (!level.isLoaded(pos)) {
			return false;
		}
		BlockState state = level.getBlockState(pos);
		return state.is(BlockTags.FIRE) || state.getFluidState().is(FluidTags.LAVA) || CampfireBlock.isLitCampfire(state);
	}

	// показ

	/** Конец тика, корабли уже показаны: рассказывает игрокам, что переменилось. */
	void tell() {
		strands.tell(links.cords());
	}

	/** Верёвки сейчас не станет. {@code at} — где она разошлась, в мире; {@code null} — её просто убрали. */
	void gone(Cord cord, @Nullable Vec3 at) {
		strands.gone(cord, at);
	}

	/** Игрок уходит из этого измерения: всё, что он здесь видел, он забудет. */
	void left(ServerPlayer player) {
		wind(player);
		strands.left(links.cords(), player);
	}

	private static void say(ServerPlayer player, String what, Object... parts) {
		player.displayClientMessage(Component.translatable("item.dragonfly.rope." + what, parts), true);
	}

	/** @param at в мире или во дворе */
	private void sound(Vec3 at, SoundEvent sound) {
		Vec3 world = Constructs.toWorld(level, at);
		level.playSound(null, world.x, world.y, world.z, sound, SoundSource.PLAYERS, 0.8f, 0.9f + level.random.nextFloat() * 0.2f);
	}
}
