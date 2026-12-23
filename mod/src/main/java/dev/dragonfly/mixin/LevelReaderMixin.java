package dev.dragonfly.mixin;

import dev.dragonfly.construct.Constructs;
import dev.dragonfly.construct.Depths;
import dev.dragonfly.yard.Yard;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LevelReader.class)
interface LevelReaderMixin {
	/** За краем мира игра считает всё ярко освещённым; во дворе свет настоящий. */
	@Inject(method = "getMaxLocalRawBrightness(Lnet/minecraft/core/BlockPos;I)I", at = @At("HEAD"), cancellable = true)
	private void dragonfly$lightInYard(BlockPos pos, int darkening, CallbackInfoReturnable<Integer> result) {
		if (Yard.contains(pos)) {
			result.setReturnValue(((LevelReader) this).getRawBrightness(pos, darkening));
		}
	}

	// погода, цвет неба и повадки зверей зависят от места, а корабль — не там, где его блоки

	@Inject(method = "getBiome", at = @At("HEAD"), cancellable = true)
	private void dragonfly$biome(BlockPos pos, CallbackInfoReturnable<Holder<Biome>> result) {
		if (Yard.contains(pos) && this instanceof Level level && Constructs.at(level, pos) != null) {
			result.setReturnValue(level.getBiome(Constructs.place(level, pos)));
		}
	}

	@Inject(method = "getNoiseBiome", at = @At("HEAD"), cancellable = true)
	private void dragonfly$biome(int x, int y, int z, CallbackInfoReturnable<Holder<Biome>> result) {
		if (Yard.contains(QuartPos.toBlock(x)) && this instanceof Level level) {
			BlockPos pos = new BlockPos(QuartPos.toBlock(x) + 2, QuartPos.toBlock(y) + 2, QuartPos.toBlock(z) + 2);
			if (Constructs.at(level, pos) != null) {
				BlockPos at = Constructs.place(level, pos);
				result.setReturnValue(level.getNoiseBiome(QuartPos.fromBlock(at.getX()), QuartPos.fromBlock(at.getY()), QuartPos.fromBlock(at.getZ())));
			}
		}
	}

	/** Есть ли в этой коробке вода: по этому игра решает, выпрыгнуть ли пловцу на берег и хватит ли места, чтобы появиться. */
	@Inject(method = "containsAnyLiquid", at = @At("HEAD"), cancellable = true)
	private void dragonfly$inHold(AABB box, CallbackInfoReturnable<Boolean> result) {
		if (this instanceof Level level && Constructs.of(level).touches(box)) {
			result.setReturnValue(Depths.wet(level, box));
		}
	}
}
