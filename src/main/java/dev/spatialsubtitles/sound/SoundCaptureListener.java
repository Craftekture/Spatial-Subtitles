package dev.spatialsubtitles.sound;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Queue;
import java.util.function.Predicate;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

import net.minecraft.client.resources.sounds.EntityBoundSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.spatialsubtitles.SpatialSubtitlesClient;
import dev.spatialsubtitles.config.ModConfig;
import dev.spatialsubtitles.mixin.EntityBoundSoundInstanceAccessor;

public final class SoundCaptureListener implements SoundEventListener {
	public static final SoundCaptureListener INSTANCE = new SoundCaptureListener();

	private static final Logger LOGGER = LoggerFactory.getLogger(SpatialSubtitlesClient.MOD_ID);

	// Sounds within this distance of an existing track are treated as coming from the same
	// source and refresh it instead of spawning a new indicator. A known source entity (from
	// EntityBoundSoundInstance) always takes priority over the distance heuristic, and a sound
	// with no known entity (e.g. a block-driven footstep) prefers merging into a nearby track
	// that DOES have a known entity - that's what lets footsteps and groans from the same mob
	// share one indicator regardless of which kind of sound happened first.
	private static final double CONTINUITY_DISTANCE = 6.0;

	private final Object lock = new Object();
	private final List<Track> tracks = new CopyOnWriteArrayList<>();
	private final Queue<CapturedSound> hitFlashes = new ConcurrentLinkedQueue<>();

	private SoundCaptureListener() {
	}

	public Collection<CapturedSound> pruneAndGet(long maxAgeMs) {
		long now = System.currentTimeMillis();
		List<CapturedSound> active = new ArrayList<>();
		for (Track track : tracks) {
			if (now - track.sound.timestamp() > maxAgeMs) {
				tracks.remove(track);
			} else {
				active.add(track.sound);
			}
		}
		return active;
	}

	public Collection<CapturedSound> pruneAndGetHitFlashes(long maxAgeMs) {
		long now = System.currentTimeMillis();
		hitFlashes.removeIf(sound -> now - sound.timestamp() > maxAgeMs);
		return hitFlashes;
	}

	// Most sounds arrive with no known source entity, so the renderer has to guess one by
	// searching nearby entities around the sound's original position. That guess used to be
	// thrown away every frame and redone from scratch against that same fixed point, so once the
	// actual mob wandered more than a few blocks from where the sound first happened, the search
	// started missing it and the indicator flipped over to an egg/item mid-fade. Persisting the
	// resolved id here means later frames look the entity up directly (by id, independent of
	// position) instead of re-guessing by proximity to a stale spot.
	public void rememberResolvedEntity(CapturedSound sound, int entityId) {
		for (Track track : tracks) {
			if (track.sound == sound) {
				track.entityId = entityId;
				track.sound = new CapturedSound(
					sound.x(), sound.y(), sound.z(), sound.soundId(), sound.category(),
					sound.range(), sound.timestamp(), entityId
				);
				return;
			}
		}
	}

	@Override
	public void onPlaySound(SoundInstance instance, WeighedSoundEvents sound, float range) {
		if (instance.isRelative()) {
			return;
		}

		// Some looping sound instances (e.g. MinecartSoundInstance) are created with volume 0 the
		// instant their source becomes tracked - not because anything audible happened, just so
		// the loop is ready to ramp up later - and are explicitly allowed to bypass the engine's
		// usual "don't play silent sounds" check. A sound nobody could actually hear yet shouldn't
		// get an indicator.
		if (instance.getVolume() <= 0.0F) {
			return;
		}

		SoundSource category = instance.getSource();
		if (!ModConfig.INSTANCE.enabledCategories.contains(category.name())) {
			return;
		}

		Entity source = sourceEntityOf(instance);
		int entityId = source != null ? source.getId() : CapturedSound.NO_ENTITY;

		CapturedSound captured = new CapturedSound(
			instance.getX(),
			instance.getY(),
			instance.getZ(),
			instance.getIdentifier(),
			category,
			range,
			System.currentTimeMillis(),
			entityId
		);

		if (isImpactSound(captured.soundId())) {
			// Hits are one-off events, not a moving source to track: showing them as a quick,
			// separate flash avoids a hurt sound looking like a second indicator stuck at the
			// spot where the mob was when it got hit.
			hitFlashes.add(captured);
			LOGGER.info(
				"Captured positional sound {} category={} entityId={} at ({}, {}, {}) range={}",
				captured.soundId(), captured.category(), captured.entityId(), captured.x(), captured.y(), captured.z(), captured.range()
			);
			return;
		}

		// The search-then-add below is a check-then-act sequence: it must run as one atomic
		// step, or two sounds arriving on different threads within the same instant (e.g. rapid
		// hits) can both see "no match yet" and both add, leaving a duplicate indicator behind.
		synchronized (lock) {
			Track match = findMatch(entityId, captured);
			if (match != null) {
				if (entityId != CapturedSound.NO_ENTITY) {
					match.entityId = entityId;
				}
				match.sound = captured;
			} else {
				tracks.add(new Track(entityId, captured));
			}
		}

		LOGGER.info(
			"Captured positional sound {} category={} entityId={} at ({}, {}, {}) range={}",
			captured.soundId(), captured.category(), captured.entityId(), captured.x(), captured.y(), captured.z(), captured.range()
		);
	}

	private Track findMatch(int entityId, CapturedSound incoming) {
		if (entityId != CapturedSound.NO_ENTITY) {
			for (Track track : tracks) {
				if (track.entityId == entityId) {
					return track;
				}
			}

			// No track for this entity yet - claim a nearby unknown-source track (e.g. footsteps
			// that happened before we ever heard an entity-bound sound from this mob).
			return nearestWithin(incoming, track -> track.entityId == CapturedSound.NO_ENTITY);
		}

		// Unknown source (e.g. a footstep): prefer attributing it to a nearby track that already
		// has a known entity, since that's more likely correct than a plain proximity guess.
		Track nearestKnown = nearestWithin(incoming, track -> track.entityId != CapturedSound.NO_ENTITY);
		if (nearestKnown != null) {
			return nearestKnown;
		}

		String family = soundFamily(incoming.soundId());
		return nearestWithin(incoming, track -> track.entityId == CapturedSound.NO_ENTITY && soundFamily(track.sound.soundId()).equals(family));
	}

	// Most one-off mob sounds (ambient, step...) are broadcast by the server as a bare position,
	// never bound to the source entity (only a few continuous sounds like minecarts or elytra
	// are). So a zombie's groan and its footsteps never share a known entity id, and matching by
	// their exact sound id would keep them apart (different ids). Matching by "family" - the
	// registry id's middle segment, e.g. "zombie" out of both entity.zombie.step and
	// entity.zombie.ambient - is what actually lets one mob keep a single indicator.
	private static String soundFamily(Identifier soundId) {
		String[] parts = soundId.getPath().split("\\.");
		return parts.length >= 2 ? parts[1] : soundId.getPath();
	}

	private Track nearestWithin(CapturedSound incoming, Predicate<Track> filter) {
		Track best = null;
		double bestDistanceSq = CONTINUITY_DISTANCE * CONTINUITY_DISTANCE;
		for (Track track : tracks) {
			if (!filter.test(track)) {
				continue;
			}

			double distanceSq = distanceSquared(track.sound, incoming);
			if (distanceSq <= bestDistanceSq) {
				bestDistanceSq = distanceSq;
				best = track;
			}
		}
		return best;
	}

	private static boolean isImpactSound(Identifier soundId) {
		String path = soundId.getPath();
		return path.endsWith(".hurt") || path.endsWith(".death");
	}

	private static Entity sourceEntityOf(SoundInstance instance) {
		if (instance instanceof EntityBoundSoundInstance) {
			return ((EntityBoundSoundInstanceAccessor) instance).spatialSubtitles$getEntity();
		}
		return null;
	}

	private static double distanceSquared(CapturedSound a, CapturedSound b) {
		double dx = a.x() - b.x();
		double dy = a.y() - b.y();
		double dz = a.z() - b.z();
		return dx * dx + dy * dy + dz * dz;
	}

	private static final class Track {
		volatile int entityId;
		volatile CapturedSound sound;

		Track(int entityId, CapturedSound sound) {
			this.entityId = entityId;
			this.sound = sound;
		}
	}
}
