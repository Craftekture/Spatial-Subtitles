package dev.spatialsubtitles.rules;

import java.util.regex.Pattern;

public final class ColorRule {
	public String pattern = ".*";
	public int priority = 0;
	public String color = "#FFCCCCCC";
	public String icon = null;

	transient Pattern compiled;
}
