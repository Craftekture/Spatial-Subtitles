package dev.spatialsubtitles.render;

import java.util.Optional;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;

import dev.spatialsubtitles.SpatialSubtitlesClient;
import dev.spatialsubtitles.config.ModConfig;
import dev.spatialsubtitles.icon.HeadIcon;
import dev.spatialsubtitles.icon.HeadIconResolver;
import dev.spatialsubtitles.icon.IconResolver;
import dev.spatialsubtitles.rules.ColorRule;
import dev.spatialsubtitles.rules.RuleEngine;
import dev.spatialsubtitles.sound.CapturedSound;
import dev.spatialsubtitles.sound.SoundCaptureListener;

public final class IndicatorRenderer implements HudElement {
	private static final Identifier INDICATOR_TEXTURE = Identifier.fromNamespaceAndPath(SpatialSubtitlesClient.MOD_ID, "textures/hud/indicator.png");
	private static final int INDICATOR_TEXTURE_SIZE = 64;
	private static final int INDICATOR_DISPLAY_SIZE = 20;
	private static final float ICON_RADIUS_OFFSET = 14.0F;
	private static final int ICON_SIZE = 16;
	private static final float HIT_FLASH_MIN_SIZE = 3.0F;
	private static final float HIT_FLASH_MAX_SIZE = 12.0F;
	// Item/spawn-egg icons can't be alpha-blended (see drawIndicator), so they shrink toward this
	// fraction of their full size instead as a stand-in for fading out - never all the way to 0 so
	// they don't flicker out of existence at a glance.
	private static final float ITEM_MIN_SCALE = 0.35F;

	// Closer sounds render bigger and nearer the crosshair; sounds near the edge of their
	// audible range render smaller and further out, giving a sense of distance alongside direction.
	private static final float MIN_SIZE_SCALE = 0.75F;
	private static final float MAX_SIZE_SCALE = 1.25F;

	// Indicators fade in quickly, hold at full opacity for most of their life, then ease out
	// (slow at first, accelerating) toward the end.
	private static final long FADE_IN_DURATION_MS = 80L;
	private static final float FADE_HOLD_FRACTION = 0.7F;

	// Most one-off entity sounds (ambient, step...) never carry a source entity - the server
	// sends them as a bare position. As a best-effort guess, look for the nearest real entity
	// around that position (of the expected species, when the sound name implies one) and use
	// its actual model/skin for a real 2D head icon instead of a generic spawn egg or item.
	private static final double NEARBY_ENTITY_SEARCH_RADIUS = 6.0;

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
		LocalPlayer player = Minecraft.getInstance().player;
		if (player == null) {
			return;
		}

		ModConfig config = ModConfig.INSTANCE;
		Level level = player.level();

		float partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
		Vec3 playerPos = player.getPosition(partialTick);
		float playerYaw = player.getYRot(partialTick);

		int centerX = graphics.guiWidth() / 2;
		int centerY = graphics.guiHeight() / 2;

		long now = System.currentTimeMillis();
		int drawn = 0;
		for (CapturedSound sound : SoundCaptureListener.INSTANCE.pruneAndGet(config.fadeDurationMs)) {
			if (drawn >= config.maxIndicators) {
				break;
			}

			if (distanceTo(playerPos, sound) > config.maxDetectionDistance) {
				continue;
			}

			long age = now - sound.timestamp();
			double bearing = DirectionMath.relativeBearingRadians(
				playerPos.x(), playerPos.z(), playerYaw, sound.x(), sound.z()
			);
			float proximity = proximityFactor(playerPos, sound);
			float screenRadius = screenRadiusFor(config, proximity);
			float sizeScale = MAX_SIZE_SCALE - (MAX_SIZE_SCALE - MIN_SIZE_SCALE) * proximity;

			ColorRule rule = RuleEngine.INSTANCE.match(sound.category(), sound.soundId());
			int baseColor = rule != null ? RuleEngine.parseColor(rule.color, 0xFFCCCCCC) : 0xFFCCCCCC;
			float alpha = easedAlpha(age, config.fadeDurationMs) * proximityOpacity(config, proximity);
			int color = withAlpha(baseColor, alpha);

			boolean iconsEnabled = config.iconDisplayMode != ModConfig.IconDisplayMode.NONE;
			boolean headIconsEnabled = config.iconDisplayMode == ModConfig.IconDisplayMode.HEAD_ICONS;

			Identifier spriteIcon = iconsEnabled ? IconResolver.resolveSprite(sound.soundId()).orElse(null) : null;

			int effectiveEntityId = sound.entityId();
			if (headIconsEnabled && spriteIcon == null && effectiveEntityId == CapturedSound.NO_ENTITY) {
				// Footsteps are broadcast as a bare "block.<material>.step" (the walker's identity
				// isn't in the sound id at all - grass/wood/sand step sounds are shared by every
				// entity, including the player), so they need the same any-nearby-entity search as
				// "entity.generic.*" sounds, or they'd always show the block's own icon (e.g. grass)
				// instead of whatever actually walked there.
				boolean generic = isGenericFamily(sound.soundId()) || isBlockFootstep(sound.soundId());
				Optional<EntityType<?>> expectedType = generic ? Optional.empty() : IconResolver.resolveEntityType(sound.soundId());
				if (generic || expectedType.isPresent()) {
					Entity nearby = findNearestEntity(level, sound.x(), sound.y(), sound.z(), expectedType.orElse(null));
					if (nearby != null) {
						effectiveEntityId = nearby.getId();
						SoundCaptureListener.INSTANCE.rememberResolvedEntity(sound, effectiveEntityId);
					}
				}
			}

			HeadIcon headIcon = headIconsEnabled && spriteIcon == null && effectiveEntityId != CapturedSound.NO_ENTITY
				? HeadIconResolver.resolve(level, effectiveEntityId, partialTick).orElse(null)
				: null;
			ItemStack itemIcon = iconsEnabled && spriteIcon == null && headIcon == null ? resolveIcon(rule, sound) : null;

			drawIndicator(graphics, centerX, centerY, bearing, screenRadius, sizeScale, color, alpha, itemIcon, headIcon, spriteIcon);
			drawn++;
		}

		for (CapturedSound hit : SoundCaptureListener.INSTANCE.pruneAndGetHitFlashes(config.hitFlashDurationMs)) {
			if (distanceTo(playerPos, hit) > config.maxDetectionDistance) {
				continue;
			}

			long age = now - hit.timestamp();
			double bearing = DirectionMath.relativeBearingRadians(
				playerPos.x(), playerPos.z(), playerYaw, hit.x(), hit.z()
			);
			float proximity = proximityFactor(playerPos, hit);
			float screenRadius = screenRadiusFor(config, proximity);

			ColorRule rule = RuleEngine.INSTANCE.match(hit.category(), hit.soundId());
			int baseColor = rule != null ? RuleEngine.parseColor(rule.color, 0xFFCCCCCC) : 0xFFCCCCCC;

			float progress = Math.min(1.0F, (float) age / config.hitFlashDurationMs);
			int color = withAlpha(baseColor, (1.0F - progress) * proximityOpacity(config, proximity));

			drawHitFlash(graphics, centerX, centerY, bearing, screenRadius, color, progress);
		}
	}

	private static void drawIndicator(GuiGraphicsExtractor graphics, int centerX, int centerY, double bearing, float radius, float scale, int color, float alpha, ItemStack itemIcon, HeadIcon headIcon, Identifier spriteIcon) {
		// A compass bearing (0 = ahead, 90 = right) maps to screen coords rotated -90 from standard trig (0 = right).
		double displayAngle = bearing - Math.PI / 2.0;
		double dirX = Math.cos(displayAngle);
		double dirY = Math.sin(displayAngle);

		float originX = centerX + (float) (radius * dirX);
		float originY = centerY + (float) (radius * dirY);

		int displaySize = Math.round(INDICATOR_DISPLAY_SIZE * scale);
		int half = displaySize / 2;

		graphics.pose().pushMatrix();
		graphics.pose().translate(originX, originY);
		graphics.pose().rotate((float) displayAngle);
		graphics.blit(
			RenderPipelines.GUI_TEXTURED,
			INDICATOR_TEXTURE,
			-half, -half,
			0.0F, 0.0F,
			displaySize, displaySize,
			INDICATOR_TEXTURE_SIZE, INDICATOR_TEXTURE_SIZE,
			INDICATOR_TEXTURE_SIZE, INDICATOR_TEXTURE_SIZE,
			color
		);
		graphics.pose().popMatrix();

		int iconX = Math.round(centerX + (radius - ICON_RADIUS_OFFSET) * (float) dirX) - ICON_SIZE / 2;
		int iconY = Math.round(centerY + (radius - ICON_RADIUS_OFFSET) * (float) dirY) - ICON_SIZE / 2;

		if (spriteIcon != null) {
			graphics.blitSprite(RenderPipelines.GUI_TEXTURED, spriteIcon, iconX, iconY, ICON_SIZE, ICON_SIZE, withAlpha(0xFFFFFF, alpha));
		} else if (headIcon != null) {
			// A face is often built from several cubes (a main head box plus a nose, snout, beak...),
			// each cropped from its own UV region; draw every layer at its real relative position/size
			// within the icon square instead of picking only the single biggest one.
			int tint = withAlpha(0xFFFFFF, alpha);
			for (HeadIcon.Layer layer : headIcon.layers()) {
				int layerX = iconX + Math.round(layer.offsetXFraction() * ICON_SIZE);
				int layerY = iconY + Math.round(layer.offsetYFraction() * ICON_SIZE);
				int layerWidth = Math.max(1, Math.round(layer.widthFraction() * ICON_SIZE));
				int layerHeight = Math.max(1, Math.round(layer.heightFraction() * ICON_SIZE));
				graphics.blit(
					RenderPipelines.GUI_TEXTURED,
					headIcon.texture(),
					layerX, layerY,
					layer.u(), layer.v(),
					layerWidth, layerHeight,
					Math.round(layer.width()), Math.round(layer.height()),
					headIcon.textureWidth(), headIcon.textureHeight(),
					tint
				);
			}
		} else if (itemIcon != null) {
			// Item/spawn-egg rendering has no alpha/tint parameter in this API at all (it goes through
			// the full 3D item renderer, not a simple texture blit), so true transparency isn't
			// possible here - shrinking the icon as alpha drops is the closest visual equivalent to a
			// fade.
			float itemScale = ITEM_MIN_SCALE + (1.0F - ITEM_MIN_SCALE) * Math.max(0.0F, Math.min(1.0F, alpha));
			int centerIconX = iconX + ICON_SIZE / 2;
			int centerIconY = iconY + ICON_SIZE / 2;
			graphics.pose().pushMatrix();
			graphics.pose().translate(centerIconX, centerIconY);
			graphics.pose().scale(itemScale, itemScale);
			graphics.item(itemIcon, -ICON_SIZE / 2, -ICON_SIZE / 2);
			graphics.pose().popMatrix();
		}
	}

	private static void drawHitFlash(GuiGraphicsExtractor graphics, int centerX, int centerY, double bearing, float radius, int color, float progress) {
		double displayAngle = bearing - Math.PI / 2.0;
		float originX = centerX + (float) (radius * Math.cos(displayAngle));
		float originY = centerY + (float) (radius * Math.sin(displayAngle));

		float size = HIT_FLASH_MIN_SIZE + (HIT_FLASH_MAX_SIZE - HIT_FLASH_MIN_SIZE) * progress;
		int half = Math.round(size / 2.0F);

		graphics.pose().pushMatrix();
		graphics.pose().translate(originX, originY);
		graphics.pose().rotate((float) (Math.PI / 4.0));
		graphics.fill(-half, -half, half, half, color);
		graphics.pose().popMatrix();
	}

	private static boolean isGenericFamily(Identifier soundId) {
		String path = soundId.getPath();
		return path.startsWith("entity.generic.");
	}

	private static boolean isBlockFootstep(Identifier soundId) {
		String path = soundId.getPath();
		return path.startsWith("block.") && path.endsWith(".step");
	}

	// "Fixed" mode pins every indicator at minRadius (maxRadius is unused/disabled in that mode);
	// "Dynamic" (default) is the original proximity-interpolated placement.
	private static float screenRadiusFor(ModConfig config, float proximity) {
		if (config.fixedRadius) {
			return config.minRadius;
		}
		return config.minRadius + (config.maxRadius - config.minRadius) * proximity;
	}

	// proximity is 0 at point-blank range and 1 at the sound's audible limit, so closer sounds get
	// the higher (max) opacity and distant ones fade toward the lower (min) opacity. A no-op
	// multiplier of 1.0 when the feature is off, so it composes cleanly with the age-based fade.
	private static float proximityOpacity(ModConfig config, float proximity) {
		if (!config.proximityOpacityEnabled) {
			return 1.0F;
		}
		return config.maxProximityOpacity - (config.maxProximityOpacity - config.minProximityOpacity) * proximity;
	}

	private static Entity findNearestEntity(Level level, double x, double y, double z, EntityType<?> requiredType) {
		double radius = NEARBY_ENTITY_SEARCH_RADIUS;
		AABB box = new AABB(x - radius, y - radius, z - radius, x + radius, y + radius, z + radius);

		Entity nearest = null;
		double nearestDistanceSq = Double.MAX_VALUE;
		for (Entity candidate : level.getEntities((Entity) null, box, entity -> matchesRequiredType(entity.getType(), requiredType))) {
			double distanceSq = candidate.position().distanceToSqr(x, y, z);
			if (distanceSq < nearestDistanceSq) {
				nearestDistanceSq = distanceSq;
				nearest = candidate;
			}
		}
		return nearest;
	}

	// MushroomCow extends the same base class as Cow and never overrides its sound methods, so it
	// literally fires "entity.cow.*" sound IDs; a nearby mooshroom must count as a match when we're
	// searching for a cow, or a mooshroom's ambient/hurt sounds would never resolve to any entity.
	private static boolean matchesRequiredType(EntityType<?> candidateType, EntityType<?> requiredType) {
		if (requiredType == null) {
			return true;
		}
		if (candidateType == requiredType) {
			return true;
		}
		return requiredType == EntityType.COW && candidateType == EntityType.MOOSHROOM;
	}

	private static double distanceTo(Vec3 playerPos, CapturedSound sound) {
		double dx = sound.x() - playerPos.x();
		double dy = sound.y() - playerPos.y();
		double dz = sound.z() - playerPos.z();
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	private static float proximityFactor(Vec3 playerPos, CapturedSound sound) {
		float range = sound.range();
		if (Float.isInfinite(range) || range <= 0.0F) {
			return 0.0F;
		}

		return (float) Math.max(0.0, Math.min(1.0, distanceTo(playerPos, sound) / range));
	}

	private static float easedAlpha(long age, long durationMs) {
		if (age < FADE_IN_DURATION_MS) {
			return (float) age / FADE_IN_DURATION_MS;
		}

		float t = (float) age / durationMs;
		if (t <= FADE_HOLD_FRACTION) {
			return 1.0F;
		}

		float fadeT = Math.min(1.0F, (t - FADE_HOLD_FRACTION) / (1.0F - FADE_HOLD_FRACTION));
		float eased = 1.0F - fadeT;
		return eased * eased;
	}

	private static ItemStack resolveIcon(ColorRule rule, CapturedSound sound) {
		if (rule != null && rule.icon != null) {
			Identifier itemId = Identifier.tryParse(rule.icon);
			if (itemId != null) {
				Item item = BuiltInRegistries.ITEM.getOptional(itemId).orElse(null);
				if (item != null) {
					return new ItemStack(item);
				}
			}
		}

		return IconResolver.resolve(sound.soundId(), sound.category());
	}

	private static int withAlpha(int rgb, float alpha) {
		int a = Math.round(Math.max(0.0F, Math.min(1.0F, alpha)) * 255.0F);
		return (a << 24) | (rgb & 0x00FFFFFF);
	}
}
