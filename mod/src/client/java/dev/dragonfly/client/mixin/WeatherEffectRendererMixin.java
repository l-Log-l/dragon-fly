package dev.dragonfly.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.dragonfly.client.Rain;
import dev.dragonfly.construct.Sky;
import java.util.List;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.WeatherRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Дождь, снег и брызги кончаются на крыше и палубе корабля. */
@Mixin(WeatherEffectRenderer.class)
abstract class WeatherEffectRendererMixin {
	@Shadow
	@Final
	private static Identifier RAIN_LOCATION;
	@Shadow
	@Final
	private static Identifier SNOW_LOCATION;
	@Shadow
	@Final
	private float[] columnSizeX;
	@Shadow
	@Final
	private float[] columnSizeZ;

	/** Место столбца в таблице, где записано, вдоль чего стоит его плоскость. */
	@Unique
	private static int dragonfly$index(int x, int z, Vec3 eye) {
		return (z - Mth.floor(eye.z) + 16) * 32 + x - Mth.floor(eye.x) + 16;
	}

	/** Корабль стоит в море открытым трюмом: дождь льёт ниже моря, до пола трюма. */
	@WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I"))
	private int dragonfly$floor(Level level, Heightmap.Types type, int x, int z, Operation<Integer> original) {
		int ground = original.call(level, type, x, z);
		Sky.Roof roof = Sky.drained(level, x + 0.5, z + 0.5, ground) ? Sky.roof(level, x + 0.5, z + 0.5, ground) : null;
		return roof != null && roof.height() < ground ? Mth.floor(roof.height()) : ground;
	}

	/** Свет столбца берут над палубой: на высоте глаза может быть и тёмный трюм. */
	@WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/LevelRenderer;getLightColor(Lnet/minecraft/world/level/BlockAndTintGetter;Lnet/minecraft/core/BlockPos;)I"))
	private int dragonfly$light(BlockAndTintGetter world, BlockPos pos, Operation<Integer> original, @Local(argsOnly = true) Level level, @Local(argsOnly = true) Vec3 eye,
			@Local(argsOnly = true) WeatherRenderState state, @Share("strips") LocalRef<Rain.Strips> strips) {
		int index = dragonfly$index(pos.getX(), pos.getZ(), eye);
		Rain.Strips cut = Rain.cut(level, pos.getX(), pos.getZ(), columnSizeX[index], columnSizeZ[index], Mth.floor(eye.y) - state.radius);
		strips.set(cut);
		return original.call(world, cut == null ? pos : new BlockPos(pos.getX(), Math.max(Mth.floor(eye.y), Mth.ceil(cut.open())), pos.getZ()));
	}

	@WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE", target = "Ljava/util/List;add(Ljava/lang/Object;)Z"))
	private boolean dragonfly$over(List<Object> columns, Object column, Operation<Boolean> original, @Local(argsOnly = true) WeatherRenderState state, @Share("strips") LocalRef<Rain.Strips> strips) {
		Rain.Strips cut = strips.get();
		if (cut == null) {
			return original.call(columns, column);
		}
		Rain.State ours = (Rain.State) state;
		return (columns == (Object) state.rainColumns ? ours.dragonfly$rain() : ours.dragonfly$snow()).add(new Rain.Column((WeatherEffectRenderer.ColumnInstance) column, cut.bottoms()));
	}

	@Inject(method = "render", at = @At("RETURN"))
	private void dragonfly$render(MultiBufferSource buffers, Vec3 eye, WeatherRenderState state, CallbackInfo info) {
		Rain.State ours = (Rain.State) state;
		dragonfly$render(buffers, RAIN_LOCATION, ours.dragonfly$rain(), eye, 1, state);
		dragonfly$render(buffers, SNOW_LOCATION, ours.dragonfly$snow(), eye, 0.8F, state);
	}

	/** @param clear непрозрачность вблизи; вдали — половина, как и у столбцов игры */
	@Unique
	private void dragonfly$render(MultiBufferSource buffers, Identifier texture, List<Rain.Column> columns, Vec3 eye, float clear, WeatherRenderState state) {
		if (columns.isEmpty()) {
			return;
		}
		VertexConsumer builder = buffers.getBuffer(RenderTypes.weather(texture, Minecraft.useShaderTransparency()));
		for (Rain.Column column : columns) {
			int x = column.like().x(), z = column.like().z(), index = dragonfly$index(x, z, eye);
			float relativeX = (float) (x + 0.5 - eye.x), relativeZ = (float) (z + 0.5 - eye.z);
			float far = Math.min((relativeX * relativeX + relativeZ * relativeZ) / (state.radius * state.radius), 1);
			Rain.draw(builder, column, relativeX, relativeZ, columnSizeX[index], columnSizeZ[index], eye.y, ARGB.white(Mth.lerp(far, clear, 0.5F) * state.intensity));
		}
	}

	// брызги и звук

	/** Где кончается дождь в столбце, куда упала капля, и над самим игроком: под крышей он слышен глуше. */
	@ModifyExpressionValue(method = "tickRainParticles", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/multiplayer/ClientLevel;getHeightmapPos(Lnet/minecraft/world/level/levelgen/Heightmap$Types;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/core/BlockPos;"))
	private BlockPos dragonfly$roof(BlockPos ground, @Local(argsOnly = true) ClientLevel level) {
		Sky.Roof roof = Sky.roof(level, ground.getX() + 0.5, ground.getZ() + 0.5, ground.getY());
		return roof == null ? ground : roof.above();
	}

	@WrapOperation(method = "tickRainParticles", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/multiplayer/ClientLevel;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"))
	private void dragonfly$splash(ClientLevel level, ParticleOptions what, double x, double y, double z, double wayX, double wayY, double wayZ, Operation<Void> original, @Local(argsOnly = true) Camera camera) {
		if (Sky.ships(level, Mth.floor(x), Mth.floor(z))) {
			Rain.splash(level, x, z, camera.position().y, (kind, at) -> original.call(level, kind, at.x, at.y, at.z, wayX, wayY, wayZ));
		} else {
			original.call(level, what, x, y, z, wayX, wayY, wayZ);
		}
	}
}
