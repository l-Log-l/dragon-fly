package probe;

import dev.dragonfly.api.AssemblyException;
import dev.dragonfly.api.Construct;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.MixinEnvironment;

/** Первый аддон из руководства, а с {@code -Dprobe=true} — ещё и проверка: игра у чужого автора запускается, корабль собирается и падает. */
public class Probe implements ModInitializer {
	private static final BlockPos PLACE = new BlockPos(8, 40, 8);

	private Construct ship;
	private Vec3 from;
	private int tries, ticks;

	@Override
	public void onInitialize() {
		UseItemCallback.EVENT.register((player, level, hand) -> {
			Construct ship = Construct.under(player);
			if (ship == null || !player.getItemInHand(hand).is(Items.FEATHER)) {
				return InteractionResult.PASS;
			}
			if (!level.isClientSide()) {
				ship.body().applyImpulse(new Vec3(0, ship.body().mass() * 5, 0));
			}
			return InteractionResult.SUCCESS;
		});
		if (Boolean.getBoolean("probe")) {
			ServerLifecycleEvents.SERVER_STARTED.register(server -> server.overworld().setChunkForced(0, 0, true));
			ServerTickEvents.END_SERVER_TICK.register(this::tick);
		}
	}

	private void tick(MinecraftServer server) {
		ServerLevel level = server.overworld();
		if (ship == null) {
			if (level.isPositionEntityTicking(PLACE)) {
				if (tries == 0) {
					// все вставки мода в классы игры находят своё место и под этими именами
					MixinEnvironment.getCurrentEnvironment().audit();
					BlockPos.betweenClosed(PLACE, PLACE.offset(2, 0, 2)).forEach(pos -> level.setBlockAndUpdate(pos, Blocks.OAK_PLANKS.defaultBlockState()));
				}
				try {
					ship = Construct.launch(level, PLACE);
					from = ship.bounds().getCenter();
				} catch (AssemblyException e) {
					// рамки и картины игра поднимает с диска позже, чем блоки чанка
					if (++tries == 100) {
						throw new IllegalStateException(e);
					}
				}
			}
		} else if (++ticks == 20) {
			double fell = from.y - ship.bounds().getCenter().y;
			System.out.println("ПРОБА сервер: " + (fell > 3 && fell < 6 ? "хорошо" : "НЕ ВЫШЛО") + ", за секунду плот упал на " + fell);
			server.halt(false);
		}
	}
}
