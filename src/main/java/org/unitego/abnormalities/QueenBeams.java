package org.unitego.abnormalities;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.unitego.seedoflight.api.hitbox.CylinderSize;
import org.unitego.seedoflight.api.hitbox.HitboxGeometry.Pose;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

final class QueenBeams {
	private static final Vec3 STAFF = new Vec3(-0.287, 1.145, 1.560);
	private static final Vec3 SECOND_STAFF = new Vec3(-0.987, 0.687, 0.604);
	private final QueenEffects effects;
	private final AnimatedSpecimen queen;
	private final QueenSkill skill;
	private final LivingEntity target;
	private final Map<UUID, int[]> nextHit = new HashMap<>();
	private int contactTicks;
	private boolean stopped;

	QueenBeams(QueenEffects effects, QueenSkill skill, LivingEntity target) {
		this.effects = effects;
		this.queen = effects.queen;
		this.skill = skill;
		this.target = target;
	}

	boolean hasContact() {
		return contactTicks != 0;
	}

	void stop() {
		stopped = true;
		if (skill.continuousBeam() && !queen.isRemoved()) queen.stopTriggeredAnim("main", null);
	}

	static boolean prepareAim(AnimatedSpecimen queen, QueenSkill skill, LivingEntity target) {
		return !skill.continuousBeam() || aim(queen, skill, target, 0);
	}

	void advance(int frame) {
		if (stopped || frame >= skill.duration) {
			return;
		}
		if (skill == QueenSkill.HELIX_BEAM) {
			if (frame >= 0) {
				helix(frame);
			}
			return;
		}
		if (skill == QueenSkill.STAR_BEAM && frame > 0) {
			return;
		}
		if (QueenEffects.valid(queen, target, effects.level)) {
			aim(queen, skill, target, contactTicks);
		} else if (skill.continuousBeam()) {
			// 失去锁定后保留上一刻射线方向，避免原版寻路和注视控制器替施放者重新选敌。
			queen.setYRot(queen.yRotO);
			queen.setYBodyRot(queen.yBodyRotO);
			queen.setYHeadRot(queen.yHeadRotO);
			queen.setXRot(queen.xRotO);
		}
		if (frame < 0) {
			return;
		}
		if (skill == QueenSkill.CATACLYSM_BEAM && frame == 0) {
			queen.triggerAnim("main", skill.animation);
		}

		double radius = switch (skill) {
			case STAR_BEAM -> 0.25;
			case LASER -> 0.75;
			default -> 1.2;
		};
		var start = origin(queen, skill);
		var end = start.add(queen.getLookAngle().scale(skill.range));
		var clip = new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, queen);
		ray(start, effects.level.clip(clip).getLocation(), radius, frame, 0);
	}

	private static Vec3 origin(AnimatedSpecimen queen, QueenSkill skill) {
		return switch (skill) {
			case STAR_BEAM -> {
				var staff = queen.phase() == 2 ? SECOND_STAFF : STAFF;
				var offset = staff.scale(queen.getScale()).subtract(0, queen.getEyeHeight(), 0);
				yield queen.getEyePosition().add(offset.xRot(queen.getXRot() * Mth.DEG_TO_RAD).yRot(-queen.yBodyRot * Mth.DEG_TO_RAD));
			}
			case CATACLYSM_BEAM -> queen.getBoundingBox().getCenter().add(0, 0.35, 0);
			default -> queen.getBoundingBox().getCenter();
		};
	}

	private static boolean aim(AnimatedSpecimen queen, QueenSkill skill, LivingEntity target, int contactTicks) {
		float ratio = switch (skill) {
			case LASER -> contactTicks >= 20 ? 0.5F : 0.8F;
			case CATACLYSM_BEAM -> 1.1F;
			default -> 1;
		};
		var center = target.getBoundingBox().getCenter();
		var offset = center.subtract(origin(queen, skill));
		float yaw = offset.horizontalDistanceSqr() == 0 ? queen.getYRot() : (float) Math.toDegrees(Math.atan2(-offset.x, offset.z));
		float pitch = (float) -Math.toDegrees(Math.atan2(offset.y, offset.horizontalDistance()));
		if (skill == QueenSkill.LASER && Mth.equal(target.getY(), queen.getY())) {
			pitch = 0;
		}
		float limit = skill == QueenSkill.STAR_BEAM ? 90 : 45;
		pitch = Mth.clamp(pitch, -limit, limit);
		float speed = queen.getHeadRotSpeed() * ratio;
		float facing = Mth.approachDegrees(queen.yRotO, yaw, speed);
		float body = Mth.approachDegrees(queen.yBodyRotO, yaw, speed);
		float head = Mth.approachDegrees(queen.yHeadRotO, yaw, speed);
		head = body + Mth.clamp(Mth.wrapDegrees(head - body), -queen.getMaxHeadYRot(), queen.getMaxHeadYRot());
		float tilt = Mth.clamp(Mth.approachDegrees(queen.xRotO, pitch, queen.getMaxHeadXRot() * ratio), -limit, limit);
		queen.setYRot(facing);
		queen.setYBodyRot(body);
		queen.setYHeadRot(head);
		queen.setXRot(tilt);
		queen.getLookControl().setLookAt(center.x, center.y, center.z, 0, Math.abs(tilt));
		return aligned(facing, yaw) && aligned(body, yaw) && aligned(head, yaw) && aligned(tilt, pitch);
	}

	private static boolean aligned(float angle, float target) {
		return Math.abs(Mth.wrapDegrees(angle - target)) <= 0.001F;
	}

	private void helix(int frame) {
		var start = origin(queen, skill);
		float angle = (float) (Math.TAU * (frame + 1) / skill.duration);
		var rotation = new Quaternionf().rotateY(angle).rotateX(angle / 2).rotateZ(angle / 4);
		for (int index = 0; index < 8 && !stopped; index++) {
			var vector = new Vector3f((index & 1) == 0 ? 1 : -1, (index & 2) == 0 ? 1 : -1, (index & 4) == 0 ? 1 : -1);
			rotation.transform(vector);
			var end = start.add(new Vec3(vector.x, vector.y, vector.z).normalize().scale(24));
			var clip = new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty());
			ray(start, effects.level.clip(clip).getLocation(), 0.5, frame, index);
		}
	}

	private void ray(Vec3 start, Vec3 end, double radius, int frame, int index) {
		if (stopped || !QueenCombat.canAct(queen)) return;
		var delta = end.subtract(start);
		double length = delta.length();
		if (length <= (skill == QueenSkill.HELIX_BEAM ? 0.05 : 0)) {
			return;
		}
		double pitch = 90 - Math.toDegrees(Math.atan2(delta.y, delta.horizontalDistance()));
		double yaw = Math.toDegrees(Math.atan2(delta.x, delta.z));
		var pose = new Pose(new CylinderSize(radius, length), start.lerp(end, 0.5), new Vec3(pitch, yaw, 0));
		var contacts = effects.contacts(pose);
		if (skill == QueenSkill.LASER && !contacts.isEmpty()) {
			// 被无敌帧拒绝也算接触，同一刻接触多个敌人只推进一次。
			contactTicks++;
		}
		double snapshot = skill == QueenSkill.STAR_BEAM ? queen.getAttributeValue(Attributes.ATTACK_DAMAGE) : 0;
		for (var enemy : contacts) {
			if (stopped) return;
			if (!QueenEffects.valid(queen, enemy, effects.level)) continue;
			switch (skill) {
				case STAR_BEAM -> effects.damage(enemy, snapshot);
				case LASER -> effects.hit(enemy, 0.5);
				case CATACLYSM_BEAM, HELIX_BEAM -> intervalHit(enemy, frame, index);
			}
			if (stopped || !QueenCombat.canAct(queen)) return;
		}

		if (!stopped && frame % (skill == QueenSkill.HELIX_BEAM ? 4 : 5) == 0) {
			for (int step = 1; step <= 8; step++) {
				var point = start.add(delta.scale(step / 8.0));
				effects.level.sendParticles(ParticleTypes.END_ROD, point.x, point.y, point.z, 1, 0, 0, 0, 0);
			}
		}
	}

	private void intervalHit(LivingEntity enemy, int frame, int index) {
		boolean helix = skill == QueenSkill.HELIX_BEAM;
		var deadlines = nextHit.computeIfAbsent(enemy.getUUID(), ignored -> new int[helix ? 8 : 1]);
		if (frame < deadlines[index] || !effects.hit(enemy, helix ? 0.6 : 0.9) || stopped || !QueenCombat.canAct(queen)) {
			return;
		}
		deadlines[index] = frame + (helix ? 5 : 4);
		var offset = enemy.position().subtract(queen.position());
		if (offset.horizontalDistanceSqr() > 1.0e-4) {
			QueenEffects.push(enemy, offset, helix ? 0.45 : 0.6, helix ? 0.15 : 0.2);
		}
	}
}
