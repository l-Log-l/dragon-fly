package dev.dragonfly.cookbook;

import dev.dragonfly.api.ConstructEvents;
import dev.dragonfly.api.Protection;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/** Рецепт: земля под защитой. Врезаться в неё можно, а сломать или увезти — нет: {@code /cookbook claim ОТ ДО}. */
public final class Claims extends SavedData {
	private static final SavedDataType<Claims> TYPE = new SavedDataType<>("dragonfly_cookbook_claims", () -> new Claims(List.of()),
			BoundingBox.CODEC.listOf().xmap(Claims::new, claims -> claims.boxes), null);

	private final List<BoundingBox> boxes;

	private Claims(List<BoundingBox> boxes) {
		this.boxes = new ArrayList<>(boxes);
	}

	public static Claims of(ServerLevel level) {
		return level.getDataStorage().computeIfAbsent(TYPE);
	}

	//region claims
	public void add(ServerLevel level, BoundingBox box) {
		boxes.add(box);
		setDirty();
		// кто уже рядом, того о защите спросили раньше: пусть спросит снова
		Protection.changed(level);
	}

	public static void register() {
		ConstructEvents.PROTECT.register((level, section, protection) -> {
			for (BoundingBox box : of(level).boxes) {
				if (box.intersects(section.minBlockX(), section.minBlockZ(), section.maxBlockX(), section.maxBlockZ())) {
					protection.where(box::isInside);
				}
			}
		});
		ConstructEvents.ASSEMBLE.register(request -> {
			List<BoundingBox> boxes = of(request.level()).boxes;
			request.forEachBlock(pos -> {
				if (boxes.stream().anyMatch(box -> box.isInside(pos))) {
					request.refuse(Component.translatable("cookbook.dragonfly_cookbook.claimed"));
				}
			});
		});
		//endregion
		CommandRegistrationCallback.EVENT.register((dispatcher, access, side) -> dispatcher.register(Commands.literal("cookbook").then(Commands.literal("claim")
				.requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS)).then(Commands.argument("from", BlockPosArgument.blockPos()).then(Commands.argument("to", BlockPosArgument.blockPos())
						.executes(c -> {
							BlockPos from = BlockPosArgument.getBlockPos(c, "from"), to = BlockPosArgument.getBlockPos(c, "to");
							of(c.getSource().getLevel()).add(c.getSource().getLevel(), BoundingBox.fromCorners(from, to));
							c.getSource().sendSuccess(() -> Component.translatable("cookbook.dragonfly_cookbook.claim"), true);
							return 1;
						}))))));
	}
}
