package dev.spatialsubtitles.config.gui;

import java.util.function.IntConsumer;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

/**
 * A simple preset-color grid, opened by clicking a category's color swatch on
 * CategoryColorScreen - picking one calls back with a plain 0xRRGGBB value and returns to the
 * previous screen, without the user needing to type a hex code by hand.
 */
public final class ColorPaletteScreen extends Screen {
	// A curated, HUD-legible palette (bright/saturated so it stays readable against varied
	// backgrounds) - deliberately not the vanilla dye colors, several of which (white wool cream,
	// muted browns) read poorly as small HUD accents.
	private static final int[] PALETTE = {
		0xFF5555, 0xFF8888, 0xFF0000, 0xFF8000, 0xFFAA00, 0xFFCC55,
		0xFFFF55, 0xCCFF00, 0x55FF55, 0x00CC66, 0x00FFAA, 0x55FFFF,
		0x00AAFF, 0x5555FF, 0x0000FF, 0x8855FF, 0xAA00FF, 0xFF55FF,
		0xFF0088, 0xFFFFFF, 0xCCCCCC, 0x888888, 0x444444, 0x000000
	};

	private static final int SWATCH_SIZE = 32;
	private static final int GAP = 6;
	private static final int COLUMNS = 6;

	private final Screen parent;
	private final IntConsumer onPick;

	public ColorPaletteScreen(Screen parent, IntConsumer onPick) {
		super(Component.literal("Choisir une couleur"));
		this.parent = parent;
		this.onPick = onPick;
	}

	@Override
	protected void init() {
		int rows = (PALETTE.length + COLUMNS - 1) / COLUMNS;
		int gridStartY = gridStartY();
		addRenderableWidget(
			Button.builder(CommonComponents.GUI_CANCEL, button -> this.minecraft.setScreen(parent))
				.bounds(this.width / 2 - 50, gridStartY + rows * (SWATCH_SIZE + GAP) + 10, 100, 20)
				.build()
		);
	}

	private int gridStartX() {
		int totalWidth = COLUMNS * (SWATCH_SIZE + GAP) - GAP;
		return this.width / 2 - totalWidth / 2;
	}

	private int gridStartY() {
		return 40;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) {
			return true;
		}

		if (event.button() != 0) {
			return false;
		}

		int startX = gridStartX();
		int startY = gridStartY();
		for (int i = 0; i < PALETTE.length; i++) {
			int x = startX + (i % COLUMNS) * (SWATCH_SIZE + GAP);
			int y = startY + (i / COLUMNS) * (SWATCH_SIZE + GAP);
			if (event.x() >= x && event.x() < x + SWATCH_SIZE && event.y() >= y && event.y() < y + SWATCH_SIZE) {
				onPick.accept(PALETTE[i]);
				this.minecraft.setScreen(parent);
				return true;
			}
		}

		return false;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		graphics.centeredText(this.font, this.title, this.width / 2, 10, 0xFFFFFFFF);

		int startX = gridStartX();
		int startY = gridStartY();
		for (int i = 0; i < PALETTE.length; i++) {
			int x = startX + (i % COLUMNS) * (SWATCH_SIZE + GAP);
			int y = startY + (i / COLUMNS) * (SWATCH_SIZE + GAP);
			boolean hovered = mouseX >= x && mouseX < x + SWATCH_SIZE && mouseY >= y && mouseY < y + SWATCH_SIZE;
			if (hovered) {
				graphics.fill(x - 2, y - 2, x + SWATCH_SIZE + 2, y + SWATCH_SIZE + 2, 0xFFFFFFFF);
			}
			graphics.fill(x, y, x + SWATCH_SIZE, y + SWATCH_SIZE, 0xFF000000 | PALETTE[i]);
		}
	}
}
