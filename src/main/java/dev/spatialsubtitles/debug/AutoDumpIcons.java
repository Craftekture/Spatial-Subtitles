package dev.spatialsubtitles.debug;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.spatialsubtitles.SpatialSubtitlesClient;

/**
 * Headless dev aid: when a "autodumpicons.trigger" marker file exists next to the game's working
 * directory, exports the icon contact sheet as soon as a world finishes loading, then exits - so
 * the sheet can be generated from an automated run with no manual chat command or keyboard/mouse
 * input needed. A file marker (rather than a system property) is used because it's trivial to
 * create from outside the JVM before launch, without fighting the run task's argument plumbing.
 */
public final class AutoDumpIcons {
	private static final Logger LOGGER = LoggerFactory.getLogger(SpatialSubtitlesClient.MOD_ID);
	private static final Path TRIGGER_FILE = Path.of("autodumpicons.trigger");
	private static boolean done = false;

	private AutoDumpIcons() {
	}

	public static void register() {
		if (!Files.exists(TRIGGER_FILE)) {
			return;
		}

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (done) {
				return;
			}

			Level level = client.level;
			if (level == null) {
				return;
			}

			done = true;
			try {
				var output = IconContactSheetCommand.exportAll(level);
				LOGGER.info("AUTO_DUMP_ICONS_DONE {}", output);
			} catch (IOException e) {
				LOGGER.error("AUTO_DUMP_ICONS_FAILED", e);
			} finally {
				try {
					Files.deleteIfExists(TRIGGER_FILE);
				} catch (IOException e) {
					LOGGER.warn("Failed to delete auto-dump-icons trigger file", e);
				}
				client.stop();
			}
		});
	}
}
