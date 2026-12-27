package dev.dragonfly.client;

import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/** Миксины в чужой мод ставятся, только когда он есть. Какой это мод, видно по папке, в которой они лежат. */
public final class Friends implements IMixinConfigPlugin {
	private String friend = "";

	@Override
	public void onLoad(String mixins) {
		String[] path = mixins.split("\\.");
		friend = path[path.length - 2];
	}

	@Override
	public boolean shouldApplyMixin(String target, String mixin) {
		return FabricLoader.getInstance().isModLoaded(friend);
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public void acceptTargets(Set<String> ours, Set<String> others) {
	}

	@Override
	public List<String> getMixins() {
		return null;
	}

	@Override
	public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {
	}

	@Override
	public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {
	}
}
