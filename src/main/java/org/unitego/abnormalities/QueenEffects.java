package org.unitego.abnormalities;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.unitego.seedoflight.api.combat.CombatRelations;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

final class QueenEffects {
	private QueenEffects() {}

	static boolean valid(AnimatedSpecimen queen, LivingEntity target, ServerLevel level) {
		return target != queen && target.level() == level && target.isAlive() && !target.isSpectator()
				&& queen.canAttack(target) && !queen.isAlliedTo(target)
				&& !CombatRelations.get(level.getServer()).allied(queen.getUUID(), target.getUUID());
	}

	static List<LivingEntity> near(ServerLevel level, AnimatedSpecimen queen, Vec3 center, double radius) {
		return level.getEntitiesOfClass(LivingEntity.class, new AABB(center, center).inflate(radius),
				entity -> entity.distanceToSqr(center) <= radius * radius && valid(queen, entity, level)
						&& (!(entity instanceof Player) || queen.hostile()) && queen.hasLineOfSight(entity));
	}

	static void apply(ServerLevel level, AnimatedSpecimen queen, LivingEntity target, QueenSkill skill, int frame, UUID marked) {
		var origin = queen.position();
		var direction = target.position().subtract(origin).normalize();
		switch (skill) {
			case DAMAGE_REDUCTION -> queen.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 100, 1));
			case PURIFICATION -> {
				for (var effect : List.copyOf(queen.getActiveEffects())) {
					if (effect.getEffect().value().getCategory() == MobEffectCategory.HARMFUL) queen.removeEffect(effect.getEffect());
				}
			}
			case MARK -> target.addEffect(new MobEffectInstance(MobEffects.GLOWING, 1200));
			case SLOWNESS -> near(level, queen, target.position(), 5).forEach(entity -> entity.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 100, 1)));
			case BLINK, TELEPORT -> {
				if (frame != 0) return;
				var end = skill == QueenSkill.BLINK ? origin.subtract(queen.getLookAngle().scale(5)) : target.position().subtract(direction.scale(3));
				var pos = BlockPos.containing(end);
				if (level.isLoaded(pos) && level.getWorldBorder().isWithinBounds(pos)) queen.randomTeleport(end.x, end.y, end.z, true);
			}
			case ATTACK, MONSTER_BITE -> {
				if (frame == 0) hit(level, queen, target, skill == QueenSkill.ATTACK ? 1 : 1.8, marked);
			}
			case REPEL, TAIL_WHIP, SPIN, SWEEP -> {
				double radius = switch (skill) { case REPEL -> 10; case TAIL_WHIP -> 6.5; case SWEEP -> 12; default -> 5; };
				for (var victim : near(level, queen, origin, radius)) {
					if (skill == QueenSkill.SWEEP && victim.position().subtract(origin).normalize().dot(direction) < 0.5) continue;
					hit(level, queen, victim, skill == QueenSkill.REPEL ? 0.5 : 1, marked);
					if (skill == QueenSkill.REPEL || skill == QueenSkill.TAIL_WHIP) victim.knockback(1.5, origin.x - victim.getX(), origin.z - victim.getZ());
				}
			}
			case DASH, HATRED_CHARGE -> {
				if (queen.distanceToSqr(target) > 4) queen.setDeltaMovement(direction.scale(skill == QueenSkill.DASH ? 1.4 : 0.85));
				else hit(level, queen, target, 1.5, marked);
			}
			case PILLAR_OF_LIGHT, STARFALL -> {
				var center = target.position();
				level.sendParticles(ParticleTypes.END_ROD, center.x, center.y + 2, center.z, 24, 0.6, 2, 0.6, 0.02);
				for (var victim : near(level, queen, center, skill == QueenSkill.STARFALL ? 2.5 : 1.5)) hit(level, queen, victim, 1.5, marked);
			}
			case CONVERGENT -> {
				if (frame == skill.duration - 1) near(level, queen, origin, 4).forEach(entity -> hit(level, queen, entity, 2, marked));
				else if (frame % 4 == 0) near(level, queen, origin, 10).forEach(entity -> entity.setDeltaMovement(origin.subtract(entity.position()).normalize().scale(0.55)));
			}
			case EFRACTION -> {
				hit(level, queen, target, 1, marked);
				near(level, queen, target.position(), 6).stream().filter(entity -> entity != target && target.hasLineOfSight(entity))
						.sorted(Comparator.comparingDouble(target::distanceToSqr)).limit(3).forEach(entity -> hit(level, queen, entity, 0.7, marked));
			}
			case STAR_BEAM, LASER, CATACLYSM_BEAM -> {
				if (frame % 5 == 0) beam(level, queen, target.getEyePosition(), marked);
			}
			case HELIX_BEAM -> {
				if (frame % 4 != 0) return;
				for (int ray = 0; ray < 8; ray++) {
					double angle = Math.PI * (ray / 4.0 + frame / 50.0);
					beam(level, queen, queen.getEyePosition().add(24 * Math.cos(angle), Math.sin(angle * 2) * 3, 24 * Math.sin(angle)), marked);
				}
			}
		}
	}

	private static void beam(ServerLevel level, AnimatedSpecimen queen, Vec3 end, UUID marked) {
		var start = queen.getEyePosition();
		var delta = end.subtract(start);
		for (var victim : level.getEntitiesOfClass(LivingEntity.class, new AABB(start, end).inflate(0.4))) {
			if (victim == queen || victim instanceof Player && !queen.hostile() || victim.getBoundingBox().inflate(0.4).clip(start, end).isEmpty()) continue;
			if (valid(queen, victim, level) && queen.hasLineOfSight(victim)) hit(level, queen, victim, 1, marked);
		}
		for (int step = 1; step <= 8; step++) {
			var point = start.add(delta.scale(step / 8.0));
			level.sendParticles(ParticleTypes.END_ROD, point.x, point.y, point.z, 1, 0, 0, 0, 0);
		}
	}

	private static void hit(ServerLevel level, AnimatedSpecimen queen, LivingEntity target, double factor, UUID marked) {
		double amount = queen.getAttributeValue(Attributes.ATTACK_DAMAGE) * factor;
		if (target.getUUID().equals(marked)) amount *= 1.25;
		target.hurtServer(level, queen.damageSources().mobAttack(queen), (float) amount);
	}
}
