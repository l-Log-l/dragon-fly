package dev.dragonfly.create;

import com.zurrtum.create.api.behaviour.movement.MovementBehaviour;
import com.zurrtum.create.content.contraptions.AbstractContraptionEntity;
import com.zurrtum.create.content.contraptions.Contraption;
import com.zurrtum.create.content.contraptions.ControlledContraptionEntity;
import com.zurrtum.create.content.contraptions.IControlContraption;
import com.zurrtum.create.content.contraptions.bearing.ClockworkBearingBlockEntity;
import com.zurrtum.create.content.contraptions.bearing.MechanicalBearingBlockEntity;
import com.zurrtum.create.content.contraptions.bearing.WindmillBearingBlockEntity;
import com.zurrtum.create.content.contraptions.behaviour.MovementContext;
import com.zurrtum.create.content.contraptions.elevator.ElevatorContraption;
import com.zurrtum.create.content.contraptions.gantry.GantryCarriageBlockEntity;
import com.zurrtum.create.content.contraptions.gantry.GantryContraption;
import com.zurrtum.create.content.contraptions.gantry.GantryContraptionEntity;
import com.zurrtum.create.content.contraptions.piston.LinearActuatorBlockEntity;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.ConstructEvents.Reason;
import dev.dragonfly.api.device.Ballast;
import dev.dragonfly.api.device.Devices;
import dev.dragonfly.create.mixin.world.ClockworkBearingAccessor;
import dev.dragonfly.create.mixin.world.ControlledContraptionAccessor;
import dev.dragonfly.create.mixin.world.MechanicalBearingAccessor;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Постройки Create — то, что крутится на подшипнике, ходит на поршне и висит на лебёдке. Для Create это существо, и на корабле оно живёт во дворе, у своего
 * подшипника: там все его расчёты верны, а в мир его, как и блоки, переносит основа. Здесь — то, чего ни игра, ни Create сами не сделают: оно переезжает
 * вместе с подшипником, складывается перед посадкой и держит под собой чанки.
 */
public final class Contraptions {
	/** Насколько дальше самой постройки держать чанки, блоков: в незагруженный Create её не пустит. */
	private static final int AHEAD = 8;
	/** Кто сейчас загружен. */
	private static final Map<Level, Set<AbstractContraptionEntity>> HERE = new HashMap<>();
	/** Чьи постройки сложили перед посадкой: где стоят подшипники. Сядет или передумает — заведём снова. */
	private static final Map<UUID, Set<BlockPos>> FOLDED = new HashMap<>();

	/** Что о весе каждой уже сказано. */
	private static final Map<AbstractContraptionEntity, Ballast> BURDENS = new IdentityHashMap<>();

	private Contraptions() {
	}

	static void register() {
		ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
			if (entity instanceof AbstractContraptionEntity one) {
				HERE.computeIfAbsent(level, any -> Collections.newSetFromMap(new IdentityHashMap<>())).add(one);
			}
		});
		ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
			if (entity instanceof AbstractContraptionEntity one) {
				HERE.getOrDefault(level, Set.of()).remove(one);
				BURDENS.remove(one);
				BlockPos hold = one.getContraption() == null ? null : hold(one);
				if (hold != null) {
					Later.in(1, () -> Devices.changed(level, hold));
				}
			}
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			HERE.clear();
			BURDENS.clear();
			FOLDED.clear();
		});
	}

	private static List<AbstractContraptionEntity> here(Level level) {
		return List.copyOf(HERE.getOrDefault(level, Set.of()));
	}

	/** Блок, без которого её нет: подшипник, поршень, лебёдка, а у крана — рейка под кареткой. */
	private static @Nullable BlockPos hold(AbstractContraptionEntity entity) {
		if (entity instanceof ControlledContraptionEntity one) {
			return ((ControlledContraptionAccessor) one).dragonfly$controller();
		}
		if (entity instanceof GantryContraptionEntity && entity.getContraption() instanceof GantryContraption crane) {
			return BlockPos.containing(entity.getAnchorVec().add(0.5, 0.5, 0.5)).relative(crane.getFacing().getOpposite());
		}
		return null;
	}

	/** Блоки переехали. Чей подшипник уехал, та едет с ним — той же самой, не прерываясь: и седоки на ней, и вещи в ней. */
	static void relocated(ServerLevel level, UnaryOperator<BlockPos> moved) {
		for (AbstractContraptionEntity entity : here(level)) {
			if (entity.isRemoved() || entity.getContraption() == null) {
				continue;
			}
			BlockPos hold = hold(entity);
			if (hold != null) {
				BlockPos to = moved.apply(hold);
				if (!to.equals(hold)) {
					shift(level, entity, to.subtract(hold), moved);
				} else {
					// сама на месте, а бур её мог грызть то, что уехало
					entity.getContraption().getActors().forEach(actor -> readdress(actor.right, moved));
				}
			}
		}
		for (Set<BlockPos> folded : FOLDED.values()) {
			for (BlockPos pos : List.copyOf(folded)) {
				BlockPos to = moved.apply(pos);
				if (!to.equals(pos)) {
					folded.remove(pos);
					folded.add(to);
				}
			}
		}
	}

	private static void shift(ServerLevel level, AbstractContraptionEntity entity, Vec3i by, UnaryOperator<BlockPos> moved) {
		Vec3 way = Vec3.atLowerCornerOf(by);
		Construct ship = Construct.at(level, BlockPos.containing(entity.position().add(way)));
		if (ship != null) {
			ship.cover(entity.getBoundingBox().move(way).inflate(AHEAD));
		}
		Contraption contraption = entity.getContraption();
		contraption.anchor = contraption.anchor.offset(by);
		if (contraption instanceof ElevatorContraption lift) {
			lift.maxContactY += by.getY();
			lift.minContactY += by.getY();
		}
		for (var actor : contraption.getActors()) {
			MovementContext context = actor.right;
			if (context != null) {
				MovementBehaviour behaviour = MovementBehaviour.REGISTRY.get(actor.left.state());
				if (behaviour != null && context.stall) {
					// начатый блок остался на прежнем месте: грызть его больше незачем
					behaviour.cancelStall(context);
				}
				if (context.position != null) {
					context.position = context.position.add(way);
				}
				readdress(context, moved);
			}
		}
		if (entity instanceof ControlledContraptionEntity one) {
			ControlledContraptionAccessor access = (ControlledContraptionAccessor) one;
			access.dragonfly$controller(access.dragonfly$controller().offset(by));
		}
		place(level, entity, entity.position().add(way));
		// постройка на постройке: часы с подшипником на стрелке
		for (Entity rider : entity.getPassengers()) {
			if (rider instanceof AbstractContraptionEntity one && one.getContraption() != null) {
				shift(level, one, by, moved);
			}
		}
		if (entity instanceof ControlledContraptionEntity one && level.getBlockEntity(hold(entity)) instanceof IControlContraption controller) {
			controller.attach(one);
		}
	}

	private static void place(ServerLevel level, AbstractContraptionEntity entity, Vec3 to) {
		entity.setPos(to.x, to.y, to.z);
		entity.setOldPosAndRot();
		// у игроков прежняя исчезнет, а на новом месте появится такая же
		level.getChunkSource().removeEntity(entity);
		if (level.getEntity(entity.getId()) == entity) {
			level.getChunkSource().addEntity(entity);
		}
	}

	/** Чужие места, которые помнит её бур, контакт или стыковочный узел. */
	private static void readdress(@Nullable MovementContext context, UnaryOperator<BlockPos> moved) {
		if (context != null) {
			CompoundTag data = context.data;
			for (String key : List.copyOf(data.keySet())) {
				if (Addresses.read(data, key) != null) {
					Addresses.place(data, key, moved);
				}
			}
		}
	}

	/** Корабль вот-вот сядет или рассыплется: пусть всё, что на нём движется, станет его блоками. */
	static void fold(Construct ship) {
		if (!(ship.level() instanceof ServerLevel level)) {
			return;
		}
		Set<BlockPos> folded = new HashSet<>();
		for (AbstractContraptionEntity entity : here(level)) {
			BlockPos hold = entity.isRemoved() ? null : hold(entity);
			if (hold == null || Construct.at(level, hold) != ship) {
				continue;
			}
			BlockEntity holder = level.getBlockEntity(hold);
			switch (holder) {
				case WindmillBearingBlockEntity mill -> mill.disassembleForMovement();
				case MechanicalBearingBlockEntity bearing -> bearing.disassemble();
				case ClockworkBearingBlockEntity clock -> clock.disassemble();
				case LinearActuatorBlockEntity piston -> piston.disassemble();
				case null, default -> {
					entity.disassemble();
					// кран складывается в каретку: она и заведёт его снова
					hold = BlockPos.containing(entity.getAnchorVec().add(0.5, 0.5, 0.5));
				}
			}
			folded.add(hold);
		}
		if (ship.landing() && !folded.isEmpty()) {
			FOLDED.computeIfAbsent(ship.uuid(), any -> new HashSet<>()).addAll(folded);
		}
	}

	static void gone(Construct ship, Reason reason) {
		Set<BlockPos> folded = FOLDED.remove(ship.uuid());
		if (reason == Reason.LANDED && folded != null && ship.level() instanceof ServerLevel level) {
			// вращение дойдёт до них за тик-другой
			Later.in(3, () -> folded.forEach(pos -> start(level, pos)));
		}
	}

	static void tick(Construct ship) {
		if (!FOLDED.isEmpty() && !ship.landing() && ship.level() instanceof ServerLevel level) {
			Set<BlockPos> folded = FOLDED.remove(ship.uuid());
			if (folded != null) {
				folded.forEach(pos -> start(level, pos));
			}
		}
	}

	/** Заводит то, что сложили. */
	private static void start(ServerLevel level, BlockPos pos) {
		switch (level.isLoaded(pos) ? level.getBlockEntity(pos) : null) {
			case WindmillBearingBlockEntity mill -> {
				// помнит сам
			}
			case MechanicalBearingBlockEntity bearing when !bearing.isRunning() && bearing.getSpeed() != 0 -> ((MechanicalBearingAccessor) bearing).dragonfly$assemble(true);
			case ClockworkBearingBlockEntity clock when !clock.isRunning() && clock.getSpeed() != 0 -> ((ClockworkBearingAccessor) clock).dragonfly$assemble(true);
			case LinearActuatorBlockEntity piston when !piston.running && piston.getSpeed() != 0 -> piston.assembleNextTick = true;
			case GantryCarriageBlockEntity carriage -> carriage.checkValidGantryShaft();
			case null, default -> {
			}
		}
	}

	/** Раз в тик о каждой, которая живёт на корабле. */
	public static void cover(AbstractContraptionEntity entity) {
		Construct ship = Construct.at(entity.level(), entity.blockPosition());
		if (ship != null && !entity.level().isClientSide()) {
			ship.cover(entity.getBoundingBox().inflate(AHEAD));
			BlockPos hold = entity.isRemoved() || entity.getContraption() == null ? null : hold(entity);
			if (hold != null) {
				Ballast now = Burden.of(entity, hold);
				if (!now.equals(BURDENS.put(entity, now))) {
					Devices.changed(entity.level(), hold);
				}
			}
		}
	}

	/** Кто держится за этот блок: у часов это обе стрелки. */
	static List<AbstractContraptionEntity> on(Level level, BlockPos pos) {
		return here(level).stream().filter(entity -> !entity.isRemoved() && entity.getContraption() != null && pos.equals(hold(entity))).toList();
	}
}
