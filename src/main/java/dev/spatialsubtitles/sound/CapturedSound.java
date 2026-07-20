package dev.spatialsubtitles.sound;

import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;

public record CapturedSound(
	double x,
	double y,
	double z,
	Identifier soundId,
	SoundSource category,
	float range,
	long timestamp,
	int entityId
) {
	public static final int NO_ENTITY = -1;
}
