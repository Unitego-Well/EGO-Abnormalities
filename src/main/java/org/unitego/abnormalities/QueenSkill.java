package org.unitego.abnormalities;

import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.Locale;

enum QueenSkill {
	ATTACK("attack", 4, 9, 0, 4, 0, 14, 26),
	REPEL("dispel", 0, 37, 0, 10, 0, 28, 22),
	SWEEP("sweep", 12, 20, 0, 15, 40, 24, 32),
	SPIN("spin", 0, 15, 0, 25, 40, 20, 28),
	STAR_BEAM("aim", 15, 20, 2, 10, 60, 26, 22),
	LASER("love_and_hate", 20, 20, 200, 10, 200, 0, 0),
	DAMAGE_REDUCTION("spell", 0, 20, 0, 10, 400, 0, 0),
	PURIFICATION("spell", 0, 20, 0, 10, 400, 0, 0),
	SLOWNESS("spell", 20, 20, 0, 10, 400, 18, 14),
	MARK("spell", 15, 20, 0, 10, 400, 0, 0),
	STARFALL("spell", 20, 20, 0, 10, 900, 20, 24),
	PILLAR_OF_LIGHT("spell", 20, 20, 0, 10, 160, 22, 26),
	BLINK("blink", 0, 0, 4, 6, 40, 36, 0),
	TELEPORT("teleport", 40, 10, 0, 10, 80, 0, 0),
	DASH("blink", 20, 0, 4, 6, 40, 0, 34),
	EFRACTION("kiss", MagicStarProjectile.homingRange(), 15, 0, 10, 60, 26, 16),
	CONVERGENT("spell", 0, 20, 60, 20, 160, 26, 34),
	HELIX_BEAM("spell", 0, 30, 100, 15, 1200, 0, 0),
	MONSTER_BITE("charge", 4.5, 10, 4, 8, 24, 42, 42),
	TAIL_WHIP("charge", 0, 16, 0, 14, 55, 30, 30),
	HATRED_CHARGE("charge", 18, 18, 14, 14, 90, 44, 44),
	CATACLYSM_BEAM("laser", 26, 24, 70, 16, 180, 38, 38);

	static final List<QueenSkill> ALL = List.of(values());
	static final int FAILED_SPELL_COOLDOWN = 60;
	static final int ATTACK_SEQUENCE_COOLDOWN = 20;
	static final int ATTACK_CONTINUATION = 10;
	static final int FIRST_CONTACT_TIMEOUT = 60;
	static final int PILLAR_LOCK_LEAD = 5;
	final Identifier id;
	final String animation;
	final double range;
	final int windup;
	final int duration;
	final int recovery;
	final int length;
	final int cooldown;
	private final int first;
	private final int second;

	QueenSkill(String animation, double range, int windup, int duration, int recovery, int cooldown, int first, int second) {
		this.id = Identifier.fromNamespaceAndPath("lobecorp", "the_queen_of_hatred_" + name().toLowerCase(Locale.ROOT));
		this.animation = animation;
		this.range = range;
		this.windup = windup;
		this.duration = duration;
		this.recovery = recovery;
		this.length = windup + duration + recovery;
		this.cooldown = cooldown;
		this.first = first;
		this.second = second;
	}

	boolean supports(int phase) {
		return switch (this) {
			case MONSTER_BITE, TAIL_WHIP, HATRED_CHARGE, CATACLYSM_BEAM -> phase == 3;
			case DASH, HELIX_BEAM -> phase == 2;
			case BLINK -> phase == 1;
			default -> phase == 1 || phase == 2;
		};
	}

	boolean reaches(double distance) {
		return (range == 0 || distance <= range) && (this != LASER || distance >= 7) && (this != HATRED_CHARGE || distance >= 4.5);
	}

	boolean continuousBeam() {
		return this == LASER || this == CATACLYSM_BEAM;
	}

	int weight(int phase, double distance, int nearby, boolean marked) {
		if (!supports(phase) || !reaches(distance)) return 0;
		return switch (this) {
			case BLINK -> distance <= 5 ? first : 0;
			case REPEL -> phase == 1 ? (distance <= 5 ? first : 0) : (distance <= 4 && nearby >= 2 ? second : 0);
			case SPIN -> phase == 1 ? (distance <= 5 && nearby >= 2 ? first : 0)
					: (distance > 4 ? 0 : nearby >= 2 ? 40 : second);
			case SWEEP -> phase == 1 ? (distance <= 5 ? first : 0) + (distance > 4 ? 14 : 0) : (distance <= 4 ? second : 0);
			case DAMAGE_REDUCTION, PURIFICATION, MARK, HELIX_BEAM, TELEPORT, LASER -> 0;
			case DASH -> distance <= 4 ? 0 : marked ? 42 : second;
			case CONVERGENT -> nearby < (phase == 1 ? 3 : 2) ? 0 : phase == 1 ? first : second;
			case TAIL_WHIP -> distance > 6.5 ? 0 : nearby >= 2 ? 48 : 30;
			case CATACLYSM_BEAM -> distance > 6.5 ? 38 : 22;
			case STAR_BEAM, PILLAR_OF_LIGHT -> phase == 1 ? first + (marked ? 10 : 0) : second;
			default -> phase == 1 ? first : second;
		};
	}
}
