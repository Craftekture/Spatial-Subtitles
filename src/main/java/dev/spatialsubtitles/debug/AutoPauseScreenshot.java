package dev.spatialsubtitles.debug;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.world.level.Level;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.spatialsubtitles.SpatialSubtitlesClient;
import dev.spatialsubtitles.config.gui.CategoryColorScreen;
import dev.spatialsubtitles.config.gui.ModSettingsScreen;

/**
 * Headless verification aid: when "autopausescreenshot.trigger" exists, walks through the pause
 * screen (with our settings button injected), the main settings screen, and the category colors
 * screen a few ticks apart, taking a real screenshot of each - so the actual rendered UI can be
 * inspected without needing to click through it by hand.
 */
public final class AutoPauseScreenshot {
	private static final Logger LOGGER = LoggerFactory.getLogger(SpatialSubtitlesClient.MOD_ID);
	private static final Path TRIGGER_FILE = Path.of("autopausescreenshot.trigger");
	private static final int TICKS_PER_STEP = 5;

	private enum Step {
		WAIT_FOR_WORLD, PAUSE_SCREEN, MAIN_SETTINGS, CATEGORY_COLORS, DONE
	}

	private static Step step = Step.WAIT_FOR_WORLD;
	private static int ticksInStep = 0;

	private AutoPauseScreenshot() {
	}

	public static void register() {
		if (!Files.exists(TRIGGER_FILE)) {
			return;
		}

		ClientTickEvents.END_CLIENT_TICK.register(AutoPauseScreenshot::tick);
	}

	private static void tick(Minecraft client) {
		switch (step) {
			case WAIT_FOR_WORLD -> {
				Level level = client.level;
				if (level == null) {
					return;
				}
				client.setScreen(new PauseScreen(true));
				advance(Step.PAUSE_SCREEN);
			}
			case PAUSE_SCREEN -> afterDelay(client, "pause", () -> {
				client.setScreen(new ModSettingsScreen(null));
				advance(Step.MAIN_SETTINGS);
			});
			case MAIN_SETTINGS -> afterDelay(client, "main_settings", () -> {
				client.setScreen(new CategoryColorScreen(null));
				advance(Step.CATEGORY_COLORS);
			});
			case CATEGORY_COLORS -> afterDelay(client, "category_colors", () -> advance(Step.DONE));
			case DONE -> {
				ticksInStep++;
				if (ticksInStep > 10) {
					try {
						Files.deleteIfExists(TRIGGER_FILE);
					} catch (IOException e) {
						LOGGER.warn("Failed to delete auto-pause-screenshot trigger file", e);
					}
					client.stop();
				}
			}
		}
	}

	private static void afterDelay(Minecraft client, String label, Runnable next) {
		ticksInStep++;
		if (ticksInStep >= TICKS_PER_STEP) {
			Screenshot.grab(client.gameDirectory, client.getMainRenderTarget(), component -> LOGGER.info("AUTO_PAUSE_SCREENSHOT_DONE {} {}", label, component.getString()));
			next.run();
		}
	}

	private static void advance(Step next) {
		step = next;
		ticksInStep = 0;
	}
}
