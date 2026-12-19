package org.unitego.abnormalities;

import com.mojang.serialization.Codec;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;
import org.unitego.abnormalities.QueenLines.Event;
import org.unitego.seedoflight.api.combat.EntitySkillCooldownClock;
import org.unitego.seedoflight.api.combat.ResourceBreaks;
import org.unitego.seedoflight.api.combat.CommandSkills.Offer;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class QueenCombat {
	private static final Codec<Map<Identifier, Long>> COOLDOWNS = Codec.unboundedMap(Identifier.CODEC, Codec.LONG);
	private final AnimatedSpecimen queen;
	private final QueenFlight flight;
	private final QueenLines lines = new QueenLines();
	private final int[] weights = new int[QueenSkill.ALL.size()];
	private QueenCast active;
	private PendingAim pendingAim;
	private long continueAttackUntil;
	private long combatStart = -1;
	private long nextDecision;
	private long restUntil;
	private long nextLine;
	private boolean entryBurst;
	private int burstCount;
	private final Set<UUID> pendingMarks = new LinkedHashSet<>();
	private long legacyMarkUntil;

	private record PendingAim(QueenSkill skill, LivingEntity target) { }

	QueenCombat(AnimatedSpecimen queen) {
		this.queen = queen;
		flight = new QueenFlight(queen);
	}

	static boolean canAct(AnimatedSpecimen queen) {
		return queen.isAlive() && !queen.isRemoved() && !queen.isNoAi() && !ResourceBreaks.preventsCombat(queen)
				&& !queen.getPersistentData().contains("containment:core");
	}

	boolean castingBeam() {
		return active != null && active.skill.continuousBeam();
	}

	void interrupt() {
		if (active != null) {
			finish(false, queen.level().getGameTime());
		}
		resetCombat();
	}

	private void resetCombat() {
		flight.stop();
		pendingAim = null;
		if (active != null) active.stop();
		active = null;
		continueAttackUntil = 0;
		combatStart = -1;
		restUntil = 0;
		burstCount = 0;
	}

	private void finish(boolean completed, long now) {
		var cast = active;
		active = null;
		cast.stop();
		if (cast.skill == QueenSkill.LASER || cast.skill == QueenSkill.PILLAR_OF_LIGHT) {
			int cooldown = completed && cast.successful() ? cast.skill.cooldown : QueenSkill.FAILED_SPELL_COOLDOWN;
			EntitySkillCooldownClock.set(queen, cast.skill.id, cooldown);
		} else if (completed && cast.skill == QueenSkill.ATTACK) {
			if (cast.followUp) {
				endAttackSequence();
			} else {
				continueAttackUntil = now + QueenSkill.ATTACK_CONTINUATION;
			}
		}
	}

	private void endAttackSequence() {
		continueAttackUntil = 0;
		EntitySkillCooldownClock.set(queen, QueenSkill.ATTACK.id, QueenSkill.ATTACK_SEQUENCE_COOLDOWN);
	}

	void transition() {
		interrupt();
		entryBurst = queen.phase() == 2;
		lines.say(queen, entryBurst ? Event.PHASE_TWO_TRANSITION : Event.PHASE_THREE_TRANSITION, true);
	}

	private long remaining(QueenSkill skill, long now) {
		long action = active == null || active.canChain(skill, now) ? 0 : Math.max(1, active.endsAt - now);
		if (skill == QueenSkill.ATTACK && continueAttackUntil > 0 && now >= continueAttackUntil) {
			action = Math.max(action, QueenSkill.ATTACK_SEQUENCE_COOLDOWN);
		}
		return Math.max(EntitySkillCooldownClock.remaining(queen, skill.id), action);
	}

	List<Offer> offers() {
		if (pendingAim != null) return List.of();
		long now = queen.level().getGameTime();
		var offers = new ArrayList<Offer>();
		for (var skill : QueenSkill.ALL) {
			if (skill.supports(queen.phase())) offers.add(new Offer(skill.id, skill.range > 0,
					Math.clamp(remaining(skill, now), 0, Integer.MAX_VALUE)));
		}
		return offers;
	}

	boolean command(Identifier id, Mob target) {
		for (var skill : QueenSkill.ALL) {
			if (skill.id.equals(id)) return start(skill, target, null, true);
		}
		return false;
	}

	double commandPositionRange(Identifier id) {
		var skill = QueenSkill.STARFALL;
		return skill.id.equals(id) && skill.supports(queen.phase()) ? skill.range : 0;
	}

	boolean commandAt(Identifier id, Vec3 position) {
		return position != null && commandPositionRange(id) > 0 && start(QueenSkill.STARFALL, null, position, true);
	}

	boolean start(QueenSkill skill, LivingEntity target) {
		return start(skill, target, null, false);
	}

	private boolean start(QueenSkill skill, LivingEntity target, Vec3 position) {
		return start(skill, target, position, false);
	}

	private boolean start(QueenSkill skill, LivingEntity target, Vec3 position, boolean commanded) {
		if (!(queen.level() instanceof ServerLevel level) || pendingAim != null || !canAct(queen)
				|| !skill.supports(queen.phase())) return false;

		long now = level.getGameTime();
		if (remaining(skill, now) > 0) return false;
		if (position == null && skill.range > 0 && (target == null || !QueenEffects.valid(queen, target, level)
				|| !skill.reaches(Math.sqrt(queen.distanceToSqr(target))) || !queen.hasLineOfSight(target))) return false;
		if (skill == QueenSkill.PURIFICATION && !QueenEffects.needsPurification(queen)) return false;
		if (position == null && !QueenBeams.prepareAim(queen, skill, target)) {
			if (!commanded) {
				nextDecision = now + 1;
				return false;
			}
			pendingAim = new PendingAim(skill, target);
			queen.getNavigation().stop();
			if (queen.hovering()) queen.hover(Vec3.ZERO);
			return true;
		}

		var cast = new QueenCast(new QueenEffects(level, queen), skill, now,
				skill == QueenSkill.ATTACK && (active != null || continueAttackUntil > now));
		if (!cast.prepare(target, position)) return false;
		if (active != null) {
			finish(skill == QueenSkill.ATTACK, now);
			if (skill != QueenSkill.ATTACK) endAttackSequence();
		}
		if (skill == QueenSkill.ATTACK) continueAttackUntil = 0;
		if (skill == QueenSkill.HELIX_BEAM) entryBurst = false;
		active = cast;
		EntitySkillCooldownClock.set(queen, skill.id, skill.cooldown);
		queen.getNavigation().stop();
		if (skill.continuousBeam()) queen.setDeltaMovement(Vec3.ZERO);
		if (skill == QueenSkill.DASH || skill == QueenSkill.HATRED_CHARGE || skill == QueenSkill.BLINK) flight.stop();
		else if (queen.hovering()) queen.hover(Vec3.ZERO);
		queen.triggerAnim("main", cast.animation(queen.phase()));
		if (skill == QueenSkill.MARK) lines.say(queen, Event.MARK_VILLAIN, true);
		else if (skill == QueenSkill.LASER) lines.say(queen, queen.phase() == 1 ? Event.PHASE_ONE_LASER : Event.PHASE_TWO_LASER, true);
		else if (queen.phase() == 3) lines.say(queen, Event.PHASE_THREE_WHISPER, false);
		else if (queen.phase() == 2) lines.say(queen, skill == QueenSkill.SWEEP ? Event.PHASE_TWO_SWEEP_BURST : Event.PHASE_TWO_ATTACK, false);
		else lines.say(queen, Event.PHASE_ONE_SPELL, false);
		return true;
	}

	void tick(ServerLevel level) {
		long now = level.getGameTime();
		if (!pendingMarks.isEmpty()) restoreMarks(level, now);
		if (!canAct(queen)) {
			if (active != null || pendingAim != null || combatStart >= 0 || continueAttackUntil > 0) interrupt();
			return;
		}
		if (continueAttackUntil > 0 && now >= continueAttackUntil) {
			endAttackSequence();
		}
		if (active != null) {
			var cast = active;
			if (castingBeam()) queen.getNavigation().stop();
			boolean valid = cast.advance(now);
			// 伤害回调可能触发反伤、转阶段或眩晕，已经取消的动作不能再次完成。
			if (active != cast) return;
			if (!canAct(queen)) interrupt();
			else if (!valid || now >= cast.endsAt) finish(valid, now);
			return;
		}
		if (pendingAim != null) {
			var request = pendingAim;
			pendingAim = null;
			start(request.skill(), request.target(), null, true);
			return;
		}
		var target = queen.getTarget();
		if (target == null || !QueenEffects.valid(queen, target, level)) {
			if (combatStart >= 0) {
				flight.stop();
				combatStart = -1;
				burstCount = 0;
				restUntil = 0;
			}
			return;
		}
		if (combatStart < 0) {
			combatStart = now;
			nextDecision = now + 6;
			nextLine = now + 55;
			if (queen.phase() == 1) lines.say(queen, Event.ENGAGE, true);
		}
		if (now >= nextLine) {
			lines.say(queen, switch (queen.phase()) {
				case 1 -> Event.PHASE_ONE_MONOLOGUE;
				case 2 -> Event.PHASE_TWO_MONOLOGUE;
				default -> Event.PHASE_THREE_WHISPER;
			}, false);
			nextLine = now + (queen.phase() == 1 ? 55 : queen.phase() == 2 ? 38 : 45);
		}
		if (entryBurst) {
			if (!flight.risingForEntry(target) && !start(QueenSkill.HELIX_BEAM, target)) {
				entryBurst = false;
				flight.stop();
			}
			return;
		}
		if (now < restUntil) {
			queen.getNavigation().stop();
			if (queen.hovering()) queen.hover(Vec3.ZERO);
			return;
		}
		flight.update(target, now);
		if (now < nextDecision || !queen.hasLineOfSight(target)) return;
		nextDecision = now + 6;
		choose(level, target, now);
		if (active != null) nextDecision = now + switch (queen.phase()) {
			case 1 -> Mth.nextInt(queen.getRandom(), 15, 25);
			case 2 -> Mth.nextInt(queen.getRandom(), 4, 10);
			default -> Mth.nextInt(queen.getRandom(), 2, 6);
		};
	}

	// 旧独立档把到期刻存在女皇身上。目标可能稍后入场，交给效果系统后即使被驱散也不再补发。
	private void restoreMarks(ServerLevel level, long now) {
		if (now >= legacyMarkUntil) {
			pendingMarks.clear();
			return;
		}
		int remaining = Math.clamp(legacyMarkUntil - now, 1, QueenMobEffects.MARK_TICKS);
		var targets = pendingMarks.iterator();
		while (targets.hasNext()) {
			if (level.getEntity(targets.next()) instanceof LivingEntity target) {
				targets.remove();
				if (target.isAlive() && !target.hasEffect(QueenMobEffects.HATRED_MARK)) {
					target.addEffect(new MobEffectInstance(QueenMobEffects.HATRED_MARK, remaining));
				}
			}
		}
	}

	private void offensiveCast(long now) {
		if (queen.phase() == 2 && ++burstCount == 3) {
			burstCount = 0;
			restUntil = now + 18;
			lines.say(queen, Event.PHASE_TWO_BREATHER, false);
		}
	}

	private void choose(ServerLevel level, LivingEntity target, long now) {
		int phase = queen.phase();
		double distance = queen.distanceTo(target);
		boolean markedTarget = target.hasEffect(QueenMobEffects.HATRED_MARK);
		if (phase != 3) {
			if (start(QueenSkill.PURIFICATION, target)) return;
			if (!queen.hasEffect(QueenMobEffects.QUEEN_DAMAGE_REDUCTION) && (phase == 1 || queen.getHealth() <= queen.getMaxHealth() * 0.6F)
					&& start(QueenSkill.DAMAGE_REDUCTION, target)) return;
			if (!markedTarget && start(QueenSkill.MARK, target)) return;
			if (distance >= 24 && start(QueenSkill.TELEPORT, target)) return;
			if (now - combatStart >= (phase == 1 ? 240 : 80) && QueenSkill.LASER.reaches(distance)
					&& remaining(QueenSkill.LASER, now) == 0 && (phase == 2 || markedTarget || queen.getRandom().nextFloat() < 0.25F)) {
				if (start(QueenSkill.LASER, target)) offensiveCast(now);
				return;
			}
		}
		var enemies = QueenEffects.near(level, queen, queen.position(), phase == 3 ? 6.5 : 10);
		int melee = (int) enemies.stream().filter(enemy -> queen.distanceToSqr(enemy) <= 16).count();
		int total = 0;
		for (var skill : QueenSkill.ALL) {
			int nearby = skill == QueenSkill.CONVERGENT || skill == QueenSkill.TAIL_WHIP ? enemies.size() : melee;
			int weight = remaining(skill, now) > 0 ? 0 : skill.weight(phase, distance, nearby, markedTarget);
			weights[skill.ordinal()] = weight;
			total += weight;
		}
		if (total == 0) return;
		int ticket = queen.getRandom().nextInt(total);
		for (var skill : QueenSkill.ALL) {
			ticket -= weights[skill.ordinal()];
			if (ticket < 0) {
				if (start(skill, target)) {
					offensiveCast(now);
				}
				return;
			}
		}
	}

	void save(ValueOutput output) {
		output.putBoolean("QueenEntry", entryBurst);
		if (!pendingMarks.isEmpty() && legacyMarkUntil > queen.level().getGameTime()) {
			output.store("QueenMarked", UUIDUtil.CODEC, pendingMarks.iterator().next());
			if (pendingMarks.size() > 1) {
				output.store("QueenMarkTargets", UUIDUtil.CODEC.listOf(), List.copyOf(pendingMarks));
			}
			output.putLong("QueenMarkUntil", legacyMarkUntil);
		}
	}

	void load(ValueInput input) {
		resetCombat();
		// Early standalone saves stored world deadlines. Convert only known skills lacking a remaining-tick entry.
		var legacy = input.read("QueenCooldowns", COOLDOWNS).orElse(Map.of());
		long now = queen.level().getGameTime();
		for (var skill : QueenSkill.ALL) {
			long deadline = legacy.getOrDefault(skill.id, 0L);
			if (deadline > now && EntitySkillCooldownClock.remaining(queen, skill.id) == 0) {
				EntitySkillCooldownClock.set(queen, skill.id, deadline - now);
			}
		}
		entryBurst = queen.phase() == 2 && input.getBooleanOr("QueenEntry", false);
		pendingMarks.clear();
		legacyMarkUntil = input.getLongOr("QueenMarkUntil", 0);
		if (legacyMarkUntil > now) {
			input.read("QueenMarked", UUIDUtil.CODEC).ifPresent(pendingMarks::add);
			input.read("QueenMarkTargets", UUIDUtil.CODEC.listOf()).ifPresent(pendingMarks::addAll);
		}
	}
}
