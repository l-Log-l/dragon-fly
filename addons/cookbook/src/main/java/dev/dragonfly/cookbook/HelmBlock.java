package dev.dragonfly.cookbook;

import com.mojang.serialization.MapCodec;
import dev.dragonfly.api.Construct;
import dev.dragonfly.api.device.Devices;
import dev.dragonfly.api.device.Helm;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundPlayerAbilitiesPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/** Рецепт: штурвал. Щёлкните по нему — и корабль слушается ваших клавиш, а присядете — отпустите. */
public final class HelmBlock extends HorizontalDirectionalBlock implements EntityBlock {
	private static final MapCodec<HelmBlock> CODEC = simpleCodec(HelmBlock::new);
	private static final VoxelShape SHAPE = Block.column(12, 0, 16);
	/** Дальше стольких блоков до штурвала не дотянуться. */
	private static final double REACH = 3;

	HelmBlock(Properties properties) {
		super(properties);
	}

	//region helm
	static void register() {
		Devices.define(Cookbook.HELM, (level, pos, state) -> level.getBlockEntity(pos) instanceof Wheel wheel
				? Helm.facing(state.getValue(FACING)).keys(wheel.keys, 12, 5, 30) : null);
	}

	/** Что помнит штурвал. На диск это не пишется: вышел из игры — отпустил. */
	static final class Wheel extends BlockEntity {
		private @Nullable ServerPlayer pilot;
		/** Никто не держит — ничего не нажато, и корабль стоит на месте. */
		private Input keys = Input.EMPTY;

		Wheel(BlockPos pos, BlockState state) {
			super(Cookbook.WHEEL, pos, state);
		}

		void tick() {
			Input now = pilot == null ? Input.EMPTY : pilot.getLastClientInput();
			if (pilot != null && (now.shift() || !pilot.isAlive() || !reaches(pilot, this))) {
				take(null);
				now = Input.EMPTY;
			}
			if (!now.equals(keys)) {
				keys = now;
				// этого довольно: о своих блоках-сущностях корабль узнаёт сам и спросит штурвал заново
				setChanged();
			}
		}

		void take(@Nullable ServerPlayer next) {
			if (pilot != null) {
				stand(pilot, false);
			}
			if (next != null) {
				stand(next, true);
			}
			pilot = next;
		}

		@Override
		public void setRemoved() {
			super.setRemoved();
			// сломали, посадили корабль или собрали новый: там это уже другой штурвал
			take(null);
		}
	}
	//endregion

	/** Штурвал — на корабле, а игрок — в мире. */
	private static boolean reaches(ServerPlayer player, Wheel wheel) {
		Vec3 there = Construct.toWorld(wheel.getLevel(), Vec3.atCenterOf(wheel.getBlockPos()));
		return player.level() == wheel.getLevel() && player.position().distanceTo(there) < REACH;
	}

	/** Кто держит штурвал, стоит на месте: клавиши теперь у корабля. На диск такая поправка не попадает, и после выхода из игры её нет. */
	private static void stand(ServerPlayer player, boolean still) {
		AttributeModifier legs = new AttributeModifier(Cookbook.id("helm"), -1, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
		for (Holder<Attribute> attribute : List.of(Attributes.MOVEMENT_SPEED, Attributes.JUMP_STRENGTH)) {
			if (still) {
				player.getAttribute(attribute).addOrUpdateTransientModifier(legs);
			} else {
				player.getAttribute(attribute).removeModifier(legs.id());
			}
		}
		Abilities told = new Abilities();
		if (still) {
			player.getAbilities().flying = false;
		}
		told.apply(player.getAbilities().pack());
		if (still) {
			// кто идёт медленнее обычного, у того сужается обзор. Скажем его игре, что обычное сейчас — стоять
			told.setWalkingSpeed(0);
			// и что летать нельзя: в творческом режиме двойной прыжок унёс бы его с палубы
			told.mayfly = false;
		}
		player.connection.send(new ClientboundPlayerAbilitiesPacket(told));
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (player instanceof ServerPlayer pilot && level.getBlockEntity(pos) instanceof Wheel wheel) {
			wheel.take(pilot);
		}
		return InteractionResult.SUCCESS;
	}

	@Override
	public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new Wheel(pos, state);
	}

	@Override
	public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
		return level.isClientSide() ? null : (there, pos, now, wheel) -> ((Wheel) wheel).tick();
	}

	/** Нос — туда, куда смотрит тот, кто ставит. */
	@Override
	public BlockState getStateForPlacement(BlockPlaceContext context) {
		return defaultBlockState().setValue(FACING, context.getHorizontalDirection());
	}

	@Override
	protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
		builder.add(FACING);
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return SHAPE;
	}

	@Override
	protected MapCodec<HelmBlock> codec() {
		return CODEC;
	}
}
