package dev.spatialsubtitles.icon;

import java.util.List;

import net.minecraft.resources.Identifier;

/**
 * A mob's face is often built from several cubes (a main head box plus a nose, snout, beak,
 * comb...), each with its own separate UV region. Cropping only the single biggest one loses
 * whichever detail lives on a smaller cube, so the icon is a small stack of layers instead of one
 * rectangle - each positioned/sized relative to the others using their real 3D layout, then all
 * drawn from the same texture.
 */
public record HeadIcon(
	Identifier texture,
	int textureWidth,
	int textureHeight,
	List<Layer> layers
) {
	public record Layer(
		float u,
		float v,
		float width,
		float height,
		float offsetXFraction,
		float offsetYFraction,
		float widthFraction,
		float heightFraction
	) {
	}
}
