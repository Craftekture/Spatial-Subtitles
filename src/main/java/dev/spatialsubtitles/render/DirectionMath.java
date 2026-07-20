package dev.spatialsubtitles.render;

import net.minecraft.util.Mth;

public final class DirectionMath {
	private DirectionMath() {
	}

	public static double relativeBearingRadians(double playerX, double playerZ, float playerYawDegrees, double soundX, double soundZ) {
		double dx = soundX - playerX;
		double dz = soundZ - playerZ;
		double bearingDegrees = Math.toDegrees(Math.atan2(dz, dx)) - playerYawDegrees - 90.0;
		return Math.toRadians(Mth.wrapDegrees(bearingDegrees));
	}
}
