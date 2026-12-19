package org.unitego.abnormalities;

import com.mojang.serialization.Codec;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectCategory;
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
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class QueenCombat {
	private static final Codec<Map<Identifier, Long>> COOLDOWNS = Codec.unboundedMap(Identifier.CODEC, Codec.LONG);
	private final AnimatedSpecimen queen;
	private final QueenFlight flight;
	private final QueenLines lines = new QueenLines();
	private final int[] weights = new int[QueenSkill.ALL.size()];
	private QueenSkill active;
	private UUID victim;
	private long started;
	private long combatStart = -1;
	private long nextDecision;
	private long restUntil;
	private long nextLine;
	private boolean entryBurst;
	private int burstCount;
	private UUID marked;
	private long markUntil;

	QueenCombat(AnimatedSpecimen queen) {
		this.queen = queen;
		flight = new QueenFlight(queen);
	}

	void interrupt() {
		flight.stop();
		active = null;
		victim = null;
		combatStart = -1;
		restUntil = 0;
		burstCount = 0;
	}

	void transition() {
		interrupt();
		entryBurst = queen.phase() == 2;
		lines.say(queen, entryBurst ? Event.PHASE_TWO_TRANSITION : Event.PHASE_THREE_TRANSITION, true);
	}

	private long remaining(QueenSkill skill, long now) {
		long action = active == null ? 0 : Math.max(1, started + active.length - now);
		return Math.max(EntitySkillCooldownClock.remaining(queen, skill.id), action);
	}

	List<Offer> offers() {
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
			if (skill.id.equals(id)) return start(skill, target);
		}
		return false;
	}

	boolean start(QueenSkill skill, LivingEntity target) {
		if (!(queen.level() instanceof ServerLevel level) || !queen.isAlive() || queen.isNoAi() || active != null
				|| ResourceBreaks.preventsCombat(queen) || !skill.supports(queen.phase()) || queen.getPersistentData().contains("containment:core")) return false;
		long now = level.getGameTime();
		if (remaining(skill, now) > 0 || skill.range > 0 && (target == null || !QueenEffects.valid(queen, target, level)
				|| !skill.reaches(queen.distanceTo(target)) || !queen.hasLineOfSight(target))) return false;
		active = skill;
		victim = skill.range == 0 ? null : target.getUUID();
		started = now;
		EntitySkillCooldownClock.set(queen, skill.id, skill.cooldown);
		queen.getNavigation().stop();
		if (skill == QueenSkill.DASH || skill == QueenSkill.HATRED_CHARGE) flight.stop();
		else if (queen.hovering()) queen.hover(Vec3.ZERO);
		queen.triggerAnim("main", skill.animation);
		if (skill == QueenSkill.MARK) lines.say(queen, Event.MARK_VILLAIN, true);
		else if (skill == QueenSkill.LASER) lines.say(queen, queen.phase() == 1 ? Event.PHASE_ONE_LASER : Event.PHASE_TWO_LASER, true);
		else if (queen.phase() == 3) lines.say(queen, Event.PHASE_THREE_WHISPER, false);
		else if (queen.phase() == 2) lines.say(queen, skill == QueenSkill.SWEEP ? Event.PHASE_TWO_SWEEP_BURST : Event.PHASE_TWO_ATTACK, false);
		else lines.say(queen, Event.PHASE_ONE_SPELL, false);
		return true;
	}

	void tick(ServerLevel level) {
		if (!queen.isAlive() || queen.isNoAi() || ResourceBreaks.preventsCombat(queen) || queen.getPersistentData().contains("containment:core")) {
			if (active != null || combatStart >= 0) interrupt();
			return;
		}
		long now = level.getGameTime();
		if (active != null) {
			advance(level, now);
			return;
		}
		var target = queen.getTarget();
		if (target == null || !QueenEffects.valid(queen, target, level)) {
			if (combatStart >= 0) interrupt();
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
		if (now < restUntil) {
			queen.getNavigation().stop();
			if (queen.hovering()) queen.hover(Vec3.ZERO);
			return;
		}
		flight.update(target, now);
		if (now < nextDecision || !queen.hasLineOfSight(target)) return;
		nextDecision = now + 6;
		if (entryBurst && start(QueenSkill.HELIX_BEAM, target)) { entryBurst = false; return; }
		choose(level, target, now);
		if (active != null) nextDecision = now + switch (queen.phase()) {
			case 1 -> Mth.nextInt(queen.getRandom(), 15, 25);
			case 2 -> Mth.nextInt(queen.getRandom(), 4, 10);
			default -> Mth.nextInt(queen.getRandom(), 2, 6);
		};
	}

	private void advance(ServerLevel level, long now) {
		var skill = active;
		var target = victim == null ? queen : level.getEntity(victim) instanceof LivingEntity living ? living : null;
		if (target == null || target != queen && !QueenEffects.valid(queen, target, level)) {
			active = null;
			return;
		}
		if (target != queen) queen.getLookControl().setLookAt(target, 45, 45);
		long elapsed = now - started;
		if (elapsed >= skill.length) {
			active = null;
			if (queen.phase() == 2 && ++burstCount == 3) {
				burstCount = 0;
				restUntil = now + 18;
				lines.say(queen, Event.PHASE_TWO_BREATHER, false);
			}
			return;
		}
		int frame = (int) elapsed - Math.max(1, skill.windup);
		if (frame < 0 || frame >= Math.max(1, skill.duration)) return;
		if (target != queen && (!queen.hasLineOfSight(target) || queen.distanceTo(target) > skill.range + 1)) return;
		if (skill == QueenSkill.MARK) {
			marked = target.getUUID();
			markUntil = now + 1200;
		}
		QueenEffects.apply(level, queen, target, skill, frame, now < markUntil ? marked : null);
	}

	private void choose(ServerLevel level, LivingEntity target, long now) {
		int phase = queen.phase();
		double distance = queen.distanceTo(target);
		boolean markedTarget = now < markUntil && target.getUUID().equals(marked);
		if (phase != 3) {
			if (queen.getActiveEffects().stream().anyMatch(effect -> effect.getEffect().value().getCategory() == MobEffectCategory.HARMFUL)
					&& start(QueenSkill.PURIFICATION, target)) return;
			if ((phase == 1 || queen.getHealth() <= queen.getMaxHealth() * 0.6) && start(QueenSkill.DAMAGE_REDUCTION, target)) return;
			if (!markedTarget && start(QueenSkill.MARK, target)) return;
			if (distance >= 24 && start(QueenSkill.TELEPORT, target)) return;
			if (now - combatStart >= (phase == 1 ? 240 : 80) && (phase == 2 || markedTarget || queen.getRandom().nextFloat() < 0.25F)
					&& start(QueenSkill.LASER, target)) return;
		}
		int nearby = QueenEffects.near(level, queen, queen.position(), 10).size();
		int total = 0;
		for (var skill : QueenSkill.ALL) {
			int weight = remaining(skill, now) > 0 ? 0 : skill.weight(phase, distance, nearby, markedTarget);
			weights[skill.ordinal()] = weight;
			total += weight;
		}
		if (total == 0) return;
		int ticket = queen.getRandom().nextInt(total);
		for (var skill : QueenSkill.ALL) {
			ticket -= weights[skill.ordinal()];
			if (ticket < 0) { start(skill, target); return; }
		}
	}

	void save(ValueOutput output) {
		output.putBoolean("QueenEntry", entryBurst);
		output.storeNullable("QueenMarked", UUIDUtil.CODEC, marked);
		output.putLong("QueenMarkUntil", markUntil);
	}

	void load(ValueInput input) {
		interrupt();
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
		marked = input.read("QueenMarked", UUIDUtil.CODEC).orElse(null);
		markUntil = input.getLongOr("QueenMarkUntil", 0);
	}
}
