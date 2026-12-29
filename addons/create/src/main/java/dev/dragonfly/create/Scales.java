package dev.dragonfly.create;

import com.mojang.serialization.Codec;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.ConstructData;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Почему не летит. Очки инженера, глядя на винт корабля, говорят, сколько он тянет и сколько весит корабль. */
public final class Scales {
	private static final double FALL = 9.81;
	/** Вес корабля, кг: игроку его больше неоткуда узнать. */
	private static final ConstructData<Integer> WEIGHT = ConstructData.create(Identifier.fromNamespaceAndPath("dragonfly_create", "weight"), Codec.INT, 0).shown(ByteBufCodecs.VAR_INT);

	private Scales() {
	}

	static void register() {
		// поле должно быть и у игрока: заводит его сам класс
	}

	static void tick(Construct ship) {
		int now = (int) Math.round(ship.body().mass()), was = ship.get(WEIGHT);
		if (Math.abs(now - was) > was / 100) {
			ship.set(WEIGHT, now);
		}
	}

	/** @return сказано ли что-нибудь */
	public static boolean tell(Level level, @Nullable BlockPos pos, List<Component> lines) {
		Vec3 push = pos == null ? null : Blades.now(level, pos);
		if (push == null) {
			return false;
		}
		int weight = Construct.at(level, pos).get(WEIGHT);
		if (!lines.isEmpty()) {
			lines.add(Component.empty());
		}
		lines.add(Component.literal("    ").append(Component.translatable("goggles.dragonfly_create.ship")));
		String side = push.y > 1 ? "\u2191 " : push.y < -1 ? "\u2193 " : "";
		lines.add(line("goggles.dragonfly_create.thrust", side + tonnes(push.length() / FALL)));
		lines.add(line("goggles.dragonfly_create.weight", tonnes(weight)));
		return true;
	}

	private static Component line(String key, String value) {
		return Component.literal("     ").append(Component.translatable(key).withStyle(ChatFormatting.GRAY)).append(" ").append(Component.literal(value).withStyle(ChatFormatting.AQUA));
	}

	private static String tonnes(double kilograms) {
		return kilograms < 1000 ? Math.round(kilograms) + " kg" : String.format(java.util.Locale.ROOT, "%.1f t", kilograms / 1000);
	}
}
