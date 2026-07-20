package dev.spatialsubtitles.config;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import net.fabricmc.loader.api.FabricLoader;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.spatialsubtitles.SpatialSubtitlesClient;

public final class ModConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Logger LOGGER = LoggerFactory.getLogger(SpatialSubtitlesClient.MOD_ID);

	public static final ModConfig INSTANCE = load();

	public Set<String> enabledCategories = new LinkedHashSet<>(Set.of("HOSTILE", "NEUTRAL"));
	// Screen distance from the crosshair a sound's indicator sits at, interpolated between these
	// two based on how close the sound's real-world position is to its audible range limit.
	public float minRadius = 24.0F;
	public float maxRadius = 64.0F;
	public long fadeDurationMs = 3000L;
	public int maxIndicators = 16;
	public long hitFlashDurationMs = 400L;
	// World-space cutoff (in blocks, from the player): sounds further away than this never get an
	// indicator at all, regardless of how loud/audible the engine considers them. Independent from
	// minRadius/maxRadius, which only control where on screen an indicator that IS shown ends up.
	public float maxDetectionDistance = 64.0F;
	// NONE: only the colored chevron, no icon at all. ITEM_ONLY: item/spawn-egg (or sprite) icons,
	// never a head portrait. HEAD_ICONS (default): a cropped 2D mob portrait when available, falling
	// back to an item/egg otherwise - the original behavior. A separate enum (not a boolean) so a
	// third "no icon" option could be added without another parallel flag; a new field name (instead
	// of reusing the old "showHeadIcons" boolean) so old config files just ignore the stale key
	// instead of failing to parse against the new type.
	public IconDisplayMode iconDisplayMode = IconDisplayMode.HEAD_ICONS;

	public enum IconDisplayMode {
		NONE, ITEM_ONLY, HEAD_ICONS
	}
	// When true, an indicator's opacity also scales with how close the sound is (on top of the
	// existing age-based fade), between minProximityOpacity (at maxDetectionDistance) and
	// maxProximityOpacity (right next to the player).
	public boolean proximityOpacityEnabled = false;
	public float minProximityOpacity = 0.3F;
	public float maxProximityOpacity = 1.0F;
	// "Fixed": every indicator sits at exactly minRadius from the crosshair, regardless of distance
	// (maxRadius is unused/disabled). "Dynamic" (default): indicators are placed between minRadius
	// and maxRadius based on proximity, as before.
	public boolean fixedRadius = false;

	private static Path configPath() {
		return FabricLoader.getInstance().getConfigDir().resolve("spatial_subtitles.json");
	}

	private static ModConfig load() {
		Path path = configPath();
		if (Files.exists(path)) {
			try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
				ModConfig config = GSON.fromJson(reader, ModConfig.class);
				if (config != null) {
					return config;
				}
			} catch (IOException e) {
				LOGGER.warn("Failed to read {}, falling back to defaults", path, e);
			}
		}

		ModConfig defaults = new ModConfig();
		defaults.save();
		return defaults;
	}

	public void save() {
		Path path = configPath();
		try {
			Files.createDirectories(path.getParent());
			try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
				GSON.toJson(this, writer);
			}
		} catch (IOException e) {
			LOGGER.warn("Failed to write {}", path, e);
		}
	}
}
