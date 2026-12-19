package org.unitego.abnormalities;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.unitego.seedoflight.api.combat.CombatAttributes;
import org.unitego.seedoflight.api.combat.CombatParticipant;
import org.unitego.seedoflight.api.combat.CombatRelations;
import org.unitego.seedoflight.api.combat.CommandSkills;
import org.unitego.seedoflight.api.control.Stun;
import org.unitego.seedoflight.api.hitbox.CylinderSize;
import org.unitego.seedoflight.api.hitbox.HitboxGeometry;
import org.unitego.seedoflight.api.hitbox.HitboxGeometry.Pose;
import org.unitego.seedoflight.api.hitbox.RingCylinderSize;
import org.unitego.seedoflight.api.hitbox.SectorCylinderSize;
import org.unitego.seedoflight.api.hitbox.SphereSize;
import org.unitego.seedoflight.api.transform.LcTransform;
import org.unitego.seedoflight.api.virtual.VirtualSpace;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class QueenEffects {
	private static final ResourceKey<DamageType> DAMAGE_TYPE =
			ResourceKey.create(Registries.DAMAGE_TYPE, Identifier.parse("lobecorp:implicit_red_skill"));
	private static final double PILLAR_RADIUS = 1.5;
	private static final double TELEPORT_RANGE = 30;
	private static final int WAVE_DURATION = 20;
	private static final double WAVE_STEP = (10.0 - 1.0) / (WAVE_DURATION - 1) * 2;
	final ServerLevel level;
	final AnimatedSpecimen queen;

	QueenEffects(ServerLevel level, AnimatedSpecimen queen) {
		this.level = level;
		this.queen = queen;
	}

	static boolean valid(AnimatedSpecimen queen, LivingEntity target, ServerLevel level) {
		if (target == null || target == queen || target.level() != level || !target.isAlive() || target.isRemoved()
				|| target.isSpectator() || !target.isAttackable() || !target.attackable()
				|| level.getEntity(target.getUUID()) != target
				|| target instanceof Player player && (player.isCreative() || !queen.hostile())
				|| !queen.canAttack(target) || queen.isAlliedTo(target)
				|| target instanceof CombatParticipant ally && ally.isNaturalCombatAlly(queen)) return false;
		if (target instanceof OwnableEntity owned && owned.getRootOwner() instanceof LivingEntity owner
				&& (owner == queen || queen.isAlliedTo(owner.getTeam()))) return false;
		return !CombatRelations.get(level.getServer()).allied(queen.getUUID(), target.getUUID());
	}

	static List<LivingEntity> near(ServerLevel level, AnimatedSpecimen queen, Vec3 center, double radius) {
		return level.getEntitiesOfClass(LivingEntity.class, new AABB(center, center).inflate(radius),
				entity -> entity.distanceToSqr(center) <= radius * radius && valid(queen, entity, level) && queen.hasLineOfSight(entity));
	}

	List<LivingEntity> targets(LivingEntity primary, double range) {
		if (queen.distanceTo(primary) > range || !queen.hasLineOfSight(primary)) {
			return List.of();
		}
		if (queen.phase() != 2) {
			return List.of(primary);
		}

		var targets = new ArrayList<LivingEntity>(3);
		targets.add(primary);
		near(level, queen, queen.position(), range).stream().filter(candidate -> candidate != primary)
				.sorted(Comparator.comparingDouble(candidate -> queen.distanceToSqr(candidate)))
				.limit(2).forEach(targets::add);
		return targets;
	}

	List<LivingEntity> contacts(Pose pose) {
		return level.getEntitiesOfClass(LivingEntity.class, HitboxGeometry.boundingBox(pose),
				entity -> valid(queen, entity, level) && HitboxGeometry.intersects(pose, entity.getBoundingBox()));
	}

	boolean hit(LivingEntity target, double factor) {
		return damage(target, queen.getAttributeValue(Attributes.ATTACK_DAMAGE) * factor);
	}

	boolean damage(LivingEntity target, double amount) {
		var source = new DamageSource(level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(DAMAGE_TYPE), queen, queen);
		return target.hurtServer(level, source, (float) amount);
	}

	static void push(LivingEntity target, Vec3 direction, double horizontal, double vertical) {
		var velocity = direction.multiply(1, 0, 1).normalize().scale(horizontal).add(0, vertical, 0);
		target.setDeltaMovement(target.getDeltaMovement().add(velocity));
		target.hurtMarked = true;
	}

	private Vec3 horizontal(Vec3 offset) {
		return offset.horizontalDistanceSqr() > 0 ? offset.multiply(1, 0, 1).normalize() : Vec3.directionFromRotation(0, queen.getYRot());
	}

	boolean validStarfallPosition(Vec3 position) {
		return queen.level() == level && CommandSkills.canTargetPosition(queen, position, QueenSkill.STARFALL.range);
	}

	void activate(QueenSkill skill, LivingEntity target, Vec3 position) {
		switch (skill) {
			case DAMAGE_REDUCTION -> queen.addEffect(new MobEffectInstance(
					QueenMobEffects.QUEEN_DAMAGE_REDUCTION, QueenMobEffects.REDUCTION_TICKS));
			case PURIFICATION -> purify();
			case MARK -> {
				for (var selected : targets(target, skill.range)) {
					selected.addEffect(new MobEffectInstance(QueenMobEffects.HATRED_MARK, QueenMobEffects.MARK_TICKS));
				}
			}
			case SLOWNESS -> {
				for (var selected : targets(target, skill.range)) {
					for (var enemy : contacts(new Pose(new SphereSize(5), selected.position(), Vec3.ZERO))) {
						if (queen.hasLineOfSight(enemy)) {
							enemy.addEffect(new MobEffectInstance(MobEffects.SLOWNESS, 100, 1));
						}
					}
				}
			}
			case ATTACK, SPIN, SWEEP -> melee(skill, target);
			case REPEL -> repel();
			case TAIL_WHIP -> tailWhip();
			case STARFALL -> {
				if (position != null) {
					if (validStarfallPosition(position)) QueenStars.starfall(level, queen, position);
				} else if (queen.hasLineOfSight(target) && queen.distanceTo(target) <= skill.range) {
					QueenStars.starfall(level, queen, target.position());
				}
			}
			case EFRACTION -> QueenStars.refract(level, queen, target.getBoundingBox().getCenter());
			default -> throw new IllegalArgumentException(skill.name());
		}
	}

	private static boolean harmful(Attribute attribute, AttributeModifier modifier) {
		if (modifier.amount() == 0) {
			return false;
		}
		boolean increase = modifier.amount() > 0;
		return attribute == CombatAttributes.DAMAGE_TAKEN.get() ? increase : attribute.getStyle(increase) == ChatFormatting.RED;
	}

	static boolean needsPurification(AnimatedSpecimen queen) {
		if (queen.getActiveEffects().stream().anyMatch(effect -> effect.getEffect().value().getCategory() == MobEffectCategory.HARMFUL)) {
			return true;
		}
		return BuiltInRegistries.ATTRIBUTE.listElements().anyMatch(holder -> {
			var attribute = queen.getAttribute(holder);
			return attribute != null && attribute.getModifiers().stream().anyMatch(modifier -> harmful(holder.value(), modifier));
		});
	}

	private void purify() {
		for (var effect : List.copyOf(queen.getActiveEffects())) {
			if (effect.getEffect().value().getCategory() == MobEffectCategory.HARMFUL) {
				queen.removeEffect(effect.getEffect());
			}
		}
		BuiltInRegistries.ATTRIBUTE.listElements().forEach(holder -> {
			var attribute = queen.getAttribute(holder);
			if (attribute != null) {
				for (var modifier : List.copyOf(attribute.getModifiers())) {
					// 移除事件可以取消，仍在生效的标记继续由效果系统管理。
					if (holder.equals(CombatAttributes.DAMAGE_TAKEN) && modifier.id().equals(QueenMobEffects.MARK_MODIFIER)
							&& queen.hasEffect(QueenMobEffects.HATRED_MARK)) continue;
					if (harmful(holder.value(), modifier)) {
						attribute.removeModifier(modifier);
					}
				}
			}
		});
	}

	boolean pillars(List<Vec3> positions) {
		boolean hit = false;
		for (var center : positions) {
			level.sendParticles(ParticleTypes.END_ROD, center.x, center.y + 2, center.z, 24, 0.6, 2, 0.6, 0.02);
			var pose = new Pose(new CylinderSize(PILLAR_RADIUS, PILLAR_RADIUS * 2), center, Vec3.ZERO);
			for (var enemy : contacts(pose)) {
				Vec3 offset = enemy.position().subtract(center);
				if (offset.horizontalDistanceSqr() <= PILLAR_RADIUS * PILLAR_RADIUS && Math.abs(offset.y) <= PILLAR_RADIUS) {
					hit |= hit(enemy, 3);
				}
			}
		}
		return hit;
	}

	private static Vec3 yaw(Vec3 direction) {
		return new Vec3(0, Math.toDegrees(Math.atan2(direction.x, direction.z)), 0);
	}

	private void melee(QueenSkill skill, LivingEntity target) {
		boolean spin = skill == QueenSkill.SPIN;
		var direction = spin ? Vec3.directionFromRotation(0, queen.getYRot()) : horizontal(target.position().subtract(queen.position()));
		var center = queen.getBoundingBox().getCenter();
		var pose = new Pose(spin ? new CylinderSize(4, 4) : new SectorCylinderSize(4, 4, 90), center, yaw(direction));
		for (var enemy : contacts(pose)) {
			if (queen.hasLineOfSight(enemy) && Math.abs(enemy.getBoundingBox().getCenter().y - center.y) <= 2 && hit(enemy, 1)) {
				push(enemy, horizontal(enemy.position().subtract(queen.position())), 1.5, 0);
			}
		}
		if (skill != QueenSkill.ATTACK) {
			QueenStars.scatter(level, queen, direction, spin);
		}
	}

	void bite(Vec3 direction) {
		var pose = new Pose(new SectorCylinderSize(4.5, 3, 100), queen.getBoundingBox().getCenter(), yaw(direction));
		for (var enemy : contacts(pose)) {
			hit(enemy, 1.8);
		}
	}

	void charge(Vec3 direction, Set<UUID> struck) {
		var pose = new Pose(new CylinderSize(2.2, 2.8), queen.getBoundingBox().getCenter(), Vec3.ZERO);
		for (var enemy : contacts(pose)) {
			if (!struck.contains(enemy.getUUID()) && hit(enemy, 2)) {
				struck.add(enemy.getUUID());
				push(enemy, direction, 1.4, 0.65);
			}
		}
	}

	private void tailWhip() {
		var pose = new Pose(new CylinderSize(6.5, 3), queen.position().add(0, 1.5, 0), Vec3.ZERO);
		for (var enemy : contacts(pose)) {
			if (hit(enemy, 2.2)) {
				enemy.addEffect(new MobEffectInstance(Stun.EFFECT, 30, 0));
				push(enemy, horizontal(enemy.position().subtract(queen.position())), 1.65, 0.55);
			}
		}
	}

	private void repel() {
		var center = queen.position();
		var anchor = new LcTransform(center, new Quaternionf(), new Vec3(1, 1, 1));
		var struck = new HashSet<UUID>();
		VirtualSpace.of(level).spawn(anchor, WAVE_DURATION, VirtualSpace.whilePresent(level, queen), node -> {
			if (!queen.starsActive() || !level.isLoaded(BlockPos.containing(center))) {
				return false;
			}
			double radius = Math.min(10, 1 + (node.age() - 1) * WAVE_STEP);
			double previous = node.age() == 1 ? 0 : radius - WAVE_STEP;
			for (var enemy : contacts(new Pose(new RingCylinderSize(radius, 3, 2), center, Vec3.ZERO))) {
				var offset = enemy.position().subtract(center);
				double distance = offset.horizontalDistance();
				double width = enemy.getBbWidth() * 0.5;
				if (distance + width < previous || distance - width > radius || !struck.add(enemy.getUUID())) {
					continue;
				}
				double attenuation = Math.max(0.1, 1 - 0.9 * distance / 10);
				if (hit(enemy, 0.5 * attenuation)) {
					enemy.addEffect(new MobEffectInstance(Stun.EFFECT, 50, 2));
				}
				push(enemy, horizontal(offset), 10.0 / 3 * attenuation, 0.5 / 3 * attenuation);
			}
			return radius < 10;
		});
	}

	void converge(int frame) {
		var center = queen.getBoundingBox().getCenter();
		for (var enemy : contacts(new Pose(new SphereSize(10), center, Vec3.ZERO))) {
			if (!queen.hasLineOfSight(enemy)) {
				continue;
			}
			var delta = center.subtract(enemy.getBoundingBox().getCenter());
			var impulse = delta.multiply(1, 0, 1).normalize().scale(0.05);
			if (frame % (QueenSkill.CONVERGENT.duration / 6) == 0) {
				impulse = impulse.add(delta.normalize().scale(0.5));
			}
			enemy.setDeltaMovement(enemy.getDeltaMovement().add(impulse));
			enemy.hurtMarked = true;
		}
		if (frame == QueenSkill.CONVERGENT.duration) {
			for (var enemy : contacts(new Pose(new SphereSize(4), center, Vec3.ZERO))) {
				if (queen.hasLineOfSight(enemy)) {
					hit(enemy, 2);
				}
			}
		}
	}

	Vec3 teleportDestination(LivingEntity target) {
		if (queen.isPassenger()) {
			return null;
		}
		var offset = horizontal(queen.position().subtract(target.position()));
		for (int direction = 0; direction < 8; direction++) {
			var horizontal = offset.yRot((float) (direction * Math.TAU / 8)).scale(3.5);
			for (int height = -2; height <= 2; height++) {
				var destination = target.position().add(horizontal).add(0, height, 0);
				if (safe(destination)) {
					return destination;
				}
			}
		}
		return null;
	}

	private boolean safe(Vec3 destination) {
		var bounds = queen.getBoundingBox().move(destination.subtract(queen.position()));
		return queen.position().distanceToSqr(destination) <= TELEPORT_RANGE * TELEPORT_RANGE
				&& level.isLoaded(BlockPos.containing(destination)) && level.getWorldBorder().isWithinBounds(bounds)
				&& level.noCollision(queen, bounds) && !level.containsAnyLiquid(bounds)
				&& !level.noCollision(queen, bounds.move(0, -0.05, 0));
	}

	void teleport(Vec3 destination) {
		if (safe(destination)) {
			queen.getNavigation().stop();
			queen.setDeltaMovement(Vec3.ZERO);
			queen.teleportTo(destination.x, destination.y, destination.z);
			queen.resetFallDistance();
		}
	}
}
