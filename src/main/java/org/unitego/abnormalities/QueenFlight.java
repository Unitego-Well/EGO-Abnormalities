package org.unitego.abnormalities;

import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

final class QueenFlight {
	private final AnimatedSpecimen queen;
	private long nextTurn;
	private int side = 1;
	private long assistUntil;
	private long stalledSince = -1;
	private Vec3 lastPosition;

	QueenFlight(AnimatedSpecimen queen) { this.queen = queen; }

	void stop() {
		queen.hover(null);
		nextTurn = assistUntil = 0;
		stalledSince = -1;
		lastPosition = null;
	}

	boolean risingForEntry(LivingEntity target) {
		if (queen.phaseProtected()) {
			double remaining = ground() + 3 - queen.getY();
			if (remaining > 0.6) {
				queen.hover(new Vec3(0, Math.clamp(remaining * 0.25, 0.05, 0.35), 0));
				queen.getLookControl().setLookAt(target, 45, 45);
				return true;
			}
		}
		queen.hover(Vec3.ZERO);
		return false;
	}

	void update(LivingEntity target, long now) {
		if (queen.phase() == 3 || queen.isPassenger()) {
			stop();
			return;
		}
		if (queen.phase() == 2) {
			if (target.getY() - queen.getY() >= 2.5 || stalled(target, now)) assistUntil = now + 70;
			if (now >= assistUntil) {
				queen.hover(null);
				return;
			}
		}
		if (now >= nextTurn) {
			side = queen.getRandom().nextBoolean() ? 1 : -1;
			nextTurn = now + Mth.nextInt(queen.getRandom(), 45, 90);
		}
		queen.getNavigation().stop();
		queen.getLookControl().setLookAt(target, 45, 45);
		queen.hover(velocity(queen.phase(), target.position().subtract(queen.position()), ground() - queen.getY(), queen.getYRot(), side));
	}

	private boolean stalled(LivingEntity target, long now) {
		if (lastPosition == null || queen.distanceToSqr(target) <= 9 || lastPosition.distanceToSqr(queen.position()) > 0.25) {
			lastPosition = queen.position();
			stalledSince = now;
			return false;
		}
		return now - stalledSince >= 30;
	}

	private double ground() {
		var position = queen.blockPosition().mutable();
		var level = queen.level();
		int minimum = Math.max(level.getMinY(), position.getY() - 12);
		while (position.getY() > minimum) {
			var shape = level.getBlockState(position).getCollisionShape(level, position);
			if (!shape.isEmpty()) return position.getY() + shape.max(Direction.Axis.Y);
			position.move(Direction.DOWN);
		}
		return queen.getY() - 2.2;
	}

	static Vec3 velocity(int phase, Vec3 relative, double floor, float yaw, int side) {
		var horizontal = relative.multiply(1, 0, 1);
		double distance = horizontal.length();
		var forward = distance > 1.0e-4 ? horizontal.scale(1 / distance) : Vec3.directionFromRotation(0, yaw);
		var right = new Vec3(-forward.z, 0, forward.x).scale(side);
		double speed = phase == 1 ? 0.34 : 0.42;
		Vec3 desired;
		if (distance < (phase == 1 ? 8 : 3)) desired = forward.scale(-speed * 0.85).add(right.scale(speed * 0.55));
		else if (distance > (phase == 1 ? 15 : 10)) desired = forward.scale(speed).add(right.scale(speed * 0.25));
		else desired = right.scale(speed * 0.72);
		double height = Math.min(Math.max(floor + 2.2, relative.y + 1.4), Math.max(floor, relative.y) + 4);
		return desired.add(0, Math.clamp(height * 0.18, -0.25, 0.28), 0);
	}
}
