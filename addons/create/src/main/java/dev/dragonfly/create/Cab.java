package dev.dragonfly.create;

import com.zurrtum.create.AllBlocks;
import com.zurrtum.create.content.contraptions.actors.trainControls.ControlsBlock;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.device.Device;
import dev.dragonfly.api.device.Devices;
import dev.dragonfly.api.device.Helm;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundPlayerAbilitiesPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Пульт машиниста на корабле — штурвал. Щёлкните по нему, и корабль слушается ваших клавиш: вперёд и назад, поворот, прыжок — вверх, бег — вниз. Присядете — отпустите.
 * Править можно и сидя.
 */
final class Cab {
	/** Дальше стольких блоков до пульта не дотянуться. */
	private static final double REACH = 4;
	private static final double SPEED = 20, CLIMB = 6, TURN = 30;
	private static final Identifier LEGS = Identifier.fromNamespaceAndPath("dragonfly_create", "controls");
	/** Кто за каким пультом. */
	private static final Map<GlobalPos, Cab> HELD = new HashMap<>();

	private final ServerPlayer pilot;
	private Input keys = Input.EMPTY;

	private Cab(ServerPlayer pilot) {
		this.pilot = pilot;
	}

	static void register() {
		UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
			BlockPos pos = hit.getBlockPos();
			if (player.isSpectator() || player.isSecondaryUseActive() || !level.getBlockState(pos).is(AllBlocks.TRAIN_CONTROLS) || Construct.at(level, pos) == null) {
				return InteractionResult.PASS;
			}
			if (player instanceof ServerPlayer pilot) {
				take(GlobalPos.of(level.dimension(), pos.immutable()), pilot);
			}
			return InteractionResult.SUCCESS;
		});
		ServerTickEvents.END_SERVER_TICK.register(Cab::tick);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> HELD.clear());
	}

	/** Что корабль слышит от этого пульта. Никто не держит — корабль сам по себе: винты крутят, как их крутят. */
	static @Nullable Device helm(ServerLevel level, BlockPos pos, BlockState state) {
		Cab cab = HELD.get(GlobalPos.of(level.dimension(), pos));
		// лицом пульт к машинисту, а смотрит он вперёд
		return cab == null ? null : Helm.facing(state.getValue(ControlsBlock.FACING).getOpposite()).keys(cab.keys, SPEED, CLIMB, TURN);
	}

	private static void take(GlobalPos where, ServerPlayer pilot) {
		HELD.entrySet().removeIf(held -> {
			boolean leaves = held.getValue().pilot == pilot || held.getKey().equals(where);
			if (leaves) {
				held.getValue().stand(false);
				doubt(pilot.level().getServer(), held.getKey());
			}
			return leaves;
		});
		Cab cab = new Cab(pilot);
		cab.stand(true);
		HELD.put(where, cab);
		doubt(pilot.level().getServer(), where);
	}

	private static void tick(MinecraftServer server) {
		HELD.entrySet().removeIf(held -> {
			Cab cab = held.getValue();
			Input now = cab.pilot.getLastClientInput();
			boolean leaves = now.shift() || !cab.reaches(server, held.getKey());
			if (leaves) {
				cab.stand(false);
			} else if (now.equals(cab.keys)) {
				return false;
			}
			cab.keys = now;
			doubt(server, held.getKey());
			return leaves;
		});
	}

	private static void doubt(MinecraftServer server, GlobalPos where) {
		ServerLevel level = server.getLevel(where.dimension());
		if (level != null) {
			Later.in(0, () -> Devices.changed(level, where.pos()));
		}
	}

	private boolean reaches(MinecraftServer server, GlobalPos where) {
		ServerLevel level = server.getLevel(where.dimension());
		if (pilot.isRemoved() || !pilot.isAlive() || pilot.level() != level || !level.isLoaded(where.pos()) || !level.getBlockState(where.pos()).is(AllBlocks.TRAIN_CONTROLS)
				|| Construct.at(level, where.pos()) == null) {
			return false;
		}
		return pilot.position().distanceTo(Construct.toWorld(level, Vec3.atCenterOf(where.pos()))) < REACH;
	}

	/** Кто за пультом, стоит на месте: клавиши теперь у корабля. На диск такая поправка не попадает. */
	private void stand(boolean still) {
		AttributeModifier legs = new AttributeModifier(LEGS, -1, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
		for (Holder<Attribute> attribute : List.of(Attributes.MOVEMENT_SPEED, Attributes.JUMP_STRENGTH)) {
			if (still) {
				pilot.getAttribute(attribute).addOrUpdateTransientModifier(legs);
			} else {
				pilot.getAttribute(attribute).removeModifier(LEGS);
			}
		}
		Abilities told = new Abilities();
		if (still) {
			pilot.getAbilities().flying = false;
		}
		told.apply(pilot.getAbilities().pack());
		if (still) {
			// кто идёт медленнее обычного, у того сужается обзор: пусть его игра думает, что обычное сейчас — стоять
			told.setWalkingSpeed(0);
			// а двойной прыжок в творческом режиме унёс бы его с палубы
			told.mayfly = false;
		}
		pilot.connection.send(new ClientboundPlayerAbilitiesPacket(told));
	}
}
