package dev.dragonfly.create;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Середина блока, посчитанная точно. Create местами пишет {@code pos.getX() + .5f}, а двор стоит так далеко, что {@code float} различает там только каждый второй
 * блок: вещь с катапульты вылетала бы мимо, а лента тянула бы вбок. Здесь то же сложение делается в {@code double}; ничего больше в этих классах не меняется.
 */
public final class Precise implements IMixinConfigPlugin {
	private static final Logger LOG = LogUtils.getLogger();

	/** Складывает ли он целое с дробью во {@code float}, чтобы тут же перевести ответ в {@code double}. */
	private static boolean coarse(AbstractInsnNode start) {
		AbstractInsnNode part = next(start), sum = next(part), wide = next(sum);
		return start.getOpcode() == Opcodes.I2F && part instanceof LdcInsnNode one && one.cst instanceof Float
				&& sum != null && (sum.getOpcode() == Opcodes.FADD || sum.getOpcode() == Opcodes.FSUB) && wide != null && wide.getOpcode() == Opcodes.F2D;
	}

	private static AbstractInsnNode next(AbstractInsnNode from) {
		AbstractInsnNode next = from == null ? null : from.getNext();
		while (next != null && next.getOpcode() < 0) {
			next = next.getNext();
		}
		return next;
	}

	@Override
	public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {
		if (!mixin.endsWith("PreciseMixin")) {
			return;
		}
		int found = 0;
		for (MethodNode method : node.methods) {
			for (AbstractInsnNode at = method.instructions.getFirst(); at != null; at = at.getNext()) {
				if (coarse(at)) {
					AbstractInsnNode part = next(at), sum = next(part), wide = next(sum);
					method.instructions.remove(wide);
					method.instructions.set(sum, new InsnNode(sum.getOpcode() == Opcodes.FADD ? Opcodes.DADD : Opcodes.DSUB));
					method.instructions.set(part, new LdcInsnNode(((Float) ((LdcInsnNode) part).cst).doubleValue()));
					AbstractInsnNode exact = new InsnNode(Opcodes.I2D);
					method.instructions.set(at, exact);
					at = exact;
					// вместо двух слов на стопке бывает теперь четыре
					method.maxStack += 2;
					found++;
				}
			}
		}
		if (found == 0) {
			LOG.warn("Dragon Fly: в {} больше нет грубых координат, эту правку пора убрать", target);
		}
	}

	@Override
	public void onLoad(String mixins) {
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public boolean shouldApplyMixin(String target, String mixin) {
		return true;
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
}
