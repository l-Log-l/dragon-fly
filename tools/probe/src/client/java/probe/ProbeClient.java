package probe;

import dev.dragonfly.api.client.ClientConstructEvents;
import net.fabricmc.api.ClientModInitializer;
import org.spongepowered.asm.mixin.MixinEnvironment;

/** Окна у игры ещё нет: проверке клиента хватает того, что все вставки мода встали на место. */
public class ProbeClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		ClientConstructEvents.APPEARED.register(ship -> {
		});
		if (Boolean.getBoolean("probe")) {
			MixinEnvironment.getCurrentEnvironment().audit();
			System.out.println("ПРОБА клиент: хорошо");
			System.exit(0);
		}
	}
}
