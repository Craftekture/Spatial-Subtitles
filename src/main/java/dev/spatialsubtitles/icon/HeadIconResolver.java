package dev.spatialsubtitles.icon;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;

import javax.imageio.ImageIO;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.PoseStack.Pose;

import org.joml.Vector3f;
import org.joml.Vector3fc;

import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.level.Level;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.spatialsubtitles.SpatialSubtitlesClient;

/**
 * Crops the "head" part of a mob's own model and skin so its indicator can show a real 2D
 * portrait instead of a generic spawn egg. A face is frequently built from several separate cubes
 * (a main head box plus a nose, snout, beak, comb...), each with its own UV region, so the icon is
 * composited from every qualifying cube laid out at its real relative position rather than just
 * the single biggest one. Both caches below are render-thread only (no concurrent access, unlike
 * the sound capture side).
 */
public final class HeadIconResolver {
	private static final Logger LOGGER = LoggerFactory.getLogger(SpatialSubtitlesClient.MOD_ID);
	private static final String HEAD_PART_NAME = "head";

	// Parts matching any of these names (or nested under one) are never composited in, however
	// front-facing they are:
	// - "hat": the helmet/head-armor overlay every humanoid-based mob has, deliberately grown
	//   bigger than the real head box (CubeDeformation.extend) and centered right over the face -
	//   no geometric heuristic reliably tells it apart from a genuine facial feature.
	// - "ear"/"horn"/"tentacle": appendages that are typically rotated relative to the head and/or
	//   sized well beyond the main face box (a hoglin's horns are twice as tall as its whole head).
	//   We never rotate the drawn quad to match (the icon is a flat billboard), so a rotated part
	//   just renders as a crude axis-aligned block, and its size distorts the whole composite's
	//   bounding box, shrinking everything else down. Better left out entirely.
	private static final Set<String> EXCLUDED_PART_NAME_FRAGMENTS = Set.of("hat", "ear", "horn", "tentacle");

	// A few entities have size/pattern variants instead of one plain model layer (there is no
	// "PUFFERFISH" or "TROPICAL_FISH" field, only e.g. PUFFERFISH_MEDIUM) - point those at a
	// representative variant instead of failing the lookup entirely.
	private static final Map<String, String> MODEL_LAYER_ALIASES = Map.of(
		"pufferfish", "PUFFERFISH_MEDIUM",
		"tropical_fish", "TROPICAL_FISH_SMALL"
	);

	// Mobs with no part actually named "head" (or nothing recognizable as a face at all): point
	// each at the part that best stands in for one instead of always falling back to the egg.
	// "root" means the whole baked model - fine for these since none of them have a large
	// appendage left un-excluded (tentacles are dropped by name above).
	private static final Map<String, String> FACE_PART_NAME_OVERRIDES = Map.ofEntries(
		Map.entry("slime", "root"),
		Map.entry("magma_cube", "root"),
		Map.entry("silverfish", "root"),
		Map.entry("endermite", "root"),
		Map.entry("ghast", "root"),
		Map.entry("happy_ghast", "root"),
		Map.entry("squid", "body"),
		Map.entry("glow_squid", "body"),
		Map.entry("nautilus", "shell"),
		Map.entry("zombie_nautilus", "shell"),
		Map.entry("tadpole", "body"),
		Map.entry("strider", "body"),
		Map.entry("pufferfish", "body"),
		Map.entry("tropical_fish", "body")
	);

	// Mobs whose eyes/identifying features sit on the SIDE of the head rather than the front (most
	// quadrupeds, and fish) - a front crop only ever shows a nose/snout tip and never reads as
	// anything. Crop the west-facing side instead for these.
	private static final Set<String> PROFILE_VIEW_ENTITIES = Set.of(
		"horse", "donkey", "mule", "skeleton_horse", "zombie_horse", "camel", "llama",
		"goat", "cod", "salmon", "pufferfish", "tropical_fish", "parrot", "turtle", "dolphin"
	);

	// Hand-authored replacements for entities where the auto-cropped/composited model UV wasn't
	// good enough - these always win over the computed layout when present. There's no whitelist of
	// which entities have one: whatever's dropped in as "assets/spatial_subtitles/textures/hud/
	// heads/<entity id>.png" (or "<entity id>_baby.png" for baby entities, checked first) is picked
	// up automatically, so adding or replacing one of these is a plain file-drop with no code
	// change needed. A missing file for an entity is the common case, not an error.
	private static final String CUSTOM_HEAD_TEXTURE_PATH = "textures/hud/heads/";

	private static final Map<EntityType<?>, Optional<List<HeadLayout>>> HEAD_LAYOUT_CACHE = new HashMap<>();
	private static final Map<Identifier, Optional<int[]>> TEXTURE_SIZE_CACHE = new HashMap<>();
	private static final Map<String, Optional<HeadIcon>> CUSTOM_HEAD_ICON_CACHE = new HashMap<>();

	// A handful of species (chicken, cow, pig, wolf, cat, zombie nautilus as of this version) pick
	// their skin from a data-driven variant registry (temperate/warm/cold, coat pattern...) instead
	// of always using the same one texture. Their own "getVariant()" getter is private on some of
	// them, so it's read reflectively here rather than needing a per-species accessor; the result is
	// cached per entity CLASS (not per instance) since the reflective lookup itself never changes.
	private static final Map<Class<?>, Optional<Method>> VARIANT_GETTER_CACHE = new HashMap<>();

	private HeadIconResolver() {
	}

	public static Optional<HeadIcon> resolve(Level level, int entityId, float partialTick) {
		Entity entity = level.getEntity(entityId);
		if (entity == null) {
			return Optional.empty();
		}

		return resolve(entity, partialTick);
	}

	// Split out from the (Level, entityId) overload above so debug tooling can resolve an icon for
	// an Entity instance that was never actually added to a level (e.g. a throwaway instance
	// created purely to preview what every entity's icon looks like).
	public static Optional<HeadIcon> resolve(Entity entity, float partialTick) {
		Optional<HeadIcon> custom = resolveCustomOverride(entity);
		if (custom.isPresent()) {
			return custom;
		}

		Optional<List<HeadLayout>> layout = HEAD_LAYOUT_CACHE.computeIfAbsent(entity.getType(), HeadIconResolver::computeHeadLayout);
		if (layout.isEmpty()) {
			return Optional.empty();
		}

		Identifier texture = textureOf(entity, partialTick);
		if (texture == null) {
			return Optional.empty();
		}

		Optional<int[]> size = TEXTURE_SIZE_CACHE.computeIfAbsent(texture, HeadIconResolver::readTextureSize);
		if (size.isEmpty()) {
			return Optional.empty();
		}

		int texWidth = size.get()[0];
		int texHeight = size.get()[1];

		List<HeadIcon.Layer> layers = new ArrayList<>(layout.get().size());
		for (HeadLayout part : layout.get()) {
			layers.add(new HeadIcon.Layer(
				part.minU() * texWidth,
				part.minV() * texHeight,
				(part.maxU() - part.minU()) * texWidth,
				(part.maxV() - part.minV()) * texHeight,
				part.offsetXFraction(),
				part.offsetYFraction(),
				part.widthFraction(),
				part.heightFraction()
			));
		}

		return Optional.of(new HeadIcon(texture, texWidth, texHeight, layers));
	}

	private static Optional<HeadIcon> resolveCustomOverride(Entity entity) {
		Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
		if (id == null) {
			return Optional.empty();
		}

		String basePath = id.getPath();
		boolean isBaby = entity instanceof LivingEntity livingEntity && livingEntity.isBaby();

		Optional<String> variantPath = tryGetVariantPath(entity);
		if (variantPath.isPresent()) {
			String variantBase = basePath + "_" + variantPath.get();
			if (isBaby) {
				Optional<HeadIcon> variantBabyIcon = CUSTOM_HEAD_ICON_CACHE.computeIfAbsent(variantBase + "_baby", HeadIconResolver::loadCustomHeadIcon);
				if (variantBabyIcon.isPresent()) {
					return variantBabyIcon;
				}
			}

			Optional<HeadIcon> variantIcon = CUSTOM_HEAD_ICON_CACHE.computeIfAbsent(variantBase, HeadIconResolver::loadCustomHeadIcon);
			if (variantIcon.isPresent()) {
				return variantIcon;
			}
		}

		if (isBaby) {
			Optional<HeadIcon> babyIcon = CUSTOM_HEAD_ICON_CACHE.computeIfAbsent(basePath + "_baby", HeadIconResolver::loadCustomHeadIcon);
			if (babyIcon.isPresent()) {
				return babyIcon;
			}
		}

		return CUSTOM_HEAD_ICON_CACHE.computeIfAbsent(basePath, HeadIconResolver::loadCustomHeadIcon);
	}

	// A few species (chicken, cow, pig, wolf, cat, zombie nautilus as of this version) expose their
	// current skin variant via a "getVariant()" returning Holder<SomeVariant> - private on some of
	// them, so it's called reflectively rather than needing a per-species accessor. Others (fox,
	// mooshroom) predate that registry-based system and still return a plain enum instead. Either
	// way this returns the variant's own path/name (e.g. "warm", "snow") so a matching
	// "<entity>_<variant>.png" override can be checked before falling back to the plain per-species
	// one. Bees are a special case entirely: "angry"/"has nectar" are two independent flags, not a
	// single variant, so they're combined into a synthetic path here instead.
	private static Optional<String> tryGetVariantPath(Entity entity) {
		if (entity instanceof Bee bee) {
			return beeVariantPath(bee);
		}

		Optional<Method> getter = VARIANT_GETTER_CACHE.computeIfAbsent(entity.getClass(), HeadIconResolver::findVariantGetter);
		if (getter.isEmpty()) {
			return Optional.empty();
		}

		try {
			Object result = getter.get().invoke(entity);
			if (result instanceof Holder<?> holder) {
				return holder.unwrapKey().map(key -> key.identifier().getPath());
			}
			if (result instanceof Enum<?> enumValue) {
				return Optional.of(enumValue.name().toLowerCase(Locale.ROOT));
			}
		} catch (ReflectiveOperationException e) {
			LOGGER.warn("Failed to read variant for {}", entity.getType(), e);
		}

		return Optional.empty();
	}

	private static Optional<String> beeVariantPath(Bee bee) {
		boolean angry = ((NeutralMob) bee).isAngry();
		boolean nectar = bee.hasNectar();
		if (angry && nectar) {
			return Optional.of("angry_nectar");
		}
		if (angry) {
			return Optional.of("angry");
		}
		if (nectar) {
			return Optional.of("nectar");
		}
		return Optional.empty();
	}

	private static Optional<Method> findVariantGetter(Class<?> entityClass) {
		for (Method method : entityClass.getDeclaredMethods()) {
			if (method.getName().equals("getVariant") && method.getParameterCount() == 0) {
				method.setAccessible(true);
				return Optional.of(method);
			}
		}
		return Optional.empty();
	}

	private static Optional<HeadIcon> loadCustomHeadIcon(String key) {
		Identifier texture = Identifier.fromNamespaceAndPath(SpatialSubtitlesClient.MOD_ID, CUSTOM_HEAD_TEXTURE_PATH + key + ".png");
		// getResource() (unlike open()) returns an empty Optional instead of throwing for a missing
		// file - most entities have no custom texture at all, so that has to be a quiet, cheap miss
		// rather than a logged warning every time.
		if (Minecraft.getInstance().getResourceManager().getResource(texture).isEmpty()) {
			return Optional.empty();
		}

		Optional<int[]> size = readTextureSize(texture);
		if (size.isEmpty()) {
			return Optional.empty();
		}

		int width = size.get()[0];
		int height = size.get()[1];

		// These are hand-authored at whatever aspect ratio actually suits the mob (e.g. warden.png
		// is 36x19, axolotl.png 14x8) - stretching them to fill the square icon 1:1 would squash them
		// out of shape, so fit them within the square instead (like CSS "object-fit: contain"),
		// centered on whichever axis has slack.
		float widthFraction = 1.0F;
		float heightFraction = 1.0F;
		float offsetXFraction = 0.0F;
		float offsetYFraction = 0.0F;
		if (width > height) {
			heightFraction = (float) height / width;
			offsetYFraction = (1.0F - heightFraction) / 2.0F;
		} else if (height > width) {
			widthFraction = (float) width / height;
			offsetXFraction = (1.0F - widthFraction) / 2.0F;
		}

		HeadIcon.Layer layer = new HeadIcon.Layer(0.0F, 0.0F, width, height, offsetXFraction, offsetYFraction, widthFraction, heightFraction);
		return Optional.of(new HeadIcon(texture, width, height, List.of(layer)));
	}

	private static Optional<List<HeadLayout>> computeHeadLayout(EntityType<?> type) {
		try {
			Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(type);
			if (id == null) {
				return Optional.empty();
			}

			String fieldName = MODEL_LAYER_ALIASES.getOrDefault(id.getPath(), id.getPath().toUpperCase(Locale.ROOT));
			Field field = ModelLayers.class.getField(fieldName);
			Object value = field.get(null);
			if (!(value instanceof ModelLayerLocation location)) {
				return Optional.empty();
			}

			ModelPart root = Minecraft.getInstance().getEntityModels().bakeLayer(location);
			// getChild() only checks direct children; several mobs (axolotl, frog, ravager, sniffer,
			// warden, copper golem, breeze...) nest "head" under an intermediate part like "body" or
			// "neck" instead of hanging it straight off the root, so a direct lookup would always miss
			// and fall back to the spawn egg. createPartLookup() flattens every named part in the tree
			// regardless of depth ("root" resolves to the part createPartLookup() was called on, i.e.
			// the whole baked model, which is also how FACE_PART_NAME_OVERRIDES's "root" entries work).
			String partName = FACE_PART_NAME_OVERRIDES.getOrDefault(id.getPath(), HEAD_PART_NAME);
			ModelPart head = root.createPartLookup().apply(partName);
			if (head == null) {
				return Optional.empty();
			}

			boolean profileView = PROFILE_VIEW_ENTITIES.contains(id.getPath());
			List<CubeFace> faces = frontFacingFaces(head, profileView);
			if (faces.isEmpty()) {
				return Optional.empty();
			}

			float unionMinX = Float.MAX_VALUE;
			float unionMinY = Float.MAX_VALUE;
			float unionMaxX = -Float.MAX_VALUE;
			float unionMaxY = -Float.MAX_VALUE;
			for (CubeFace face : faces) {
				unionMinX = Math.min(unionMinX, face.minX());
				unionMinY = Math.min(unionMinY, face.minY());
				unionMaxX = Math.max(unionMaxX, face.maxX());
				unionMaxY = Math.max(unionMaxY, face.maxY());
			}

			float unionWidth = unionMaxX - unionMinX;
			float unionHeight = unionMaxY - unionMinY;
			if (unionWidth <= 0.0F || unionHeight <= 0.0F) {
				return Optional.empty();
			}

			List<HeadLayout> layout = new ArrayList<>(faces.size());
			for (CubeFace face : faces) {
				layout.add(new HeadLayout(
					face.minU(), face.minV(), face.maxU(), face.maxV(),
					(face.minX() - unionMinX) / unionWidth,
					(face.minY() - unionMinY) / unionHeight,
					(face.maxX() - face.minX()) / unionWidth,
					(face.maxY() - face.minY()) / unionHeight
				));
			}

			return Optional.of(layout);
		} catch (ReflectiveOperationException | NoSuchElementException e) {
			return Optional.empty();
		}
	}

	// Collects every qualifying front-facing (or, for profile-view mobs, side-facing) cube
	// belonging to the head part itself or any of its descendants (a nose, a snout, a beak, a
	// comb...), at any depth, except excluded appendages - so the composited icon reconstructs the
	// face the same way the model itself is actually built.
	private static List<CubeFace> frontFacingFaces(ModelPart head, boolean profileView) {
		List<CubeFace> faces = new ArrayList<>();
		head.visit(new PoseStack(), (pose, path, cubeIndex, cube) -> {
			if (isExcluded(path)) {
				return;
			}
			for (ModelPart.Polygon polygon : cube.polygons) {
				if (isFrontFacing(polygon.normal(), profileView)) {
					faces.add(toCubeFace(pose, polygon, profileView));
				}
			}
		});
		return faces;
	}

	private static boolean isExcluded(String path) {
		for (String segment : path.split("/")) {
			for (String fragment : EXCLUDED_PART_NAME_FRAGMENTS) {
				if (segment.contains(fragment)) {
					return true;
				}
			}
		}
		return false;
	}

	private static CubeFace toCubeFace(Pose pose, ModelPart.Polygon polygon, boolean profileView) {
		float minU = 1.0F;
		float minV = 1.0F;
		float maxU = 0.0F;
		float maxV = 0.0F;
		float minX = Float.MAX_VALUE;
		float minY = Float.MAX_VALUE;
		float maxX = -Float.MAX_VALUE;
		float maxY = -Float.MAX_VALUE;

		Vector3f scratch = new Vector3f();
		for (ModelPart.Vertex vertex : polygon.vertices()) {
			minU = Math.min(minU, vertex.u());
			minV = Math.min(minV, vertex.v());
			maxU = Math.max(maxU, vertex.u());
			maxV = Math.max(maxV, vertex.v());

			// Positions are transformed by the accumulated pose (translation/rotation of the cube's
			// own part and every ancestor down to "head") so a rotated or offset part - like a
			// hoglin's tilted snout, or an ear set off to the side - lands in its true relative spot
			// instead of always at the cube's own untransformed local origin. Looking at the model
			// from the front, model +X is screen-right and model +Y is screen-down (no flips needed).
			// Looking from the west side instead, the axis that ends up running left-to-right on
			// screen is -Z (derived from screen_right = up x forward with forward = +X), Y is still
			// screen-down either way.
			Vector3f world = pose.pose().transformPosition(vertex.worldX(), vertex.worldY(), vertex.worldZ(), scratch);
			float planeX = profileView ? -world.z() : world.x();
			float planeY = world.y();
			minX = Math.min(minX, planeX);
			minY = Math.min(minY, planeY);
			maxX = Math.max(maxX, planeX);
			maxY = Math.max(maxY, planeY);
		}

		return new CubeFace(minU, minV, maxU, maxV, minX, minY, maxX, maxY);
	}

	// The head cube's "front" face is modeled facing local NORTH across every vanilla model
	// (that's where the box-UV layout places the face texture); this holds regardless of mirroring
	// since mirroring only flips the east/west faces, never north/south. For mobs whose identifying
	// feature (an eye, usually) sits on the side instead, WEST is used - either side is equally
	// valid since both are painted with real texture data, just for opposite cheeks.
	private static boolean isFrontFacing(Vector3fc normal, boolean profileView) {
		return profileView ? normal.x() < -0.5F : normal.z() < -0.5F;
	}

	private static Identifier textureOf(Entity entity, float partialTick) {
		try {
			EntityRenderDispatcher dispatcher = Minecraft.getInstance().getEntityRenderDispatcher();
			EntityRenderer<?, ?> renderer = dispatcher.getRenderer(entity);
			// getTextureLocation only exists on LivingEntityRenderer, not the base EntityRenderer;
			// every mob with a "head" part is a living entity, so this covers our use case.
			if (renderer instanceof LivingEntityRenderer<?, ?, ?> livingRenderer) {
				return textureOfLiving(livingRenderer, entity, partialTick);
			}

			return null;
		} catch (RuntimeException e) {
			return null;
		}
	}

	@SuppressWarnings("unchecked")
	private static <T extends LivingEntity, S extends LivingEntityRenderState> Identifier textureOfLiving(
		LivingEntityRenderer<T, S, ?> renderer, Entity entity, float partialTick
	) {
		S state = renderer.createRenderState((T) entity, partialTick);
		return renderer.getTextureLocation(state);
	}

	private static Optional<int[]> readTextureSize(Identifier texture) {
		try (InputStream stream = Minecraft.getInstance().getResourceManager().open(texture)) {
			java.awt.image.BufferedImage image = ImageIO.read(stream);
			if (image == null) {
				return Optional.empty();
			}

			return Optional.of(new int[] {image.getWidth(), image.getHeight()});
		} catch (IOException e) {
			LOGGER.warn("Failed to read texture size for {}", texture, e);
			return Optional.empty();
		}
	}

	// A single front-facing cube's UV rect (normalized 0..1, still texture-nominal-size relative)
	// alongside its position rect in head-local space (block units) after the accumulated pose.
	private record CubeFace(float minU, float minV, float maxU, float maxV, float minX, float minY, float maxX, float maxY) {
	}

	// Pre-computed, texture-pixel-independent layout for one composited layer: its own UV rect
	// (still a 0..1 fraction, multiplied by the real texture's pixel size at resolve() time) and
	// its position/size as a fraction of the whole head's bounding box.
	private record HeadLayout(
		float minU, float minV, float maxU, float maxV,
		float offsetXFraction, float offsetYFraction, float widthFraction, float heightFraction
	) {
	}
}
