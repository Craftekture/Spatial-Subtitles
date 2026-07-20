package dev.spatialsubtitles.config.gui;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import dev.spatialsubtitles.config.ModConfig;

/**
 * The mod's in-game settings screen, opened from a button injected into the vanilla pause menu
 * (see PauseScreenMixin). Edits ModConfig.INSTANCE directly and saves on close.
 */
public final class ModSettingsScreen extends Screen {
	private static final int WIDGET_WIDTH = 280;
	private static final int ROW_HEIGHT = 22;

	private final Screen parent;

	public ModSettingsScreen(Screen parent) {
		super(Component.literal("Spatial Subtitles"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		ModConfig config = ModConfig.INSTANCE;
		int x = this.width / 2 - WIDGET_WIDTH / 2;
		int y = 26;

		addRenderableWidget(new LabeledSlider(
			x, y, WIDGET_WIDTH, 20,
			"Distance max de detection", config.maxDetectionDistance, 8.0F, 128.0F,
			v -> Math.round(v) + " blocs",
			v -> config.maxDetectionDistance = v
		));
		y += ROW_HEIGHT;

		// Sliders are built before the mode toggle button so the toggle's callback can reference
		// (and gray out) the max-radius slider directly, without needing a separate mutable holder.
		LabeledSlider minRadiusSlider = new LabeledSlider(
			x, y + ROW_HEIGHT, WIDGET_WIDTH, 20,
			"Rayon minimum", config.minRadius, 4.0F, 150.0F,
			v -> Math.round(v) + " px",
			v -> config.minRadius = v
		);
		LabeledSlider maxRadiusSlider = new LabeledSlider(
			x, y + ROW_HEIGHT * 2, WIDGET_WIDTH, 20,
			"Rayon maximum", config.maxRadius, 8.0F, 250.0F,
			v -> Math.round(v) + " px",
			v -> config.maxRadius = v
		);
		maxRadiusSlider.active = !config.fixedRadius;

		addRenderableWidget(CycleButton.booleanBuilder(Component.literal("Fixe"), Component.literal("Dynamique"), config.fixedRadius)
			.create(
				x, y, WIDGET_WIDTH, 20, Component.literal("Mode de rayon"),
				(button, value) -> {
					config.fixedRadius = value;
					maxRadiusSlider.active = !value;
				}
			));
		addRenderableWidget(minRadiusSlider);
		addRenderableWidget(maxRadiusSlider);
		y += ROW_HEIGHT * 3;

		// Same pattern as the radius sliders above: built first so the toggle button can gray them
		// out directly.
		LabeledSlider minOpacitySlider = new LabeledSlider(
			x, y + ROW_HEIGHT, WIDGET_WIDTH, 20,
			"Opacite min (au loin)", config.minProximityOpacity * 100.0F, 0.0F, 100.0F,
			v -> Math.round(v) + "%",
			v -> config.minProximityOpacity = v / 100.0F
		);
		LabeledSlider maxOpacitySlider = new LabeledSlider(
			x, y + ROW_HEIGHT * 2, WIDGET_WIDTH, 20,
			"Opacite max (tout pres)", config.maxProximityOpacity * 100.0F, 0.0F, 100.0F,
			v -> Math.round(v) + "%",
			v -> config.maxProximityOpacity = v / 100.0F
		);
		minOpacitySlider.active = config.proximityOpacityEnabled;
		maxOpacitySlider.active = config.proximityOpacityEnabled;

		addRenderableWidget(CycleButton.onOffBuilder(config.proximityOpacityEnabled)
			.create(
				x, y, WIDGET_WIDTH, 20, Component.literal("Opacite selon la proximite"),
				(button, value) -> {
					config.proximityOpacityEnabled = value;
					minOpacitySlider.active = value;
					maxOpacitySlider.active = value;
				}
			));
		addRenderableWidget(minOpacitySlider);
		addRenderableWidget(maxOpacitySlider);
		y += ROW_HEIGHT * 3;

		addRenderableWidget(new LabeledSlider(
			x, y, WIDGET_WIDTH, 20,
			"Duree d'affichage", config.fadeDurationMs / 1000.0F, 0.5F, 10.0F,
			v -> String.format("%.1f s", v),
			v -> config.fadeDurationMs = Math.round(v * 1000.0F)
		));
		y += ROW_HEIGHT;

		addRenderableWidget(new LabeledSlider(
			x, y, WIDGET_WIDTH, 20,
			"Nombre max d'indicateurs simultanes", config.maxIndicators, 1.0F, 32.0F,
			v -> String.valueOf(Math.round(v)),
			v -> config.maxIndicators = Math.round(v)
		));
		y += ROW_HEIGHT;

		addRenderableWidget(new LabeledSlider(
			x, y, WIDGET_WIDTH, 20,
			"Duree du flash de degats", config.hitFlashDurationMs / 1000.0F, 0.1F, 2.0F,
			v -> String.format("%.1f s", v),
			v -> config.hitFlashDurationMs = Math.round(v * 1000.0F)
		));
		y += ROW_HEIGHT;

		addRenderableWidget(CycleButton.<ModConfig.IconDisplayMode>builder(ModSettingsScreen::iconModeLabel, () -> config.iconDisplayMode)
			.withValues(ModConfig.IconDisplayMode.values())
			.create(
				x, y, WIDGET_WIDTH, 20, Component.literal("Icones"),
				(button, value) -> config.iconDisplayMode = value
			));
		y += ROW_HEIGHT + 14;

		addRenderableWidget(
			Button.builder(
					Component.literal("Couleurs et visibilite par categorie..."),
					button -> this.minecraft.setScreen(new CategoryColorScreen(this))
				)
				.bounds(x, y, WIDGET_WIDTH, 20)
				.build()
		);
		y += ROW_HEIGHT + 6;

		addRenderableWidget(
			Button.builder(CommonComponents.GUI_DONE, button -> this.onClose())
				.bounds(this.width / 2 - 100, Math.max(y, this.height - 28), 200, 20)
				.build()
		);
	}

	@Override
	public void onClose() {
		ModConfig.INSTANCE.save();
		this.minecraft.setScreen(parent);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		graphics.centeredText(this.font, this.title, this.width / 2, 8, 0xFFFFFFFF);
	}

	private static Component iconModeLabel(ModConfig.IconDisplayMode mode) {
		return switch (mode) {
			case NONE -> Component.literal("Aucune icone");
			case ITEM_ONLY -> Component.literal("Objets/oeufs uniquement");
			case HEAD_ICONS -> Component.literal("Tetes de mob");
		};
	}
}
