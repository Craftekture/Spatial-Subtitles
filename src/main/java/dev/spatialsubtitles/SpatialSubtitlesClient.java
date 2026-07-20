package dev.spatialsubtitles;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;

import net.minecraft.resources.Identifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.spatialsubtitles.debug.AutoDumpIcons;
import dev.spatialsubtitles.debug.AutoPauseScreenshot;
import dev.spatialsubtitles.debug.IconContactSheetCommand;
import dev.spatialsubtitles.render.IndicatorRenderer;
import dev.spatialsubtitles.sound.SoundCaptureListener;

public class SpatialSubtitlesClient implements ClientModInitializer {
	public static final String MOD_ID = "spatial_subtitles";

	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitializeClient() {
		ClientLifecycleEvents.CLIENT_STARTED.register(
			client -> client.getSoundManager().addListener(SoundCaptureListener.INSTANCE)
		);

		HudElementRegistry.addLast(
			Identifier.fromNamespaceAndPath(MOD_ID, "sdi_overlay"),
			new IndicatorRenderer()
		);

		IconContactSheetCommand.register();
		AutoDumpIcons.register();
		AutoPauseScreenshot.register();

		LOGGER.info("Spatial Subtitles (SDI) initialized");
	}
}
