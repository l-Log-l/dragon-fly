package dev.dragonfly.client.light;

import dev.dragonfly.client.ClientConstruct;
import dev.dragonfly.client.ClientConstructs;
import dev.dragonfly.construct.Construct;
import dev.dragonfly.construct.Constructs;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Свет для всего, что освещает процессор: существ, частиц, сундуков. Правила те же, что в шейдере конструкций. */
public final class Glow {
	private Glow() {
	}

	/** @param light что видит здесь сама игра */
	public static int block(ClientLevel level, BlockPos pos, int light) {
		return skips(level, light) ? light : mix(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, light, 0);
	}

	/** То же для существа: оно может светиться и само. */
	public static int entity(ClientLevel level, Vec3 at, int light) {
		if (skips(level, light)) {
			return light;
		}
		int here = level.getBrightness(LightLayer.BLOCK, BlockPos.containing(at)) << 4;
		return mix(level, at.x, at.y, at.z, light, (light & 255) > here ? light & 255 : 0);
	}

	private static boolean skips(ClientLevel level, int light) {
		return light == LightTexture.FULL_BRIGHT || ClientConstructs.of(level).isEmpty();
	}

	/** @param glow насколько оно светится само */
	private static int mix(ClientLevel level, double x, double y, double z, int light, float glow) {
		float[] here = new float[3];
		// лампы, которые сюда достают, и свет мира, которому сюда ещё надо пройти
		float lamp = glow, world = light & 255, sky = light >> 16 & 255, open = ShipLight.FULL, shade = ShipLight.FULL;
		Vec3 at = new Vec3(x, y, z);
		Construct own = Constructs.at(level, x, z);
		if (own != null) {
			lamp = Math.max(lamp, world);
			shade = sky;
			ShipLight its = ((ClientConstruct) own).light.get();
			if (its != null) {
				its.at(x - own.zero.getX(), y - own.zero.getY(), z - own.zero.getZ(), here);
				lamp = Math.max(lamp, here[ShipLight.LAMP]);
				open = here[ShipLight.OPEN];
				shade = its.upright ? sky : here[ShipLight.SKY];
			}
			at = own.toWorld(x, y, z);
			Surroundings.at(level, at.x, at.y, at.z, here);
			world = here[ShipLight.LAMP];
			sky = here[ShipLight.SKY];
		}
		for (ClientConstruct other : ClientConstructs.of(level).near(new AABB(at, at).inflate(ShipLight.REACH))) {
			ShipLight its = other.light.get();
			if (other == own || its == null) {
				continue;
			}
			Vec3 local = other.frame().in(at.x, at.y, at.z);
			double fade = ShipLight.fade(other.box(), local.x, local.y, local.z);
			if (fade < 1) {
				its.at(local.x, local.y, local.z, here);
				lamp = Math.max(lamp, Math.min(here[ShipLight.LAMP], open));
				world = Math.min(world, here[ShipLight.OPEN]);
				sky = Math.min(sky, (float) Mth.lerp(fade, here[ShipLight.SKY], ShipLight.FULL));
			}
		}
		return Math.round(Math.max(lamp, Math.min(world, open))) | Math.round(Math.min(shade, sky)) << 16;
	}
}
