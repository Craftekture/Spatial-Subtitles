package dev.spatialsubtitles.config.gui;

import java.util.List;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;

import dev.spatialsubtitles.config.ModConfig;
import dev.spatialsubtitles.rules.ColorRule;
import dev.spatialsubtitles.rules.RuleEngine;

/**
 * Per sound-category visibility toggle and color. Colors edit the same built-in "^CATEGORY:"
 * rules the mod already ships with in spatial_subtitles_rules.json, so there's only ever one
 * source of truth for a category's color.
 */
public final class CategoryColorScreen extends Screen {
	// Only the categories the default rules file actually assigns a distinct color to - the rest
	// (RECORDS, MUSIC, UI, MASTER) aren't positional mob/entity sounds this mod is meant to surface.
	private static final List<SoundSource> CATEGORIES = List.of(
		SoundSource.HOSTILE, SoundSource.NEUTRAL, SoundSource.PLAYERS, SoundSource.BLOCKS,
		SoundSource.AMBIENT, SoundSource.WEATHER, SoundSource.VOICE
	);

	private static final int ROW_HEIGHT = 24;
	private static final int TOGGLE_WIDTH = 150;
	private static final int HEX_FIELD_WIDTH = 70;
	private static final int SWATCH_SIZE = 18;
	private static final int GAP = 6;

	private final Screen parent;
	private final List<ColorRule> rowRules = new java.util.ArrayList<>();
	private final List<EditBox> rowHexFields = new java.util.ArrayList<>();

	public CategoryColorScreen(Screen parent) {
		super(Component.literal("Couleurs par categorie"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		ModConfig config = ModConfig.INSTANCE;
		int totalWidth = TOGGLE_WIDTH + GAP + HEX_FIELD_WIDTH + GAP + SWATCH_SIZE;
		int x = this.width / 2 - totalWidth / 2;
		int y = 30;

		rowRules.clear();
		rowHexFields.clear();
		for (SoundSource category : CATEGORIES) {
			String pattern = "^" + category.name() + ":";
			ColorRule rule = RuleEngine.INSTANCE.findByPattern(pattern);
			if (rule == null) {
				continue;
			}
			rowRules.add(rule);

			boolean visible = config.enabledCategories.contains(category.name());
			addRenderableWidget(CycleButton.onOffBuilder(visible)
				.create(
					x, y, TOGGLE_WIDTH, 20, Component.literal(category.name()),
					(button, value) -> {
						if (value) {
							config.enabledCategories.add(category.name());
						} else {
							config.enabledCategories.remove(category.name());
						}
					}
				));

			EditBox hexField = new EditBox(this.font, x + TOGGLE_WIDTH + GAP, y, HEX_FIELD_WIDTH, 20, Component.literal(category.name() + " couleur"));
			hexField.setMaxLength(9);
			hexField.setValue(stripAlpha(rule.color));
			hexField.setResponder(text -> rule.color = "#FF" + normalizeHex(text));
			addRenderableWidget(hexField);
			rowHexFields.add(hexField);

			y += ROW_HEIGHT;
		}

		y += 10;
		addRenderableWidget(
			Button.builder(CommonComponents.GUI_DONE, button -> this.onClose())
				.bounds(this.width / 2 - 100, Math.max(y, this.height - 28), 200, 20)
				.build()
		);
	}

	// Rules store full "#AARRGGBB"; the field only edits the RRGGBB part so users don't have to
	// think about (or accidentally zero out) the alpha channel.
	private static String stripAlpha(String argbHex) {
		String cleaned = argbHex.startsWith("#") ? argbHex.substring(1) : argbHex;
		return cleaned.length() == 8 ? cleaned.substring(2) : cleaned;
	}

	private static String normalizeHex(String text) {
		String cleaned = text.startsWith("#") ? text.substring(1) : text;
		return cleaned.matches("[0-9a-fA-F]{6}") ? cleaned : "CCCCCC";
	}

	@Override
	public void onClose() {
		RuleEngine.INSTANCE.save();
		ModConfig.INSTANCE.save();
		this.minecraft.setScreen(parent);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) {
			return true;
		}

		if (event.button() != 0) {
			return false;
		}

		int totalWidth = TOGGLE_WIDTH + GAP + HEX_FIELD_WIDTH + GAP + SWATCH_SIZE;
		int x = this.width / 2 - totalWidth / 2;
		int swatchX = x + TOGGLE_WIDTH + GAP + HEX_FIELD_WIDTH + GAP;
		int y = 30;
		for (int i = 0; i < rowRules.size(); i++) {
			int swatchY = y + 1;
			if (event.x() >= swatchX && event.x() < swatchX + SWATCH_SIZE && event.y() >= swatchY && event.y() < swatchY + SWATCH_SIZE) {
				ColorRule rule = rowRules.get(i);
				EditBox hexField = rowHexFields.get(i);
				this.minecraft.setScreen(new ColorPaletteScreen(this, rgb -> {
					rule.color = String.format("#FF%06X", rgb & 0xFFFFFF);
					hexField.setValue(String.format("%06X", rgb & 0xFFFFFF));
				}));
				return true;
			}
			y += ROW_HEIGHT;
		}

		return false;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		graphics.centeredText(this.font, this.title, this.width / 2, 10, 0xFFFFFFFF);

		int totalWidth = TOGGLE_WIDTH + GAP + HEX_FIELD_WIDTH + GAP + SWATCH_SIZE;
		int x = this.width / 2 - totalWidth / 2;
		int swatchX = x + TOGGLE_WIDTH + GAP + HEX_FIELD_WIDTH + GAP;
		int y = 30;
		for (ColorRule rule : rowRules) {
			int swatchY = y + 1;
			boolean hovered = mouseX >= swatchX && mouseX < swatchX + SWATCH_SIZE && mouseY >= swatchY && mouseY < swatchY + SWATCH_SIZE;
			if (hovered) {
				graphics.fill(swatchX - 2, swatchY - 2, swatchX + SWATCH_SIZE + 2, swatchY + SWATCH_SIZE + 2, 0xFFFFFFFF);
			}
			int color = RuleEngine.parseColor(rule.color, 0xFFCCCCCC);
			graphics.fill(swatchX, swatchY, swatchX + SWATCH_SIZE, swatchY + SWATCH_SIZE, color);
			y += ROW_HEIGHT;
		}
	}
}
