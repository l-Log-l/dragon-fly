package dev.dragonfly.gametest;

import dev.dragonfly.api.Relocated;
import java.util.function.UnaryOperator;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

/** Блок чужого мода: помнит место другого блока и сторону, как пульт помнит свою дверь. */
public final class Probe extends Block implements EntityBlock {
	private static final Identifier ID = Identifier.fromNamespaceAndPath("dragonfly-test", "probe");
	static final Probe BLOCK = new Probe();
	private static final BlockEntityType<Memory> TYPE = FabricBlockEntityTypeBuilder.create(Memory::new, BLOCK).build();

	private Probe() {
		super(BlockBehaviour.Properties.of().strength(2).setId(ResourceKey.create(Registries.BLOCK, ID)));
	}

	/** Заводит его в игре. */
	public static final class Setup implements ModInitializer {
		@Override
		public void onInitialize() {
			Registry.register(BuiltInRegistries.BLOCK, ID, BLOCK);
			Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, ID, TYPE);
		}
	}

	@Override
	public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new Memory(pos, state);
	}

	static final class Memory extends BlockEntity implements Relocated {
		@Nullable BlockPos friend;
		Direction side = Direction.NORTH;

		Memory(BlockPos pos, BlockState state) {
			super(TYPE, pos, state);
		}

		@Override
		public void relocated(UnaryOperator<BlockPos> moved, Rotation turn) {
			friend = friend == null ? null : moved.apply(friend);
			side = turn.rotate(side);
		}

		@Override
		protected void loadAdditional(ValueInput input) {
			friend = input.read("friend", BlockPos.CODEC).orElse(null);
			side = input.read("side", Direction.CODEC).orElse(Direction.NORTH);
		}

		@Override
		protected void saveAdditional(ValueOutput output) {
			output.storeNullable("friend", BlockPos.CODEC, friend);
			output.store("side", Direction.CODEC, side);
		}
	}
}
