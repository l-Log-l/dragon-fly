package dev.dragonfly.client.rope;

import dev.dragonfly.client.Caption;
import dev.dragonfly.client.rope.ClientRope.Curve;
import dev.dragonfly.construct.Rigging;
import dev.dragonfly.net.RopeTouchPayload;
import dev.dragonfly.net.RopeTouchPayload.Act;
import java.util.Locale;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.tag.convention.v2.ConventionalItemTags;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Руки и верёвка: которая под прицелом и что с ней делает кнопка. Верёвка — не блок и не существо, и сама игра её под прицелом не видит. */
public final class RopeHands {
	private static final RopeHands INSTANCE = new RopeHands();
	/** На столько блоков можно промахнуться у самых глаз и ещё на столько — с каждым блоком дальше. */
	private static final double WIDE = 0.09, WIDER = 0.012;
	/** Ближе этого к узлу берутся за сам узел. */
	private static final double KNOT = 0.4;
	/** Верёвка лежит на блоке, и блок под ней бывает к глазам чуть ближе того места, куда целятся. */
	private static final double UNDER = 0.2;
	/** Раз во столько тиков сервер узнаёт, что её всё ещё тянут. */
	private static final int AGAIN = 4;

	/**
	 * За что взялся бы игрок.
	 *
	 * @param knot за узел ли
	 */
	private record Aim(ClientRope rope, Vec3 at, boolean knot) {
	}

	private @Nullable Aim aim;
	/** Кнопки ещё не отпустили и щелчок был по верёвке. */
	private boolean pressed, ours, cutting;
	/** Которую тянут и сколько тиков назад об этом сказали серверу. */
	private @Nullable ClientRope pulls;
	private int since;

	private RopeHands() {
	}

	public static RopeHands get() {
		return INSTANCE;
	}

	@Nullable ClientRope aimed() {
		return pulls != null ? pulls : aim == null ? null : aim.rope;
	}

	public void tick(Minecraft client) {
		LocalPlayer player = client.player;
		if (!client.options.keyUse.isDown()) {
			pressed = ours = false;
			pulls = null;
		}
		cutting &= client.options.keyAttack.isDown();
		aim = player == null || client.level == null || client.screen != null ? null : aim(client, player);
		if (pulls != null) {
			pull(player);
		} else if (aim != null) {
			hint(player, aim);
		}
	}

	private void hint(LocalPlayer player, Aim aim) {
		ItemStack tool = player.getMainHandItem();
		if (tool.isEmpty()) {
			Caption.say(aim.knot ? Component.translatable("item.dragonfly.rope.take", Component.keybind("key.use"))
					: Component.translatable("item.dragonfly.rope.haul", Component.keybind("key.use"), Component.keybind("key.sneak")));
		} else {
			Caption.say(Component.translatable("item.dragonfly.rope.snip", Component.keybind(tool.is(ConventionalItemTags.SHEAR_TOOLS) ? "key.use" : "key.attack")));
		}
	}

	/** Верёвка, на которую он смотрит, если руками или тем, что в руке, с ней можно что-то сделать. */
	private @Nullable Aim aim(Minecraft client, LocalPlayer player) {
		ItemStack tool = player.getMainHandItem();
		if (player.isSpectator() || !player.mayBuild() || !tool.isEmpty() && !Rigging.cuts(tool)) {
			return null;
		}
		Vec3 eye = player.getEyePosition(), way = player.getViewVector(1);
		double most = player.blockInteractionRange();
		if (client.hitResult != null && client.hitResult.getType() != HitResult.Type.MISS) {
			most = Math.min(most, client.hitResult.getLocation().distanceTo(eye) + UNDER);
		}
		Aim best = null;
		double least = 1;
		for (ClientRope rope : ClientRopes.get().all()) {
			Curve curve = rope.curve;
			if (curve.size < 2 || rope.told().holder() != -1 || rope.told().fixed()) {
				continue;
			}
			AABB box = curve.box().inflate(WIDE + WIDER * most);
			if (!box.contains(eye) && box.clip(eye, eye.add(way.scale(most))).isEmpty()) {
				continue;
			}
			for (int i = 1; i < curve.size; i++) {
				Vec3 on = nearest(eye, way, most, curve.at(i - 1), curve.at(i));
				double far = Math.max(on.subtract(eye).dot(way), 0), off = on.distanceTo(eye.add(way.scale(far))) / (WIDE + WIDER * far);
				if (off < least && far <= most) {
					least = off;
					best = new Aim(rope, on, knot(rope, on));
				}
			}
		}
		return best;
	}

	private static boolean knot(ClientRope rope, Vec3 at) {
		Curve curve = rope.curve;
		return rope.tied(0) && curve.at(0).distanceTo(at) <= KNOT || rope.tied(1) && curve.at(curve.size - 1).distanceTo(at) <= KNOT;
	}

	/** Место на отрезке, ближайшее к лучу из глаз. */
	private static Vec3 nearest(Vec3 eye, Vec3 way, double most, Vec3 from, Vec3 to) {
		Vec3 on = to.subtract(from), back = from.subtract(eye);
		double size = on.lengthSqr(), slant = on.dot(way), ahead = back.dot(way), along = back.dot(on), wide = size - slant * slant;
		double part = wide < 1e-9 ? 0 : Math.clamp((slant * ahead - along) / wide, 0, 1);
		// луч кончается там, куда дотягивается рука
		double far = Math.clamp(ahead + part * slant, 0, most);
		return from.lerp(to, size < 1e-9 ? 0 : Math.clamp((far * slant - along) / size, 0, 1));
	}

	/** Пока кнопку держат, верёвку тянут — даже если прицел с неё ушёл: она ведь едет. */
	private void pull(LocalPlayer player) {
		Vec3 at = nearest(player, pulls);
		if (at == null || !player.getMainHandItem().isEmpty() || at.distanceTo(player.getEyePosition()) > player.blockInteractionRange() + 0.5) {
			pulls = null;
			return;
		}
		Caption.say(Component.translatable("item.dragonfly.rope.length", String.format(Locale.ROOT, "%.1f", pulls.length())));
		if (++since >= AGAIN) {
			haul(player, at);
		}
	}

	private void haul(LocalPlayer player, Vec3 at) {
		since = 0;
		send(player, player.isShiftKeyDown() ? Act.SLACK : Act.HAUL, pulls, at);
	}

	/** Где эта верёвка ближе всего к прицелу; {@code null} — её не видно. */
	private static @Nullable Vec3 nearest(LocalPlayer player, ClientRope rope) {
		Vec3 eye = player.getEyePosition(), way = player.getViewVector(1), best = null;
		double least = Double.MAX_VALUE;
		for (int i = 1; i < rope.curve.size; i++) {
			Vec3 on = nearest(eye, way, player.blockInteractionRange(), rope.curve.at(i - 1), rope.curve.at(i));
			double off = on.distanceToSqr(eye.add(way.scale(Math.max(on.subtract(eye).dot(way), 0))));
			if (off < least) {
				least = off;
				best = on;
			}
		}
		return best;
	}

	private static void send(LocalPlayer player, Act act, ClientRope rope, Vec3 at) {
		if (ClientPlayNetworking.canSend(RopeTouchPayload.TYPE)) {
			ClientPlayNetworking.send(new RopeTouchPayload(act, rope.told().thread(), at));
			player.swing(InteractionHand.MAIN_HAND);
		}
	}

	/** Правая кнопка. {@code true} — игре об этом щелчке знать не надо. */
	public boolean use(Minecraft client) {
		LocalPlayer player = client.player;
		if (player == null || client.level == null || player.isHandsBusy() || client.gameMode == null || client.gameMode.isDestroying()) {
			return false;
		}
		if (pressed) {
			return ours;
		}
		pressed = true;
		aim = aim(client, player);
		ItemStack tool = player.getMainHandItem();
		if (aim == null || !tool.isEmpty() && !tool.is(ConventionalItemTags.SHEAR_TOOLS)) {
			return false;
		}
		ours = true;
		if (!tool.isEmpty()) {
			send(player, Act.CUT, aim.rope, aim.at);
		} else if (aim.knot) {
			send(player, Act.TAKE, aim.rope, aim.at);
		} else {
			pulls = aim.rope;
			haul(player, aim.at);
		}
		return true;
	}

	/** Левая кнопка: мечом и топором верёвку рубят. */
	public boolean hit(Minecraft client, LocalPlayer player, int clicks) {
		if (clicks != 0 && !cutting) {
			aim = aim(client, player);
			if (aim != null && !player.getMainHandItem().isEmpty()) {
				cutting = true;
				send(player, Act.CUT, aim.rope, aim.at);
			}
		}
		return cutting;
	}
}
