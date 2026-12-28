package dev.dragonfly.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.dragonfly.DragonFly;
import dev.dragonfly.client.mixin.GameRendererAccessor;
import dev.dragonfly.client.render.Beam;
import dev.dragonfly.client.render.GlueFilm;
import dev.dragonfly.construct.Grips;
import dev.dragonfly.construct.Patch;
import dev.dragonfly.construct.Placement;
import dev.dragonfly.content.Contents;
import dev.dragonfly.content.GravityGunItem;
import dev.dragonfly.entity.Ride;
import dev.dragonfly.net.GripPayload;
import dev.dragonfly.net.GunPayload;
import dev.dragonfly.yard.Yard;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.state.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

/**
 * Грави-пушка глазами игрока: кнопки, луч, подпись и гул. Решает всё сервер, но луч игрок видит сразу, не дожидаясь его согласия: при
 * плохой связи он иначе щёлкал бы второй раз и тем отпускал бы то, что взял.
 */
public final class GunView {
	private static final GunView INSTANCE = new GunView();
	/** Под этой надписью стоят все наши клавиши. */
	static final KeyMapping.Category KEYS = KeyMapping.Category.register(DragonFly.id("main"));
	/** Пока она нажата, мышь крутит ношу, а не голову. */
	public static final KeyMapping TURN = new KeyMapping(GravityGunItem.TURN, InputConstants.KEY_R, KEYS);

	/** Во столько раз дальше или ближе за щелчок колеса, а крадучись — во столько. */
	private static final double STEP = 1.12, FINE = 1.02;
	/** На столько мышь поворачивает ношу — вдвое сильнее, чем голову, — а щелчок колеса её кренит, радиан. */
	private static final double SPIN = Math.toRadians(0.3), TILT = Math.toRadians(15);
	/** Дольше стольких тиков кнопку уже не щёлкают, а держат: отпустят её — отпустят и ношу. */
	private static final int HOLD = 8;
	/** Клавишу поворота нажали коротко, если не дольше стольких тиков. */
	private static final int TAP = 5;
	/** Столько тиков ждать, согласится ли сервер. */
	private static final int PATIENCE = 100;
	/** Столько тиков после того, как ношу отобрали, рука ещё может найтись на отломившемся куске. */
	private static final int SOON = 10;
	/** Взгляд, прошедший от середины конструкции не дальше этого угла, её тоже цепляет: 1,5°. Мелкую издалека иначе не поймать. */
	private static final double NEAR = Math.cos(Math.toRadians(1.5));
	/** На столько внутрь блока сдвинута точка, за которую берут: по ней сервер узнаёт, чей это блок. */
	private static final double DEEP = 1 / 64.0;
	/** Ноша отстала от велённого поворота сильнее — игрок видит, как она встанет: 12°. */
	private static final double ASTRAY = Math.toRadians(12);
	private static final int AMETHYST = 0xD8B4FF, PINNED = 0x9CC4FF;

	/**
	 * Блок под прицелом.
	 *
	 * @param at     за какую точку его возьмут, от нуля конструкции
	 * @param far    как далеко она от глаз
	 * @param aboard на этой конструкции стоит сам игрок: щелчок сначала достаётся её сундукам и рычагам
	 */
	private record Aim(ClientConstruct ship, BlockPos cell, Vec3 at, double far, boolean aboard) {
	}

	/** Чья-то хватка, какой её отсюда видно. */
	static final class Hold {
		final ClientConstruct ship;
		final Player player;
		private final Vec3 at;
		/** Когда взял, в тиках. */
		private final double since;
		/** Насколько ноша отстала от взгляда: 0 — висит на нём, 1 — луч натянут до предела. */
		double strain;
		boolean over;

		private Hold(ClientConstruct ship, Player player, Vec3 at, double since) {
			this.ship = ship;
			this.player = player;
			this.at = at;
			this.since = since;
		}
	}

	private @Nullable ClientLevel level;
	private int ticks;
	/** С пушкой ли игрок в главной руке. */
	private boolean armed;
	private @Nullable Aim aim;

	/** Что он несёт — а пока {@link #agreed сервер не согласился}, лишь надеется нести. */
	private @Nullable ClientConstruct held;
	private boolean agreed;
	/** За какую точку, от нуля ноши, и как далеко её держит. */
	private Vec3 at = Vec3.ZERO;
	private double reach;
	/**
	 * Палуба, на которой он стоит, и как ноша повёрнута от её поворота; на земле — от осей мира. Корабль качнётся — качнётся и она. А если
	 * он несёт саму эту палубу, отсчитывать приходится от мира.
	 */
	private @Nullable ClientConstruct deck;
	private final Quaterniond turn = new Quaterniond();
	/** Велел ли он с прошлого тика что-нибудь новое. */
	private boolean changed;
	/** Когда взял и когда ношу отобрал сервер, в тиках. */
	private int since, torn = -SOON;

	/** Кнопку ещё не отпустили; наш ли это щелчок или достался игре. */
	private boolean pressed, ours;
	/** Сколько тиков нажата клавиша поворота и крутил ли он ношу. */
	private int turning;
	private boolean turned;
	/** Досталась ли она одной пушке. */
	private boolean seized;

	private Map<ClientConstruct, Hold> holds = Map.of();

	private GunView() {
	}

	public static GunView get() {
		return INSTANCE;
	}

	/** Что он несёт; {@code null} — ничего. */
	public @Nullable ClientConstruct held() {
		return held;
	}

	void tick(Minecraft client) {
		LocalPlayer player = client.player;
		if (client.level != level) {
			level = client.level;
			held = null;
			aim = null;
			holds.values().forEach(hold -> hold.over = true);
			holds = Map.of();
		}
		if (level == null || player == null) {
			return;
		}
		ticks++;
		changed |= from(Ride.host(player) instanceof ClientConstruct ship && ship != held ? ship : null);
		armed = player.getMainHandItem().is(Contents.GRAVITY_GUN) && player.mayBuild() && !player.isSpectator() && player.isAlive();
		if (pressed && !client.options.keyUse.isDown()) {
			pressed = false;
			if (ours && held != null && ticks - since > HOLD) {
				drop();
			}
		}
		ClientConstructs constructs = ClientConstructs.of(level);
		if (held != null && (!armed || constructs.get(held.id) != held || !agreed && ticks - since > PATIENCE)) {
			drop();
		}
		listen();
		if (held != null && changed) {
			send(GunPayload.Act.LEAD);
		}
		changed = false;
		watch(client, constructs, player);
		if (armed) {
			speak(player);
		}
	}

	private static void send(GunPayload what) {
		ClientPlayNetworking.send(what);
	}

	/** О том, что в руке. */
	private void send(GunPayload.Act act) {
		send(GunPayload.held(act, (float) reach, deck(), new Quaternionf(turn)));
	}

	private long deck() {
		return deck == null ? 0 : deck.id;
	}

	/** Перешёл с палубы на землю или обратно: ноша при этом стоит, как стояла. */
	private boolean from(@Nullable ClientConstruct under) {
		if (under == deck) {
			return false;
		}
		Quaterniond stood = stance();
		deck = under;
		stance(stood);
		return true;
	}

	/** Едет ли он сам на том, что несёт. */
	private boolean rides(LocalPlayer player) {
		return held != null && Ride.host(player) == held;
	}

	/** Как ноше стоять в мире. */
	private Quaterniond stance() {
		return deck == null ? new Quaterniond(turn) : deck.frame().turn().mul(turn, new Quaterniond());
	}

	private void stance(Quaterniondc world) {
		turn.set(world).normalize();
		if (deck != null) {
			turn.premul(deck.frame().turn().conjugate(new Quaterniond()));
		}
	}

	// рука

	private void take(Aim what) {
		held = what.ship;
		at = what.at;
		reach = Mth.clamp(what.far, Grips.nearest(what.aboard), Grips.FARTHEST);
		if (deck == held) {
			from(null);
		}
		stance(held.frame().turn());
		agreed = false;
		since = ticks;
		send(new GunPayload(GunPayload.Act.TAKE, held.id, at, (float) reach, deck(), new Quaternionf(turn)));
	}

	private void drop() {
		send(GunPayload.Act.DROP);
		held = null;
	}

	/** Сервер рассказал, кто держит эту конструкцию. */
	void heard(ClientConstruct ship, GripPayload what) {
		LocalPlayer player = Minecraft.getInstance().player;
		boolean mine = player != null && what.holder() == player.getId();
		if (ship == held) {
			if (mine) {
				agreed = true;
			} else if (what.refused()) {
				held = null;
			} else if (agreed) {
				// весть, что её никто не держит, до согласия сервера бывает и о прошлой хватке
				held = null;
				torn = ticks;
			}
		} else if (mine && (held != null ? agreed : ticks - torn <= SOON)) {
			// рука осталась на куске, который только что отломился: держит он его там же и так же
			held = ship;
			at = what.at();
			agreed = true;
		}
	}

	// кнопки

	/** Правая: взять или отпустить. {@code true} — игре об этом щелчке знать не надо. */
	public boolean use(Minecraft client) {
		LocalPlayer player = client.player;
		if (!armed || player == null || player.isHandsBusy() || client.gameMode == null || client.gameMode.isDestroying()) {
			return false;
		}
		if (!pressed) {
			pressed = true;
			ours = held != null || aim != null && !aim.aboard && !entity(client);
			if (held != null) {
				drop();
			} else if (ours && there(aim)) {
				take(aim);
			}
		}
		return ours;
	}

	/** Игра не нашла щелчку дела: пришёлся он по кораблю под ногами, но не по сундуку и не по рычагу. Тогда поднимется сам корабль. */
	InteractionResult wonder(Player player, InteractionHand hand) {
		if (player != Minecraft.getInstance().player || hand != InteractionHand.MAIN_HAND || !armed || !pressed || ours || held != null || aim == null || !aim.aboard || !there(aim)) {
			return InteractionResult.PASS;
		}
		ours = true;
		take(aim);
		return InteractionResult.CONSUME;
	}

	/** Левая: бросить, а без ноши — толкнуть. Блоки пушкой не ломают. */
	boolean hit(Minecraft client, LocalPlayer player, int clicks) {
		if (!armed || held == null && entity(client)) {
			return false;
		}
		if (clicks != 0 && !player.getCooldowns().isOnCooldown(player.getMainHandItem())) {
			if (held != null) {
				send(GunPayload.Act.THROW);
				held = null;
				client.gameRenderer.itemInHandRenderer.itemUsed(InteractionHand.MAIN_HAND);
			} else if (aim != null && there(aim)) {
				send(GunPayload.aimed(GunPayload.Act.PUSH, aim.ship.id, aim.at));
				if (!aim.ship.pinned()) {
					client.gameRenderer.itemInHandRenderer.itemUsed(InteractionHand.MAIN_HAND);
				}
			}
		}
		return true;
	}

	/** Средняя: закрепить ношу или то, что под прицелом, — или отпустить закреплённое. {@code true} — игре знать не надо. */
	public boolean pin() {
		if (!armed || held == null && (aim == null || !there(aim))) {
			return false;
		}
		// ношу отберёт сервер, когда закрепит: если он откажет, она останется в руке
		if (held != null) {
			send(GunPayload.Act.PIN);
		} else {
			send(GunPayload.aimed(GunPayload.Act.PIN, aim.ship.id, aim.at));
		}
		return true;
	}

	/** Колесо: дальше и ближе, а с клавишей поворота — крен вокруг взгляда. {@code true} — слот не меняется. */
	public boolean wheel(double by) {
		LocalPlayer player = Minecraft.getInstance().player;
		if (!armed || held == null || player == null) {
			return false;
		}
		if (TURN.isDown()) {
			turn(player.getLookAngle(), Math.signum(by) * TILT);
		} else {
			reach = Mth.clamp(reach * Math.pow(player.isShiftKeyDown() ? FINE : STEP, by), Grips.nearest(rides(player)), Grips.FARTHEST);
		}
		changed = true;
		return true;
	}

	/** Мышь, пока нажата клавиша поворота: ближняя к игроку сторона ноши идёт туда же, куда рука. {@code true} — голова стоит. */
	public boolean spin(LocalPlayer player, double x, double y) {
		if (!armed || held == null || !TURN.isDown()) {
			return false;
		}
		double yaw = Math.toRadians(player.getYRot());
		turn(new Vec3(0, 1, 0), x * SPIN);
		turn(new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw)), y * SPIN);
		return true;
	}

	private void turn(Vec3 axis, double angle) {
		stance(stance().premul(new Quaterniond().rotationAxis(angle, axis.x, axis.y, axis.z)));
		turned = changed = true;
	}

	/**
	 * Клавишу нажали или держат дальше. {@code true} — другим о ней знать не надо: клавиша поворота, нажатая с ношей в луче, — только для пушки, и
	 * останется её, пока не отпустят. У Iris та же R перечитывает шейдеры, и от каждого поворота игра бы замирала.
	 */
	public boolean seizes(InputConstants.Key key) {
		if (!key.equals(KeyBindingHelper.getBoundKeyOf(TURN))) {
			return false;
		}
		seized = held != null || seized && TURN.isDown();
		return seized;
	}

	/** Клавиша поворота, нажатая коротко: наклонённую ношу выравнивает по блокам того, на чём он стоит, а ровную поворачивает на четверть. */
	private void listen() {
		boolean tapped = false;
		while (TURN.consumeClick()) {
			tapped = true;
		}
		if (tapped && turning == 0) {
			turning = 1;
			turned = false;
		}
		if (TURN.isDown()) {
			turning++;
			return;
		}
		if (turning > 0 && turning <= TAP && !turned && held != null) {
			Quaterniond square = Placement.square(turn);
			turn.set(apart(turn, square) < 0.01 ? square.rotateLocalY(-Math.PI / 2) : square);
			changed = true;
		}
		turning = 0;
	}

	private static double apart(Quaterniond a, Quaterniond b) {
		return 2 * Math.acos(Math.min(1, Math.abs(a.dot(b))));
	}

	// прицел

	/** Под прицелом существо, до которого он дотянется: с ним игрок имеет дело, а не с кораблём за ним. */
	private static boolean entity(Minecraft client) {
		return client.hitResult != null && client.hitResult.getType() == HitResult.Type.ENTITY;
	}

	/** Не пропала ли она с тех пор, как нарисовали кадр. */
	private boolean there(Aim aim) {
		return level != null && ClientConstructs.of(level).get(aim.ship.id) == aim.ship;
	}

	private static @Nullable Aim aim(ClientLevel here, LocalPlayer player, float part) {
		ClientConstructs constructs = ClientConstructs.of(here);
		if (constructs.isEmpty()) {
			return null;
		}
		Vec3 eyes = player.getEyePosition(part), look = player.getViewVector(part), end = eyes.add(look.scale(Grips.FARTHEST));
		// сначала сквозь траву, а если там ничего — за что угодно, хоть за факел
		Aim met = meet(constructs, player, eyes, end, ClipContext.Block.COLLIDER);
		if (met == null) {
			met = meet(constructs, player, eyes, end, ClipContext.Block.OUTLINE);
		}
		if (met != null) {
			return met;
		}
		ClientConstruct close = null;
		double most = NEAR;
		for (ClientConstruct ship : constructs.all()) {
			Vec3 way = ship.bounds().getCenter().subtract(eyes);
			double near = way.dot(look) / way.length();
			if (near > most && way.lengthSqr() < Mth.square(Grips.FARTHEST) && Ride.host(player) != ship) {
				most = near;
				close = ship;
			}
		}
		met = close == null ? null : meet(constructs, player, eyes, close.bounds().getCenter(), ClipContext.Block.OUTLINE);
		return met != null && met.ship == close ? met : null;
	}

	private static @Nullable Aim meet(ClientConstructs constructs, LocalPlayer player, Vec3 from, Vec3 to, ClipContext.Block what) {
		BlockHitResult hit = constructs.level().clip(new ClipContext(from, to, what, ClipContext.Fluid.NONE, player));
		BlockPos cell = hit.getBlockPos();
		ClientConstruct ship = hit.getType() == HitResult.Type.MISS || !Yard.contains(cell) ? null : constructs.at(cell.getX(), cell.getZ());
		if (ship == null || !ship.whole()) {
			return null;
		}
		Vec3 met = hit.getLocation(), at = ship.frame().in(met.x, met.y, met.z);
		BlockPos own = cell.subtract(ship.zero);
		at = new Vec3(within(at.x, own.getX()), within(at.y, own.getY()), within(at.z, own.getZ()));
		return new Aim(ship, cell, at, met.distanceTo(from), Ride.host(player) == ship);
	}

	private static double within(double at, int cell) {
		return Mth.clamp(at, cell + DEEP, cell + 1 - DEEP);
	}

	// что видно и слышно

	/** Кто что держит: и он сам, и остальные. */
	private void watch(Minecraft client, ClientConstructs constructs, LocalPlayer player) {
		Map<ClientConstruct, Hold> now = new IdentityHashMap<>();
		for (ClientConstruct ship : constructs.all()) {
			GripPayload grip = ship.grip();
			boolean own = ship == held;
			// о своей руке он знает раньше сервера
			Player holder = own ? player : grip != null && grip.holder() != player.getId() && constructs.level().getEntity(grip.holder()) instanceof Player other ? other : null;
			if (holder != null) {
				Hold old = holds.get(ship);
				now.put(ship, old != null && old.player == holder ? old : new Hold(ship, holder, own ? at : grip.at(), own ? since - ticks + constructs.now() : constructs.now()));
			}
		}
		holds.forEach((ship, hold) -> hold.over = now.get(ship) != hold);
		holds = now;
		for (Hold hold : holds.values()) {
			hold.strain = strain(hold.player.getEyePosition(), hold.player.getLookAngle(), hold.ship.frame().out(hold.at.x, hold.at.y, hold.at.z));
			if ((int) Math.round(constructs.now() - hold.since) % Hum.EVERY == 0) {
				client.getSoundManager().play(new Hum(hold));
			}
		}
	}

	private static double strain(Vec3 eyes, Vec3 look, Vec3 load) {
		double aside = load.subtract(eyes).cross(look).length();
		return aside / (aside + 2);
	}

	private void speak(LocalPlayer player) {
		if (held != null && agreed && held.grip() != null) {
			double far = held.frame().out(at.x, at.y, at.z).distanceTo(player.getEyePosition());
			Caption.say(Component.translatable("item.dragonfly.gravity_gun.holds", weight(held.grip().weight()), String.format(Locale.ROOT, "%.1f", far)));
		} else if (held == null && aim != null && aim.ship.pinned()) {
			Caption.say(Component.translatable("construct.dragonfly.pinned"));
		}
	}

	private static Component weight(double kilograms) {
		return kilograms < 1000 ? Component.translatable("item.dragonfly.gravity_gun.kilograms", Math.round(kilograms))
				: Component.translatable("item.dragonfly.gravity_gun.tons", String.format(Locale.ROOT, kilograms < 1e5 ? "%.1f" : "%.0f", kilograms / 1000));
	}

	/** Конец основного прохода кадра. */
	void draw(Minecraft client, CameraRenderState camera) {
		LocalPlayer player = client.player;
		if (level == null || level != client.level || player == null) {
			return;
		}
		float part = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		// берут то, что подсвечено, поэтому и прицел ищется в кадре
		aim = armed && held == null ? aim(level, player, part) : null;
		if (armed && !client.options.hideGui) {
			GlueFilm.draw(coats(player, part), camera.pos);
		}
		if (!holds.isEmpty()) {
			double pixel = 2 * Math.tan(Math.toRadians(((GameRendererAccessor) client.gameRenderer).dragonfly$fov(client.gameRenderer.getMainCamera(), part, true)) / 2) / client.getWindow().getHeight();
			double now = ClientConstructs.of(level).now();
			Beam.draw(holds.values().stream().map(hold -> ray(client, hold, camera, part, now)).toList(), now, pixel);
		}
		Muzzle.forget();
	}

	private List<GlueFilm.Coat> coats(LocalPlayer player, float part) {
		List<GlueFilm.Coat> coats = new ArrayList<>();
		for (ClientConstruct ship : ClientConstructs.of(level).all()) {
			if (ship.pinned() && ship != held) {
				coats.add(new GlueFilm.Coat(all(ship), ship::toWorld, PINNED, 0.7f, false, false));
			}
		}
		if (held != null) {
			BlockPos cell = held.zero.offset(BlockPos.containing(at));
			coats.add(new GlueFilm.Coat(new Patch(cell, cell), held::toWorld, AMETHYST, 1.6f, false, true));
			Quaterniond stance = stance();
			if (turning > TAP || apart(stance, new Quaterniond(held.frame().turn())) > ASTRAY) {
				Vec3 goal = player.getEyePosition(part).add(player.getViewVector(part).scale(reach)), hand = Vec3.atLowerCornerOf(held.zero).add(at);
				UnaryOperator<Vec3> stands = spot -> {
					Vector3d arm = stance.transform(new Vector3d(spot.x - hand.x, spot.y - hand.y, spot.z - hand.z));
					return goal.add(arm.x, arm.y, arm.z);
				};
				coats.add(new GlueFilm.Coat(all(held), stands, AMETHYST, 0.6f, false, false));
			}
		} else if (aim != null) {
			coats.add(new GlueFilm.Coat(new Patch(aim.cell, aim.cell), aim.ship::toWorld, AMETHYST, 1.4f, false, false));
		}
		return coats;
	}

	/** Все её блоки разом. */
	private static Patch all(ClientConstruct ship) {
		AABB box = ship.box();
		return new Patch(ship.zero.offset(Mth.floor(box.minX), Mth.floor(box.minY), Mth.floor(box.minZ)), ship.zero.offset(Mth.ceil(box.maxX) - 1, Mth.ceil(box.maxY) - 1, Mth.ceil(box.maxZ) - 1));
	}

	private static Beam.Ray ray(Minecraft client, Hold hold, CameraRenderState camera, float part, double now) {
		Vec3 eyes = hold.player.getEyePosition(part), look = hold.player.getViewVector(part), load = hold.ship.frame().out(hold.at.x, hold.at.y, hold.at.z);
		Vec3 from = Muzzle.of(client, hold.player, camera, part), aim = eyes.add(look.scale(load.distanceTo(eyes)));
		return new Beam.Ray(from, aim.subtract(camera.pos), load.subtract(camera.pos), strain(eyes, look, load), now - hold.since);
	}
}
