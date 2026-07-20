package dev.spatialsubtitles.rules;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.PatternSyntaxException;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import net.fabricmc.loader.api.FabricLoader;

import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.spatialsubtitles.SpatialSubtitlesClient;

public final class RuleEngine {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Logger LOGGER = LoggerFactory.getLogger(SpatialSubtitlesClient.MOD_ID);
	private static final Type RULE_LIST_TYPE = new TypeToken<List<ColorRule>>() {
	}.getType();

	public static final RuleEngine INSTANCE = load();

	private final List<ColorRule> rules;

	private RuleEngine(List<ColorRule> rules) {
		for (ColorRule rule : rules) {
			try {
				rule.compiled = java.util.regex.Pattern.compile(rule.pattern);
			} catch (PatternSyntaxException e) {
				LOGGER.warn("Invalid regex '{}' in rules file, this rule will never match", rule.pattern);
			}
		}

		this.rules = rules.stream()
			.sorted(Comparator.comparingInt((ColorRule r) -> r.priority).reversed())
			.toList();
	}

	private static Path rulesPath() {
		return FabricLoader.getInstance().getConfigDir().resolve("spatial_subtitles_rules.json");
	}

	private static RuleEngine load() {
		Path path = rulesPath();
		if (Files.exists(path)) {
			try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
				List<ColorRule> rules = GSON.fromJson(reader, RULE_LIST_TYPE);
				if (rules != null && !rules.isEmpty()) {
					return new RuleEngine(rules);
				}
			} catch (IOException e) {
				LOGGER.warn("Failed to read {}, falling back to defaults", path, e);
			}
		}

		List<ColorRule> defaults = defaultRules();
		writeDefaults(path, defaults);
		return new RuleEngine(defaults);
	}

	private static void writeDefaults(Path path, List<ColorRule> rules) {
		try {
			Files.createDirectories(path.getParent());
			try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
				GSON.toJson(rules, writer);
			}
		} catch (IOException e) {
			LOGGER.warn("Failed to write {}", path, e);
		}
	}

	private static List<ColorRule> defaultRules() {
		List<ColorRule> rules = new ArrayList<>();
		rules.add(rule("^HOSTILE:", 10, "#FFFF5555", null));
		rules.add(rule("^NEUTRAL:", 10, "#FFFFAA00", null));
		rules.add(rule("^PLAYERS:", 10, "#FFFFFFFF", null));
		rules.add(rule("^BLOCKS:", 10, "#FFAAAAAA", null));
		rules.add(rule("^AMBIENT:", 10, "#FF55AAFF", null));
		rules.add(rule("^WEATHER:", 10, "#FF55FFFF", null));
		rules.add(rule("^VOICE:", 10, "#FFFF55FF", null));
		rules.add(rule(".*", 0, "#FFCCCCCC", null));
		return rules;
	}

	private static ColorRule rule(String pattern, int priority, String color, String icon) {
		ColorRule rule = new ColorRule();
		rule.pattern = pattern;
		rule.priority = priority;
		rule.color = color;
		rule.icon = icon;
		return rule;
	}

	public ColorRule match(SoundSource category, Identifier soundId) {
		String key = category.name() + ":" + soundId;
		for (ColorRule rule : rules) {
			if (rule.compiled != null && rule.compiled.matcher(key).find()) {
				return rule;
			}
		}
		return null;
	}

	// Used by the in-game settings screen to find one of the built-in "^CATEGORY:" rules by its
	// exact pattern so its color can be edited directly, instead of the screen needing its own
	// separate copy of per-category colors to keep in sync with this file.
	public ColorRule findByPattern(String pattern) {
		for (ColorRule rule : rules) {
			if (rule.pattern.equals(pattern)) {
				return rule;
			}
		}
		return null;
	}

	public void save() {
		writeDefaults(rulesPath(), rules);
	}

	public static int parseColor(String hex, int fallback) {
		if (hex == null) {
			return fallback;
		}

		try {
			String cleaned = hex.startsWith("#") ? hex.substring(1) : hex;
			return (int) Long.parseLong(cleaned, 16);
		} catch (NumberFormatException e) {
			return fallback;
		}
	}
}
