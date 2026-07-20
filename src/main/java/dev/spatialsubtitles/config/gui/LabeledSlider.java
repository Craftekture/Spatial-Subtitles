package dev.spatialsubtitles.config.gui;

import java.util.function.Consumer;
import java.util.function.Function;

import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;

/**
 * A generic float-range slider for the settings screen: the label and current value are baked
 * into the displayed message (matching vanilla options sliders), and the actual config field is
 * only written on release via the supplied callback.
 */
final class LabeledSlider extends AbstractSliderButton {
	private final String label;
	private final float min;
	private final float max;
	private final Function<Float, String> formatter;
	private final Consumer<Float> onChange;

	LabeledSlider(
		int x, int y, int width, int height,
		String label, float initial, float min, float max,
		Function<Float, String> formatter, Consumer<Float> onChange
	) {
		super(x, y, width, height, Component.empty(), normalize(initial, min, max));
		this.label = label;
		this.min = min;
		this.max = max;
		this.formatter = formatter;
		this.onChange = onChange;
		updateMessage();
	}

	private static double normalize(float initial, float min, float max) {
		double fraction = (initial - min) / (max - min);
		return Math.max(0.0, Math.min(1.0, fraction));
	}

	private float currentValue() {
		return min + (float) this.value * (max - min);
	}

	@Override
	protected void updateMessage() {
		setMessage(Component.literal(label + ": " + formatter.apply(currentValue())));
	}

	@Override
	protected void applyValue() {
		onChange.accept(currentValue());
	}
}
