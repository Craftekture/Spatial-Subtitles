package dev.spatialsubtitles.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import dev.spatialsubtitles.config.gui.ModSettingsScreen;

// Extending Screen (PauseScreen's own superclass) is the standard trick for a Mixin to get
// compile-time access to inherited protected members (addRenderableWidget, minecraft, font) - at
// runtime this class's body is woven directly into PauseScreen itself, so "this" really is the
// PauseScreen instance; the constructor below is never actually invoked, just needed to satisfy
// the compiler.
@Mixin(PauseScreen.class)
public abstract class PauseScreenMixin extends Screen {
	private static final int BUTTON_WIDTH = 60;
	private static final int BUTTON_HEIGHT = 20;
	private static final int MARGIN = 6;

	private PauseScreenMixin(Component title) {
		super(title);
	}

	@Inject(method = "createPauseMenu", at = @At("TAIL"))
	private void spatialSubtitles$addSettingsButton(CallbackInfo ci) {
		int x = this.width - BUTTON_WIDTH - MARGIN;
		int y = MARGIN;
		this.addRenderableWidget(
			Button.builder(Component.literal("SDI"), button -> this.minecraft.setScreen(new ModSettingsScreen((PauseScreen) (Object) this)))
				.bounds(x, y, BUTTON_WIDTH, BUTTON_HEIGHT)
				.tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal("Spatial Subtitles - reglages")))
				.build()
		);
	}
}
