package dev.dragonfly.client;

import dev.dragonfly.construct.Constructs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.Vec3;

/** Звук рождается у блока двора, а слышно его там, где конструкция. */
public final class Hearing {
	private Hearing() {
	}

	public static Vec3 place(Vec3 at) {
		ClientLevel level = Minecraft.getInstance().level;
		return level == null ? at : Constructs.toWorld(level, at);
	}
}
