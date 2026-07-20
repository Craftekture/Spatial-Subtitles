package dev.spatialsubtitles.debug;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import javax.imageio.ImageIO;

import com.mojang.brigadier.context.CommandContext;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.spatialsubtitles.SpatialSubtitlesClient;
import dev.spatialsubtitles.icon.HeadIcon;
import dev.spatialsubtitles.icon.HeadIconResolver;

/**
 * Dev-only tool: "/sdi_dumpicons" renders every entity we've worked on into a single contact-sheet
 * PNG on disk, so the actual composited head icon can be inspected directly (by opening the file)
 * instead of relying on someone testing in-game and describing what they saw.
 */
public final class IconContactSheetCommand {
	private static final Logger LOGGER = LoggerFactory.getLogger(SpatialSubtitlesClient.MOD_ID);

	private static final int CELL_ICON_SIZE = 128;
	private static final int LABEL_HEIGHT = 16;
	private static final int PADDING = 8;
	private static final int COLUMNS = 8;

	// Every entity mentioned so far while chasing head-icon bugs, in no particular order.
	private static final List<String> ENTITY_IDS = List.of(
		"zombie", "skeleton", "wither_skeleton", "creeper", "piglin", "ender_dragon",
		"cow", "mooshroom", "pig", "chicken", "sheep", "goat", "wolf", "cat", "ocelot", "panda", "polar_bear",
		"iron_golem", "husk", "zombie_villager", "guardian", "elder_guardian", "piglin_brute", "zombified_piglin",
		"camel", "donkey", "horse", "mule", "skeleton_horse", "zombie_horse", "llama", "bee", "dolphin", "rabbit",
		"axolotl", "frog", "squid", "glow_squid", "nautilus", "zombie_nautilus", "tropical_fish", "tadpole",
		"allay", "sniffer", "copper_golem", "spider", "cave_spider", "breeze", "vex", "warden", "ravager",
		"magma_cube", "happy_ghast", "ghast", "endermite", "silverfish", "slime", "phantom", "parrot", "cod",
		"salmon", "turtle", "villager", "witch", "pufferfish", "drowned", "hoglin", "zoglin", "strider", "snow_golem",
		"armadillo", "creaking"
	);

	// Species that pick their skin from a data-driven variant registry (temperate/warm/cold, coat
	// pattern...) as of this version, rather than always using the same one texture.
	@SuppressWarnings("rawtypes")
	private static final Map<String, ResourceKey> VARIANT_REGISTRIES = Map.of(
		"chicken", Registries.CHICKEN_VARIANT,
		"cow", Registries.COW_VARIANT,
		"pig", Registries.PIG_VARIANT,
		"wolf", Registries.WOLF_VARIANT,
		"cat", Registries.CAT_VARIANT,
		"zombie_nautilus", Registries.ZOMBIE_NAUTILUS_VARIANT
	);

	private IconContactSheetCommand() {
	}

	public static void register() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) ->
			dispatcher.register(ClientCommands.literal("sdi_dumpicons").executes(IconContactSheetCommand::run))
		);
	}

	private static int run(CommandContext<FabricClientCommandSource> context) {
		Minecraft client = Minecraft.getInstance();
		Level level = client.level;
		if (level == null) {
			context.getSource().sendError(Component.literal("Not currently in a world."));
			return 0;
		}

		try {
			Path output = exportAll(level);
			context.getSource().sendFeedback(Component.literal("Exported icons to " + output));
			return 1;
		} catch (IOException e) {
			LOGGER.error("Failed to export icon contact sheet", e);
			context.getSource().sendError(Component.literal("Export failed: " + e.getMessage()));
			return 0;
		}
	}

	// Shared by both the chat command and the headless auto-trigger (see AutoDumpIcons).
	public static Path exportAll(Level level) throws IOException {
		exportEntityNameList();
		exportGeneratedHeads(level);

		int rows = (ENTITY_IDS.size() + COLUMNS - 1) / COLUMNS;
		int cellWidth = CELL_ICON_SIZE + PADDING * 2;
		int cellHeight = CELL_ICON_SIZE + LABEL_HEIGHT + PADDING * 2;

		BufferedImage sheet = new BufferedImage(cellWidth * COLUMNS, cellHeight * rows, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = sheet.createGraphics();
		g.setColor(new Color(40, 40, 40));
		g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
		g.setFont(g.getFont().deriveFont(Font.PLAIN, 10.0F));

		Map<Identifier, BufferedImage> textureCache = new HashMap<>();
		for (int index = 0; index < ENTITY_IDS.size(); index++) {
			int cellX = (index % COLUMNS) * cellWidth;
			int cellY = (index / COLUMNS) * cellHeight;
			renderCell(g, level, ENTITY_IDS.get(index), cellX, cellY, textureCache);
		}
		g.dispose();

		Path output = Path.of("spatial_subtitles_icons.png").toAbsolutePath();
		ImageIO.write(sheet, "png", output.toFile());
		return output;
	}

	// Returns false when this entity had no head icon to show (still falling back to an egg/item).
	private static boolean renderCell(Graphics2D g, Level level, String entityId, int cellX, int cellY, Map<Identifier, BufferedImage> textureCache) {
		int iconX = cellX + PADDING;
		int iconY = cellY + PADDING;
		g.setColor(new Color(70, 70, 70));
		g.fillRect(iconX, iconY, CELL_ICON_SIZE, CELL_ICON_SIZE);

		String status = null;
		boolean hasHeadIcon = false;
		try {
			Identifier id = Identifier.fromNamespaceAndPath("minecraft", entityId);
			EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);
			if (type == null) {
				status = "unknown entity id";
			} else {
				Entity entity = type.create(level, EntitySpawnReason.COMMAND);
				if (entity == null) {
					status = "create() returned null";
				} else {
					Optional<HeadIcon> headIcon = HeadIconResolver.resolve(entity, 0.0F);
					if (headIcon.isPresent()) {
						drawHeadIcon(g, headIcon.get(), iconX, iconY, CELL_ICON_SIZE, textureCache);
						hasHeadIcon = true;
					} else {
						status = "no head icon";
					}
				}
			}
		} catch (RuntimeException e) {
			LOGGER.warn("Failed to render debug icon for {}", entityId, e);
			status = "error: " + e.getClass().getSimpleName();
		}

		if (status != null) {
			g.setColor(Color.LIGHT_GRAY);
			g.drawString(status, iconX + 4, iconY + CELL_ICON_SIZE / 2);
		}

		g.setColor(Color.WHITE);
		g.drawString(entityId, cellX + PADDING, cellY + CELL_ICON_SIZE + PADDING + 12);

		return hasHeadIcon;
	}

	private static void drawHeadIcon(Graphics2D g, HeadIcon icon, int x, int y, int size, Map<Identifier, BufferedImage> textureCache) {
		BufferedImage texture = textureCache.computeIfAbsent(icon.texture(), IconContactSheetCommand::loadTexture);
		if (texture == null) {
			return;
		}

		for (HeadIcon.Layer layer : icon.layers()) {
			int srcX = clamp(Math.round(layer.u()), 0, texture.getWidth() - 1);
			int srcY = clamp(Math.round(layer.v()), 0, texture.getHeight() - 1);
			int srcWidth = clamp(Math.round(layer.width()), 1, texture.getWidth() - srcX);
			int srcHeight = clamp(Math.round(layer.height()), 1, texture.getHeight() - srcY);

			BufferedImage crop = texture.getSubimage(srcX, srcY, srcWidth, srcHeight);
			int destX = x + Math.round(layer.offsetXFraction() * size);
			int destY = y + Math.round(layer.offsetYFraction() * size);
			int destWidth = Math.max(1, Math.round(layer.widthFraction() * size));
			int destHeight = Math.max(1, Math.round(layer.heightFraction() * size));
			g.drawImage(crop, destX, destY, destWidth, destHeight, null);
		}
	}

	private static BufferedImage loadTexture(Identifier texture) {
		try (InputStream stream = Minecraft.getInstance().getResourceManager().open(texture)) {
			return ImageIO.read(stream);
		} catch (IOException e) {
			LOGGER.warn("Failed to load texture {} for icon dump", texture, e);
			return null;
		}
	}

	private static int clamp(int value, int min, int max) {
		return Math.max(min, Math.min(max, value));
	}

	// The full, authoritative list of vanilla entity ids (not just the ones in ENTITY_IDS above),
	// straight from the live registry - a plain reference so a custom head texture's filename can
	// be checked against it instead of guessed/mistyped by hand. Written next to the "Head
	// Textures" working folder (one level up from the game's own "run" working directory) rather
	// than into "run", since that's where it's actually useful to have open while making textures.
	private static void exportEntityNameList() throws IOException {
		List<String> ids = BuiltInRegistries.ENTITY_TYPE.keySet().stream()
			.map(Identifier::getPath)
			.sorted()
			.collect(Collectors.toCollection(ArrayList::new));

		StringBuilder text = new StringBuilder();
		text.append("Spatial Subtitles - noms d'entites valides pour les textures de tete\n");
		text.append("=====================================================================\n\n");
		text.append("Pour qu'une texture de tete personnalisee soit reconnue, le fichier PNG\n");
		text.append("doit etre depose dans :\n");
		text.append("  src/main/resources/assets/spatial_subtitles/textures/hud/heads/\n\n");
		text.append("et son nom doit etre EXACTEMENT l'un des identifiants ci-dessous suivi de\n");
		text.append(".png (tout en minuscules, underscores) - par exemple \"magma_cube.png\".\n");
		text.append("Ajoutez \"_baby\" avant le \".png\" pour une variante bebe (ex. \"horse_baby.png\") ;\n");
		text.append("sans ce fichier bebe, la version adulte sert aussi aux bebes.\n\n");
		text.append(ids.size()).append(" entites au total :\n\n");
		for (String id : ids) {
			text.append(id).append('\n');
		}

		Path output = Path.of("..", "Head Textures", "entity_names.txt").toAbsolutePath().normalize();
		Files.createDirectories(output.getParent());
		Files.writeString(output, text.toString(), StandardCharsets.UTF_8);
	}

	// Renders the auto-cropped/composited icon for every entity that doesn't already have a
	// hand-made override, at native (un-stretched, un-upscaled) pixel resolution, as a standalone
	// PNG named exactly like a custom override would be - so it can be dropped straight into
	// "textures/hud/heads/" as-is, or opened and touched up first, instead of drawing from scratch.
	// Entities that already have a custom file are skipped so this never clobbers hand-made work.
	private static int exportGeneratedHeads(Level level) throws IOException {
		Path outputDir = Path.of("..", "Head Textures", "Generated").toAbsolutePath().normalize();
		Files.createDirectories(outputDir);

		Map<Identifier, BufferedImage> textureCache = new HashMap<>();
		int exported = 0;
		for (Identifier id : BuiltInRegistries.ENTITY_TYPE.keySet()) {
			String path = id.getPath();
			ResourceKey<?> variantRegistryKey = VARIANT_REGISTRIES.get(path);
			if (variantRegistryKey != null) {
				exported += exportVariants(level, path, variantRegistryKey, outputDir, textureCache);
				continue;
			}

			Identifier customTexture = Identifier.fromNamespaceAndPath(SpatialSubtitlesClient.MOD_ID, "textures/hud/heads/" + path + ".png");
			if (Minecraft.getInstance().getResourceManager().getResource(customTexture).isPresent()) {
				continue;
			}

			try {
				EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);
				if (type == null) {
					continue;
				}

				Entity entity = type.create(level, EntitySpawnReason.COMMAND);
				if (entity == null) {
					continue;
				}

				Optional<HeadIcon> headIcon = HeadIconResolver.resolve(entity, 0.0F);
				if (headIcon.isEmpty()) {
					continue;
				}

				BufferedImage composed = composeAtNativeResolution(headIcon.get(), textureCache);
				if (composed == null) {
					continue;
				}

				ImageIO.write(composed, "png", outputDir.resolve(path + ".png").toFile());
				exported++;
			} catch (RuntimeException e) {
				LOGGER.warn("Failed to export generated head for {}", path, e);
			}
		}

		return exported;
	}

	// Exports one PNG per registered variant (e.g. "chicken_temperate.png", "chicken_warm.png",
	// "chicken_cold.png") instead of a single "chicken.png", since a fresh entity only ever gets one
	// (usually the default) variant assigned and would otherwise silently hide the others.
	@SuppressWarnings("unchecked")
	private static int exportVariants(Level level, String entityPath, ResourceKey<?> registryKey, Path outputDir, Map<Identifier, BufferedImage> textureCache) throws IOException {
		Identifier id = Identifier.fromNamespaceAndPath("minecraft", entityPath);
		EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getOptional(id).orElse(null);
		if (type == null) {
			return 0;
		}

		Registry<Object> registry;
		try {
			registry = (Registry<Object>) level.registryAccess().lookupOrThrow((ResourceKey<? extends Registry<Object>>) registryKey);
		} catch (RuntimeException e) {
			LOGGER.warn("No variant registry {} for {}", registryKey, entityPath, e);
			return 0;
		}

		int exported = 0;
		for (Map.Entry<ResourceKey<Object>, Object> entry : registry.entrySet()) {
			String variantPath = entry.getKey().identifier().getPath();
			String fileBase = entityPath + "_" + variantPath;

			Identifier customTexture = Identifier.fromNamespaceAndPath(SpatialSubtitlesClient.MOD_ID, "textures/hud/heads/" + fileBase + ".png");
			if (Minecraft.getInstance().getResourceManager().getResource(customTexture).isPresent()) {
				continue;
			}

			try {
				Entity entity = type.create(level, EntitySpawnReason.COMMAND);
				if (entity == null || !trySetVariant(entity, registry.wrapAsHolder(entry.getValue()))) {
					continue;
				}

				Optional<HeadIcon> headIcon = HeadIconResolver.resolve(entity, 0.0F);
				if (headIcon.isEmpty()) {
					continue;
				}

				BufferedImage composed = composeAtNativeResolution(headIcon.get(), textureCache);
				if (composed == null) {
					continue;
				}

				ImageIO.write(composed, "png", outputDir.resolve(fileBase + ".png").toFile());
				exported++;
			} catch (RuntimeException e) {
				LOGGER.warn("Failed to export variant {} for {}", variantPath, entityPath, e);
			}
		}

		return exported;
	}

	// setVariant(Holder<...>) is private on some species (pig, frog, wolf, cat) and public on
	// others (cow, chicken, zombie nautilus) - called reflectively so both cases are handled the
	// same way instead of needing a per-species accessor.
	private static boolean trySetVariant(Entity entity, Object holder) {
		for (Method method : entity.getClass().getDeclaredMethods()) {
			if (method.getName().equals("setVariant") && method.getParameterCount() == 1) {
				try {
					method.setAccessible(true);
					method.invoke(entity, holder);
					return true;
				} catch (ReflectiveOperationException e) {
					LOGGER.warn("Failed to set variant reflectively on {}", entity.getType(), e);
					return false;
				}
			}
		}
		return false;
	}

	// Unlike drawHeadIcon() (which stretches into a fixed-size square cell for the contact sheet),
	// this sizes the canvas off the biggest layer's own real pixel dimensions, so every layer ends
	// up close to its native scale instead of being blown up or squashed to fit a square.
	private static BufferedImage composeAtNativeResolution(HeadIcon icon, Map<Identifier, BufferedImage> textureCache) {
		HeadIcon.Layer dominant = null;
		float bestArea = -1.0F;
		for (HeadIcon.Layer layer : icon.layers()) {
			float area = layer.width() * layer.height();
			if (area > bestArea) {
				bestArea = area;
				dominant = layer;
			}
		}
		if (dominant == null) {
			return null;
		}

		int canvasWidth = Math.max(1, Math.round(dominant.width() / dominant.widthFraction()));
		int canvasHeight = Math.max(1, Math.round(dominant.height() / dominant.heightFraction()));

		BufferedImage texture = textureCache.computeIfAbsent(icon.texture(), IconContactSheetCommand::loadTexture);
		if (texture == null) {
			return null;
		}

		BufferedImage canvas = new BufferedImage(canvasWidth, canvasHeight, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = canvas.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
		for (HeadIcon.Layer layer : icon.layers()) {
			int srcX = clamp(Math.round(layer.u()), 0, texture.getWidth() - 1);
			int srcY = clamp(Math.round(layer.v()), 0, texture.getHeight() - 1);
			int srcWidth = clamp(Math.round(layer.width()), 1, texture.getWidth() - srcX);
			int srcHeight = clamp(Math.round(layer.height()), 1, texture.getHeight() - srcY);

			BufferedImage crop = texture.getSubimage(srcX, srcY, srcWidth, srcHeight);
			int destX = Math.round(layer.offsetXFraction() * canvasWidth);
			int destY = Math.round(layer.offsetYFraction() * canvasHeight);
			int destWidth = Math.max(1, Math.round(layer.widthFraction() * canvasWidth));
			int destHeight = Math.max(1, Math.round(layer.heightFraction() * canvasHeight));
			g.drawImage(crop, destX, destY, destWidth, destHeight, null);
		}
		g.dispose();

		return canvas;
	}
}
