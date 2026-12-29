package dev.dragonfly.create;

import com.mojang.logging.LogUtils;
import com.zurrtum.create.AllSynchedDatas;
import com.zurrtum.create.Create;
import com.zurrtum.create.api.contraption.transformable.MovedBlockTransformerRegistries;
import com.zurrtum.create.api.contraption.transformable.MovedBlockTransformerRegistries.BlockEntityTransformer;
import com.zurrtum.create.api.contraption.transformable.TransformableBlockEntity;
import com.zurrtum.create.content.contraptions.StructureTransform;
import com.zurrtum.create.content.equipment.toolbox.ToolboxBlockEntity;
import com.zurrtum.create.content.equipment.toolbox.ToolboxHandler;
import com.zurrtum.create.content.kinetics.base.KineticBlockEntity;
import com.zurrtum.create.content.kinetics.belt.BeltBlockEntity;
import com.zurrtum.create.content.kinetics.chainConveyor.ChainConveyorBlockEntity;
import com.zurrtum.create.content.logistics.packagerLink.LogisticallyLinkedBehaviour;
import com.zurrtum.create.content.logistics.packagerLink.PackagerLinkBlockEntity;
import com.zurrtum.create.foundation.blockEntity.IMultiBlockEntityContainer;
import com.zurrtum.create.foundation.blockEntity.SmartBlockEntity;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import org.slf4j.Logger;

/**
 * Блоки Create переезжают: в корабль, из него, в отвалившийся кусок. Для самих механизмов это как выгрузка чанка: ничего не выпало и не остановилось, а
 * продолжилось на новом месте. Порядок такой: {@link #departs} — о каждом, пока он ещё на старом; {@link #arrives} — о каждом, когда на новом стоят уже все;
 * {@link #settle} — один раз на весь груз.
 */
public final class Relocation {
	private static final Logger LOG = LogUtils.getLogger();
	private static final Map<Level, Relocation> NOW = new HashMap<>();

	/** Кто снят, по старому месту. */
	private final Long2ObjectLinkedOpenHashMap<SmartBlockEntity> left = new Long2ObjectLinkedOpenHashMap<>();
	/** Кто поставлен: старое место — по новому. */
	private final Map<SmartBlockEntity, Arrived> arrived = new HashMap<>();
	/** Новое место — старое. */
	private final Map<BlockPos, BlockPos> homes = new HashMap<>();
	private final Drives drives = new Drives();
	private Rotation turn = Rotation.NONE;

	/**
	 * @param from       где стоял
	 * @param controller кто был его хозяином, если он часть ленты, бака или хранилища
	 * @param cut        источник его вращения остался на прежнем месте
	 */
	record Arrived(BlockPos from, BlockPos controller, boolean cut) {
	}

	private Relocation() {
	}

	public static void departs(SmartBlockEntity entity) {
		if (!(entity.getLevel() instanceof ServerLevel level)) {
			return;
		}
		Relocation now = NOW.get(level);
		if (now == null) {
			Relocation fresh = now = new Relocation();
			NOW.put(level, fresh);
			// не поехали — забыть
			Later.in(0, () -> NOW.remove(level, fresh));
		}
		now.left.put(entity.getBlockPos().asLong(), entity);
		if (entity instanceof KineticBlockEntity drive) {
			now.drives.leave(drive);
		}
		if (entity instanceof ChainConveyorBlockEntity conveyor) {
			// остался на том конце цепи один — пусть заметит
			conveyor.notifyConnectedToValidate();
		}
		// дальше игра снимет её без разборки: подшипник не сложит лопасти, а лента не высыплет вещи
		entity.onChunkUnloaded();
	}

	public static void arrives(SmartBlockEntity entity, UnaryOperator<BlockPos> moved, Rotation turn) {
		if (!(entity.getLevel() instanceof ServerLevel level)) {
			return;
		}
		Relocation now = NOW.computeIfAbsent(level, any -> new Relocation());
		now.turn = turn;
		BlockPos from = now.from(entity, moved);
		CompoundTag tag;
		try (ProblemReporter.ScopedCollector problems = new ProblemReporter.ScopedCollector(entity.problemPath(), LOG)) {
			TagValueOutput out = TagValueOutput.createWithContext(problems, level.registryAccess());
			entity.saveCustomOnly(out);
			tag = out.buildResult();
			BlockPos source = Addresses.read(tag, "Source"), controller = Addresses.read(tag, "Controller");
			Addresses.rewrite(entity, tag, from, moved, turn);
			boolean cut = source != null && moved.apply(source).equals(source);
			now.arrived.put(entity, new Arrived(from, controller == null ? from : controller, cut));
			entity.loadCustomOnly(TagValueInput.create(problems, level.registryAccess(), tag));
		}
		if (turn != Rotation.NONE) {
			turn(entity, new StructureTransform(BlockPos.ZERO, Direction.Axis.Y, turn, Mirror.NONE));
		}
	}

	/** Где стоял тот, кто теперь здесь. */
	private BlockPos from(SmartBlockEntity entity, UnaryOperator<BlockPos> moved) {
		BlockPos here = entity.getBlockPos(), home = homes.get(here);
		if (home != null) {
			return home;
		}
		for (long at : left.keySet()) {
			BlockPos old = BlockPos.of(at), there = moved.apply(old);
			if (!there.equals(old)) {
				homes.put(there.immutable(), old);
			}
		}
		return homes.getOrDefault(here, here);
	}

	/** Трубы, рука, скатерть помнят стороны света: Create сам умеет поворачивать их, когда разбирает повёрнутую постройку. */
	private static void turn(BlockEntity entity, StructureTransform turn) {
		BlockEntityTransformer transformer = MovedBlockTransformerRegistries.BLOCK_ENTITY_TRANSFORMERS.get(entity.getType());
		if (transformer != null) {
			transformer.transform(entity, turn);
		} else if (entity instanceof TransformableBlockEntity one) {
			one.transform(entity, turn);
		}
	}

	/** Все стоят и знают новые адреса. Теперь — то, что держится вместе: постройки, баки, ленты, вращение. */
	static void settle(ServerLevel level, UnaryOperator<BlockPos> moved) {
		Contraptions.relocated(level, moved);
		Relocation now = NOW.remove(level);
		if (now == null) {
			return;
		}
		// кого сняли, да не в этот груз: корабль раскалывается на несколько кусков разом
		List<SmartBlockEntity> mine = new ArrayList<>(), others = new ArrayList<>();
		now.left.long2ObjectEntrySet().forEach(one -> {
			BlockPos at = BlockPos.of(one.getLongKey());
			(moved.apply(at).equals(at) ? others : mine).add(one.getValue());
		});
		if (!others.isEmpty()) {
			Relocation later = new Relocation();
			others.forEach(one -> later.left.put(one.getBlockPos().asLong(), one));
			NOW.put(level, later);
			Later.in(0, () -> NOW.remove(level, later));
		}
		now.arrived.keySet().removeIf(BlockEntity::isRemoved);
		now.arrived.forEach((entity, about) -> {
			if (entity instanceof ChainConveyorBlockEntity conveyor && now.turn == Rotation.NONE) {
				// цепь к тому, кто не поехал, рвётся
				for (BlockPos end : List.copyOf(conveyor.connections)) {
					BlockPos other = about.from.offset(end);
					if (moved.apply(other).equals(other)) {
						conveyor.removeConnectionTo(entity.getBlockPos().offset(end));
					}
				}
			}
			if (entity instanceof PackagerLinkBlockEntity) {
				LogisticallyLinkedBehaviour link = entity.getBehaviour(LogisticallyLinkedBehaviour.TYPE);
				if (link != null && link.freqId != null) {
					// сперва новое место, потом старое: сеть без единого звена забыла бы хозяина и заказы
					Create.LOGISTICS.linkAdded(link.freqId, GlobalPos.of(level.dimension(), entity.getBlockPos()), null);
					Create.LOGISTICS.linkRemoved(link.freqId, GlobalPos.of(level.dimension(), about.from));
				}
			}
		});
		if (now.turn == Rotation.NONE) {
			// повёрнутые соберутся сами, а рваных среди них нет: корабль садится весь
			Vessels.mend(level, now.arrived, moved);
		}
		List<BeltBlockEntity> belts = new ArrayList<>();
		mine.forEach(one -> {
			if (one instanceof BeltBlockEntity belt) {
				belts.add(belt);
			}
		});
		Vessels.tear(level, belts, now.arrived.keySet());
		if (now.arrived.keySet().stream().anyMatch(one -> one instanceof ToolboxBlockEntity)) {
			tools(level, moved);
		}
		now.drives.settle(now.arrived, now.turn != Rotation.NONE);
	}

	/** Чьи инструменты в ящике, помнит не ящик, а сам игрок: у него записано место. */
	private static void tools(ServerLevel level, UnaryOperator<BlockPos> moved) {
		for (ServerPlayer player : level.players()) {
			CompoundTag belt = AllSynchedDatas.TOOLBOX.get(player).copy();
			boolean changed = false;
			for (String slot : belt.keySet()) {
				CompoundTag pocket = belt.getCompoundOrEmpty(slot);
				BlockPos was = Addresses.read(pocket, "Pos");
				Addresses.place(pocket, "Pos", moved);
				changed |= was != null && !was.equals(Addresses.read(pocket, "Pos"));
			}
			if (changed) {
				ToolboxHandler.syncData(player, belt);
			}
		}
	}

	/** Многоблочное ли это: бак или хранилище. */
	static boolean vessel(BlockEntity entity) {
		return entity instanceof IMultiBlockEntityContainer;
	}
}
