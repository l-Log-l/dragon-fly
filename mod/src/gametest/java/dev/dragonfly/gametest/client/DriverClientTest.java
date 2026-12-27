package dev.dragonfly.gametest.client;

import com.mojang.blaze3d.opengl.GlDebug;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.dragonfly.gametest.mixin.GlCommandEncoderAccessor;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.SharedConstants;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;

/**
 * Ошибки, на которые жалуется видеодрайвер. Игра лишь пишет их в журнал и живёт дальше, так что сами они никому не видны. Здесь каждая новая печатается
 * с местом в коде, откуда пришла, а сцена с ними не проходит. Сообщать сразу, а не когда-нибудь потом, драйвер просит build.gradle.
 */
public final class DriverClientTest implements ClientModInitializer, FabricClientGameTest {
	/** Каких и сколько раз. */
	private static final Map<String, Integer> HEARD = new LinkedHashMap<>();

	@Override
	public void onInitializeClient() {
		AbstractAppender ear = new AbstractAppender("dragonfly-driver", null, null, true, Property.EMPTY_ARRAY) {
			@Override
			public void append(LogEvent event) {
				hear(event.getMessage().getFormattedMessage());
			}
		};
		ear.start();
		((Logger) LogManager.getLogger(GlDebug.class.getName())).addAppender(ear);
	}

	private static synchronized void hear(String message) {
		if (!message.contains("type=ERROR")) {
			return;
		}
		String driver = GlDebug.class.getName();
		String where = StackWalker.getInstance().walk(frames -> frames.dropWhile(frame -> !frame.getClassName().equals(driver))
				.filter(frame -> !frame.getClassName().equals(driver) && !frame.getClassName().startsWith("org.lwjgl")).limit(16).map(frame -> "\n\tat " + frame).collect(Collectors.joining()));
		RenderPipeline ink = ((GlCommandEncoderAccessor) RenderSystem.getDevice().createCommandEncoder()).getLastPipeline();
		String what = message + "\n\tрисуют " + (ink == null ? "неизвестно чем" : ink.getLocation()) + where;
		if (HEARD.merge(what, 1, Integer::sum) == 1) {
			System.out.println("ДРАЙВЕР: " + what);
		}
	}

	@Override
	public void runTest(ClientGameTestContext context) {
		if (SharedConstants.DEBUG_SYNCHRONOUS_GL_LOGS) {
			Deck.check(HEARD.isEmpty(), "драйвер жаловался раз: %d", HEARD.values().stream().mapToInt(times -> times).sum());
		}
	}
}
