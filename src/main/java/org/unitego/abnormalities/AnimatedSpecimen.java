package org.unitego.abnormalities;

import com.geckolib.animatable.GeoEntity;
import com.geckolib.animatable.instance.AnimatableInstanceCache;
import com.geckolib.animatable.manager.AnimatableManager;
import com.geckolib.animation.AnimationController;
import com.geckolib.animation.RawAnimation;
import com.geckolib.animation.object.PlayState;
import com.geckolib.util.GeckoLibUtil;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;
import org.unitego.abnormalities.CatalogEntities.Signature;
import org.unitego.abnormalities.CatalogEntities.StandIn;
import org.unitego.abnormalities.CatalogEntities.Visual;
import org.unitego.seedoflight.api.combat.CombatAttributes;
import org.unitego.seedoflight.api.combat.CommandSkills;
import org.unitego.seedoflight.api.control.Stun;

import java.util.List;

final class AnimatedSpecimen extends StandIn implements GeoEntity, CommandSkills, Stun.Interruptible {
	private static final EntityDataAccessor<Integer> PHASE = SynchedEntityData.defineId(AnimatedSpecimen.class, EntityDataSerializers.INT);
	private static final EntityDataAccessor<Boolean> HOVERING = SynchedEntityData.defineId(AnimatedSpecimen.class, EntityDataSerializers.BOOLEAN);
	private static final Identifier POWER = Identifier.parse("lobecorp:queen_phase_two_attack_damage");
	private static final Identifier HEALTH = Identifier.parse("lobecorp:queen_phase_three_max_health");
	private static final RawAnimation IDLE = RawAnimation.begin().thenLoop("idle");
	private static final RawAnimation WALK = RawAnimation.begin().thenLoop("walk");
	private static final RawAnimation MOVE = RawAnimation.begin().thenLoop("move");
	private static final RawAnimation HOVER = RawAnimation.begin().thenLoop("hover");
	private static final RawAnimation FLY = RawAnimation.begin().thenLoop("fly");
	private Vec3 hoverVelocity = Vec3.ZERO;
	private final AnimatableInstanceCache cache = GeckoLibUtil.createInstanceCache(this);
	private final Signature signature;
	private final DamageScope damage = new DamageScope();
	private final QueenCombat combat;
	private int protectedTicks;

	AnimatedSpecimen(EntityType<AnimatedSpecimen> type, Level level, Visual visual, Signature signature) {
		super(type, level, visual);
		this.signature = signature;
		combat = signature == Signature.QUEEN ? new QueenCombat(this) : null;
	}

	static AttributeSupplier attributes(Signature signature) {
		var builder = createMobAttributes();
		if (signature == Signature.QUEEN) {
			builder.add(CombatAttributes.SKILL_COOLDOWN_SPEED).add(Attributes.MAX_HEALTH, 500).add(Attributes.ATTACK_DAMAGE, 8).add(Attributes.MOVEMENT_SPEED, 0.22)
					.add(Attributes.FOLLOW_RANGE, 40).add(Attributes.FLYING_SPEED, 0.6).add(Attributes.KNOCKBACK_RESISTANCE, 1);
		} else {
			builder.add(Attributes.ATTACK_DAMAGE, 3).add(CombatAttributes.EROSION, 1).add(CombatAttributes.SOUL, 1);
		}
		return builder.build();
	}

	@Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(PHASE, 1);
		builder.define(HOVERING, false);
	}
	int phase() { return getEntityData().get(PHASE); }
	boolean phaseProtected() { return protectedTicks > 0; }
	boolean hovering() { return getEntityData().get(HOVERING); }
	boolean starsActive() { return combat != null && QueenCombat.canAct(this); }
	boolean starTarget(LivingEntity target) {
		return starsActive() && level() instanceof ServerLevel level && QueenEffects.valid(this, target, level);
	}

	void hover(Vec3 velocity) {
		boolean active = velocity != null;
		if (active != hovering()) {
			getEntityData().set(HOVERING, active);
			resetFallDistance();
		}
		hoverVelocity = active ? velocity : Vec3.ZERO;
	}

	@Override public void travel(Vec3 movement) {
		if (combat != null && combat.castingBeam() && !isNoAi()) {
			setDeltaMovement(Vec3.ZERO);
			return;
		}
		if (!hovering() || level().isClientSide() || isNoAi()) {
			super.travel(movement);
			return;
		}
		var velocity = getDeltaMovement().lerp(hoverVelocity, 0.25);
		setDeltaMovement(velocity);
		move(MoverType.SELF, velocity);
		setDeltaMovement(getDeltaMovement().scale(0.88));
		resetFallDistance();
		calculateEntityAnimation(false);
	}

	static final class DamageScope {
		private int depth;
		private boolean intercept;
		private boolean pending;
		boolean enter(boolean protect) {
			boolean previous = intercept;
			intercept = protect;
			depth++;
			return previous;
		}
		boolean lethal(float health) {
			if (!intercept || health > 0) return false;
			pending = true;
			return true;
		}
		boolean exit(boolean previous) {
			intercept = previous;
			if (--depth > 0 || !pending) return false;
			pending = false;
			return true;
		}
	}

	@Override public void setHealth(float health) {
		super.setHealth(damage != null && damage.lethal(health) ? 1 : health);
	}

	@Override public boolean hurtServer(ServerLevel level, DamageSource source, float amount) {
		if (signature == Signature.RABBITS) {
			boolean accepted = super.hurtServer(level, source, amount);
			if (accepted) triggerAnim("main", "hit");
			return accepted;
		}
		boolean bypass = source.is(DamageTypeTags.BYPASSES_INVULNERABILITY);
		if (!bypass && protectedTicks > 0) return false;
		boolean previous = damage.enter(!bypass && phase() < 3);
		try {
			return super.hurtServer(level, source, amount);
		} finally {
			if (damage.exit(previous) && isAlive()) {
				setPhase(phase() + 1);
				super.setHealth(getMaxHealth());
				protectedTicks = 40;
				combat.transition();
			}
		}
	}

	private void setPhase(int phase) {
		getEntityData().set(PHASE, phase);
		var attack = getAttribute(Attributes.ATTACK_DAMAGE);
		if (phase >= 2 && attack != null && !attack.hasModifier(POWER)) {
			attack.addTransientModifier(new AttributeModifier(POWER, 0.25, AttributeModifier.Operation.ADD_MULTIPLIED_BASE));
		}
		var health = getAttribute(Attributes.MAX_HEALTH);
		if (phase == 3 && health != null && !health.hasModifier(HEALTH)) {
			health.addPermanentModifier(new AttributeModifier(HEALTH, 900, AttributeModifier.Operation.ADD_VALUE));
		}
		refreshDimensions();
	}

	@Override public void tick() {
		super.tick();
		if (protectedTicks > 0) protectedTicks--;
		if (combat != null && level() instanceof ServerLevel level) combat.tick(level);
	}

	@Override void escaped(boolean active) {
		super.escaped(active);
		if (!active && combat != null) combat.interrupt();
	}

	@Override public void onRemovedFromLevel() {
		if (combat != null && level() instanceof ServerLevel) combat.interrupt();
		super.onRemovedFromLevel();
	}

	@Override public void interruptForStun() {
		if (combat != null) {
			combat.interrupt();
		}
	}

	@Override public List<Offer> commandSkills() {
		return combat == null || getPersistentData().contains("containment:core") ? List.of() : combat.offers();
	}

	@Override public boolean commandSkill(Identifier id, Mob target) {
		return combat != null && combat.command(id, target);
	}

	@Override public double commandPositionRange(Identifier id) {
		return combat == null ? 0 : combat.commandPositionRange(id);
	}

	@Override public boolean commandSkillAt(Identifier id, Vec3 position) {
		return combat != null && combat.commandAt(id, position);
	}

	@Override public boolean doHurtTarget(ServerLevel level, Entity victim) {
		if (combat != null) return victim instanceof LivingEntity living && combat.start(phase() == 3 ? QueenSkill.MONSTER_BITE : QueenSkill.ATTACK, living);
		return super.doHurtTarget(level, victim);
	}

	@Override protected void addAdditionalSaveData(ValueOutput output) {
		super.addAdditionalSaveData(output);
		if (combat != null) {
			output.putInt("Phase", phase());
			output.putInt("QueenProtection", protectedTicks);
			combat.save(output);
		}
	}
	@Override protected void readAdditionalSaveData(ValueInput input) {
		super.readAdditionalSaveData(input);
		if (combat != null) {
			setPhase(Math.clamp(input.getIntOr("Phase", 1), 1, 3));
			protectedTicks = Math.clamp(input.getIntOr("QueenProtection", 0), 0, 40);
			combat.load(input);
		}
	}

	@Override public AnimatableInstanceCache getAnimatableInstanceCache() { return cache; }
	@Override public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
		if (signature == Signature.RABBITS) {
			controllers.add(new AnimationController<AnimatedSpecimen>("main", 0, state -> PlayState.STOP)
					.triggerableAnim("hit", RawAnimation.begin().thenPlay("animation.training_rabbits.new")));
		} else {
			var controller = new AnimationController<AnimatedSpecimen>("main", 3, state -> {
				if (hovering()) return state.setAndContinue(state.isMoving() ? FLY : HOVER);
				return state.setAndContinue(!state.isMoving() ? IDLE : phase() == 3 ? MOVE : WALK);
			});
			QueenSkill.ALL.stream().map(skill -> skill.animation).distinct().forEach(name ->
					controller.triggerableAnim(name, RawAnimation.begin().thenPlay(name)));
			controller.triggerableAnim("attack2", RawAnimation.begin().thenPlay("attack2"));
			controller.triggerableAnim("aim2", RawAnimation.begin().thenPlay("aim2"));
			controllers.add(controller);
		}
	}
}
