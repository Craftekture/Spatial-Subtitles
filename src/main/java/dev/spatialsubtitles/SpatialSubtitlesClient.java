package dev.spatialsubtitles;

import net.fabricmc.api.ClientModInitializer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class SpatialSubtitlesClient implements ClientModInitializer {
	public static final String MOD_ID = "spatial_subtitles";

	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitializeClient() {
		LOGGER.info("Spatial Subtitles (SDI) initialized");
	}
}
