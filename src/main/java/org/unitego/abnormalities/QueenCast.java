package org.unitego.abnormalities;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/// 一次施放的临时状态。动作按服务器游戏刻推进，冷却由实体附件独立推进。
final class QueenCast {
	final QueenSkill skill;
	final boolean followUp;
	long endsAt;
	private final QueenEffects effects;
	private final AnimatedSpecimen queen;
	private final long activation;
	private long lastUpdate = Long.MIN_VALUE;
	private UUID victim;
	private Vec3 targetPosition;
	private List<UUID> pillarTargets = List.of();
	private List<Vec3> pillars;
	private boolean pillarHit;
	private QueenBeams beams;
	private Vec3 movement;
	private Set<UUID> struck;

	QueenCast(QueenEffects effects, QueenSkill skill, long now, boolean followUp) {
		this.effects = effects;
		this.queen = effects.queen;
		this.skill = skill;
		this.followUp = followUp;
		activation = now + skill.windup;
		endsAt = now + skill.length;
	}

	boolean prepare(LivingEntity target, Vec3 position) {
		if (position != null) {
			if (skill != QueenSkill.STARFALL || target != null || !effects.validStarfallPosition(position)) return false;
			targetPosition = position;
			return true;
		}
		if (skill.range > 0) {
			victim = target.getUUID();
		}
		switch (skill) {
			case PILLAR_OF_LIGHT -> pillarTargets = effects.targets(target, skill.range).stream().map(LivingEntity::getUUID).toList();
			case LASER, STAR_BEAM, CATACLYSM_BEAM, HELIX_BEAM -> beams = new QueenBeams(effects, skill, target);
			case BLINK, DASH, HATRED_CHARGE, MONSTER_BITE -> {
				var horizontal = target == null ? Vec3.ZERO : target.position().subtract(queen.position()).multiply(1, 0, 1);
				var direction = horizontal.lengthSqr() == 0 ? Vec3.directionFromRotation(0, queen.getYRot()) : horizontal.normalize();
				movement = switch (skill) {
					case BLINK -> direction.scale(-8.0 / skill.duration);
					case DASH -> direction.scale(Math.min(10, horizontal.length()) / skill.duration);
					case MONSTER_BITE -> direction.scale(0.65);
					default -> direction.scale(1.15);
				};
				if (skill == QueenSkill.HATRED_CHARGE) {
					struck = new HashSet<>();
				}
				return movement.lengthSqr() > 0;
			}
			case TELEPORT -> {
				movement = effects.teleportDestination(target);
				return movement != null;
			}
			default -> { }
		}
		return true;
	}

	String animation(int phase) {
		if (followUp) {
			return "attack2";
		}
		if (skill == QueenSkill.CATACLYSM_BEAM) {
			return "charge";
		}
		return skill == QueenSkill.STAR_BEAM && phase == 2 ? "aim2" : skill.animation;
	}

	boolean canChain(QueenSkill next, long now) {
		return skill == QueenSkill.ATTACK && now >= activation && lastUpdate >= activation
				&& (!followUp || next != QueenSkill.ATTACK);
	}

	boolean successful() {
		return skill == QueenSkill.LASER ? beams.hasContact() : pillarHit;
	}

	private LivingEntity resolve(UUID id) {
		if (effects.level.getEntity(id) instanceof LivingEntity target && QueenEffects.valid(queen, target, effects.level)) {
			return target;
		}
		return null;
	}

	boolean advance(long now) {
		if (now <= lastUpdate || now >= endsAt) {
			return true;
		}
		lastUpdate = now;
		long offset = now - activation;
		if (skill == QueenSkill.LASER && !beams.hasContact() && offset >= QueenSkill.FIRST_CONTACT_TIMEOUT) {
			endsAt = activation + QueenSkill.FIRST_CONTACT_TIMEOUT + skill.recovery;
			return true;
		}
		if (now > endsAt - skill.recovery) {
			return true;
		}
		if (skill == QueenSkill.PILLAR_OF_LIGHT) {
			if (pillars == null && offset >= -QueenSkill.PILLAR_LOCK_LEAD) {
				pillars = pillarTargets.stream().map(this::resolve)
						.filter(target -> target != null && queen.distanceTo(target) <= skill.range && queen.hasLineOfSight(target))
						.map(LivingEntity::position).toList();
			}
			if (offset == 0) {
				pillarHit = effects.pillars(pillars);
			}
			return true;
		}

		if (beams != null) {
			beams.advance((int) offset);
			return true;
		}
		var target = victim == null ? null : resolve(victim);
		if (target == null && victim != null && movement == null) {
			return false;
		}
		if (target != null) {
			queen.getLookControl().setLookAt(target, 45, 45);
		}
		if (offset < 0) {
			return true;
		}
		if (movement != null) {
			move(now, offset);
		} else if (skill == QueenSkill.CONVERGENT) {
			if (offset > 0) {
				effects.converge((int) offset);
			}
		} else if (offset == 0) {
			if (skill == QueenSkill.ATTACK && queen.distanceTo(target) > skill.range) {
				return false;
			}
			effects.activate(skill, target, targetPosition);
		}
		return true;
	}

	private void move(long now, long offset) {
		if (skill == QueenSkill.TELEPORT) {
			effects.teleport(movement);
			return;
		}
		if (offset == 0) {
			if (skill == QueenSkill.MONSTER_BITE) {
				effects.bite(movement);
			} else if (skill == QueenSkill.HATRED_CHARGE) {
				effects.charge(movement, struck);
			}
			return;
		}

		var before = queen.position();
		boolean blink = skill == QueenSkill.BLINK || skill == QueenSkill.DASH;
		queen.setDeltaMovement(Vec3.ZERO);
		queen.move(MoverType.SELF, movement.add(0, blink ? -1.0e-5 : -0.05, 0));
		double moved = before.subtract(queen.position()).horizontalDistanceSqr();
		if (skill == QueenSkill.DASH && moved > 0) {
			QueenStars.trail(effects.level, queen, before.lerp(queen.position(), 0.5).add(0, queen.getBbHeight() / 2.0, 0));
		}
		if (skill == QueenSkill.HATRED_CHARGE) {
			effects.charge(movement, struck);
		}
		boolean blocked = blink ? moved + 1.0e-6 < movement.horizontalDistanceSqr() : moved < 1.0e-4;
		if (skill != QueenSkill.MONSTER_BITE && (queen.horizontalCollision || blocked)) {
			endsAt = now + skill.recovery;
		}
	}

	void stop() {
		if (beams != null) beams.stop();
		if (movement != null && skill != QueenSkill.TELEPORT) {
			queen.setDeltaMovement(Vec3.ZERO);
		}
	}
}
