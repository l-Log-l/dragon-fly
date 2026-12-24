package dev.dragonfly.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import net.minecraft.client.renderer.block.model.ItemTransform;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.junit.jupiter.api.Test;

/** Луч выходит из дула, только пока известно, как модель лежит в руке. */
class MuzzleTest {
	private static final JsonObject LAID = model().getAsJsonObject("display");

	private static JsonObject model() {
		try (Reader file = new InputStreamReader(MuzzleTest.class.getResourceAsStream("/assets/dragonfly/models/item/gravity_gun.json"), StandardCharsets.UTF_8)) {
			return JsonParser.parseReader(file).getAsJsonObject();
		} catch (IOException lost) {
			throw new AssertionError(lost);
		}
	}

	private static void same(String where, String what, Vector3fc expected) {
		JsonArray told = LAID.getAsJsonObject(where).getAsJsonArray(what);
		assertNotNull(told, where + ": " + what);
		Vector3f vector = new Vector3f(told.get(0).getAsFloat(), told.get(1).getAsFloat(), told.get(2).getAsFloat());
		assertEquals(0, vector.distance(expected), 1e-5f, where + ": " + what);
	}

	private static void same(String where, ItemTransform laid) {
		for (String hand : List.of("_righthand", "_lefthand")) {
			same(where + hand, "rotation", laid.rotation());
			same(where + hand, "translation", laid.translation().mul(16, new Vector3f()));
			same(where + hand, "scale", laid.scale());
		}
	}

	@Test
	void it_knows_how_the_model_is_held() {
		same("firstperson", Muzzle.OWN);
		same("thirdperson", Muzzle.SEEN);
	}
}
