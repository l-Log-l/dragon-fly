package dev.dragonfly.cookbook;

import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.serialization.Codec;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.ConstructEvents;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;

/** Рецепт: дом, который найдётся, даже если уплыл. {@code /cookbook home set} — запомнить место под ногами, {@code /cookbook home} — вернуться. */
public final class Homes extends SavedData {
	private static final SimpleCommandExceptionType NONE = new SimpleCommandExceptionType(Component.translatable("cookbook.dragonfly_cookbook.home.none"));
	private static final SavedDataType<Homes> TYPE = new SavedDataType<>("dragonfly_cookbook_homes", () -> new Homes(Map.of()),
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, BlockPos.CODEC).xmap(Homes::new, homes -> homes.floors), null);

	/** У каждого — блок пола, на котором он стоял. */
	private final Map<UUID, BlockPos> floors;

	private Homes(Map<UUID, BlockPos> floors) {
		this.floors = new HashMap<>(floors);
	}

	public static Homes of(ServerLevel level) {
		return level.getDataStorage().computeIfAbsent(TYPE);
	}

	//region homes
	/** Запоминает блок у него под ногами. */
	public void set(ServerPlayer player) {
		Vec3 floor = player.position().subtract(0, 0.5, 0);
		Construct ship = Construct.under(player);
		// у блока корабля адрес — во дворе, и он не меняется, куда бы корабль ни плыл
		floors.put(player.getUUID(), BlockPos.containing(ship == null ? floor : ship.toYard(floor)));
		setDirty();
	}

	/** Возвращает его туда. {@code false} — некуда. */
	public boolean go(ServerPlayer player) {
		BlockPos floor = floors.get(player.getUUID());
		if (floor == null) {
			return false;
		}
		// корабль мог уйти далеко и лечь на диск: fetch поднимет его и дождётся
		if (Construct.fetch(player.level(), floor) == null && Construct.aboard(floor)) {
			return false;
		}
		Vec3 feet = Construct.toWorld(player.level(), Vec3.atBottomCenterOf(floor.above()));
		player.teleportTo(feet.x, feet.y, feet.z);
		return true;
	}

	public static void register() {
		// корабль собрали, посадили, от него отвалился кусок — у переехавших блоков новые адреса
		ConstructEvents.RELOCATED.register((level, moved) -> {
			Homes homes = of(level);
			homes.floors.replaceAll((who, floor) -> moved.apply(floor));
			homes.setDirty();
		});
		//endregion
		CommandRegistrationCallback.EVENT.register((dispatcher, access, side) -> dispatcher.register(Commands.literal("cookbook").then(Commands.literal("home")
				.executes(c -> {
					ServerPlayer player = c.getSource().getPlayerOrException();
					if (!of(player.level()).go(player)) {
						throw NONE.create();
					}
					return 1;
				})
				.then(Commands.literal("set").executes(c -> {
					ServerPlayer player = c.getSource().getPlayerOrException();
					of(player.level()).set(player);
					c.getSource().sendSuccess(() -> Component.translatable("cookbook.dragonfly_cookbook.home.set"), false);
					return 1;
				})))));
	}
}
