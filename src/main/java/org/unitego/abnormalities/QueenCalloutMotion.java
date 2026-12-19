package org.unitego.abnormalities;

import java.util.random.RandomGenerator;

record QueenCalloutMotion(double horizontal, double vertical, double tilt, double phase, double amplitude, int period,
                          float guiHeight) {
	private static final double INNER_RADIUS = 0.75;
	private static final double OUTER_RADIUS = 1.25;
	private static final double CENTER_CHANCE = 0.03;
	private static final double MAX_TILT = 45;
	private static final float MAX_HEIGHT = 8;
	private static final double GLYPH_PHASE = Math.PI * (3 - Math.sqrt(5));

	static QueenCalloutMotion create(RandomGenerator random, double angle, int stage, double spawnDistance) {
		double boundary = INNER_RADIUS * INNER_RADIUS;
		double radius = Math.sqrt(random.nextDouble() < CENTER_CHANCE
				? random.nextDouble(boundary) : random.nextDouble(boundary, OUTER_RADIUS * OUTER_RADIUS));
		double swing = switch (stage) {
			case 2 -> 6;
			case 3 -> 10;
			default -> 3;
		};
		int period = switch (stage) {
			case 2 -> 28;
			case 3 -> 16;
			default -> 40;
		};
		double tilt = random.nextDouble(-MAX_TILT + swing, MAX_TILT - swing);
		return new QueenCalloutMotion(radius * Math.cos(angle), radius * Math.sin(angle), tilt,
				random.nextDouble(Math.TAU), swing, period, (float) Math.clamp(9 - spawnDistance / 8, 2, MAX_HEIGHT));
	}

	float baseline() {
		return (float) Math.toRadians(tilt);
	}

	float glyphRotation(double age, int index) {
		return (float) Math.toRadians(amplitude * Math.sin(phase + index * GLYPH_PHASE + Math.TAU * age / period));
	}

	float height(int guiScale) {
		return guiHeight * guiScale;
	}

	static Range visible(int count, double age, int duration) {
		if (count == 0 || age < 0 || age >= duration) return new Range(0, 0);
		double interval = Math.min(1, duration / (2.0 * count));
		int first = Math.max(0, count - (int) Math.ceil((duration - age) / interval));
		int end = Math.min(count, 1 + (int) (age / interval));
		return new Range(first, end);
	}

	record Range(int first, int end) {}
}
