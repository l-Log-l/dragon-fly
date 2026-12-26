package dev.dragonfly.bench;

import dev.ryanhcode.sable.api.physics.handle.RigidBodyHandle;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3dc;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

/** Sable: только команды и открытые классы самого мода. */
final class Mod implements Rival {
	@Override
	public String assembly() {
		return "sable assemble area";
	}

	@Override
	public List<Body> bodies(ServerLevel level) {
		List<Body> bodies = new ArrayList<>();
		for (ServerSubLevel one : SubLevelContainer.getContainer(level).getAllSubLevels()) {
			BoundingBox3dc box = one.boundingBox();
			if (box.maxY() == box.minY()) {
				// только что собранная своей коробки ещё не знает
				one.updateBoundingBox();
			}
			Vector3d velocity = one.latestLinearVelocity;
			bodies.add(new Body(one, new Vec3((box.minX() + box.maxX()) / 2, (box.minY() + box.maxY()) / 2, (box.minZ() + box.maxZ()) / 2),
					new Vec3(velocity.x, velocity.y, velocity.z), box.minY(), box.maxY()));
		}
		return bodies;
	}

	@Override
	public void launch(ServerLevel level, Object handle, Vec3 velocity, Vec3 spin) {
		RigidBodyHandle.of((ServerSubLevel) handle).addLinearAndAngularVelocity(new Vector3d(velocity.x, velocity.y, velocity.z), new Vector3d(spin.x, spin.y, spin.z));
	}

	@Override
	public void clear(ServerLevel level) {
		ServerSubLevelContainer container = SubLevelContainer.getContainer(level);
		List.copyOf(container.getAllSubLevels()).forEach(one -> container.removeSubLevel(one, SubLevelRemovalReason.REMOVED));
	}
}
