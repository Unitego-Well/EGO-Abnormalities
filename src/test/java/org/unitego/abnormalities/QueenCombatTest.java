package org.unitego.abnormalities;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.damagesource.DamageContainer;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;
import org.mockito.MockedStatic;
import org.unitego.seedoflight.api.combat.CombatAttachments;
import org.unitego.seedoflight.api.combat.CombatAttributes;
import org.unitego.seedoflight.api.combat.CombatRelations;
import org.unitego.seedoflight.api.combat.EntitySkillCooldownClock;
import org.unitego.seedoflight.api.control.Stun;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.unitego.abnormalities.QueenSkill.*;

class QueenCombatTest {
	private final AnimatedSpecimen queen = mock(AnimatedSpecimen.class, withSettings().mockMaker(MockMakers.INLINE));
	private final ServerLevel level = mock(ServerLevel.class, withSettings().mockMaker(MockMakers.INLINE));
	private final QueenCombat combat = new QueenCombat(queen);
	private final List<LivingEntity> enemies = new ArrayList<>();
	private Map<Identifier, Long> cooldowns = Map.of();
	private long now;
	private double wall = 40;
	private MockedStatic<PacketDistributor> packets;
	private MockedStatic<CombatRelations> alliances;
	private Mob target;

	@BeforeEach
	@SuppressWarnings("unchecked")
	void setup() {
		packets = mockStatic(PacketDistributor.class, withSettings().mockMaker(MockMakers.INLINE));
		alliances = mockStatic(CombatRelations.class, withSettings().mockMaker(MockMakers.INLINE));
		var relations = mock(CombatRelations.class);
		alliances.when(() -> CombatRelations.get(null)).thenReturn(relations);
		var navigation = mock(PathNavigation.class);
		var look = mock(LookControl.class);
		when(queen.getNavigation()).thenReturn(navigation);
		when(queen.getLookControl()).thenReturn(look);
		when(queen.getPersistentData()).thenReturn(new CompoundTag());
		when(queen.level()).thenReturn(level);
		when(queen.isAlive()).thenReturn(true);
		when(queen.phase()).thenReturn(1);
		when(queen.getUUID()).thenReturn(UUID.randomUUID());
		when(queen.position()).thenReturn(Vec3.ZERO);
		when(queen.getBoundingBox()).thenReturn(new AABB(-0.5, 0, -0.5, 0.5, 2, 0.5));
		when(queen.getLookAngle()).thenReturn(new Vec3(0, 0, 1));
		when(queen.getHeadRotSpeed()).thenReturn(10);
		when(queen.getMaxHeadYRot()).thenReturn(75);
		when(queen.getMaxHeadXRot()).thenReturn(40);
		when(queen.getEyePosition()).thenReturn(new Vec3(0, 1.6, 0));
		when(queen.getEyeHeight()).thenReturn(1.6F);
		when(queen.getScale()).thenReturn(1F);
		when(queen.getAttributeValue(Attributes.ATTACK_DAMAGE)).thenReturn(8.0);
		when(queen.canAttack(any(LivingEntity.class))).thenReturn(true);
		when(queen.hasLineOfSight(any(LivingEntity.class))).thenReturn(true);
		when(queen.getExistingDataOrNull(CombatAttachments.SKILL_COOLDOWNS)).thenAnswer(call -> cooldowns);
		doAnswer(call -> {
			var previous = cooldowns;
			cooldowns = call.getArgument(1);
			return previous;
		}).when(queen).setData(eq(CombatAttachments.SKILL_COOLDOWNS), anyMap());

		var registries = mock(RegistryAccess.class);
		Registry<DamageType> types = mock(Registry.class);
		Holder.Reference<DamageType> skill = mock(Holder.Reference.class, withSettings().mockMaker(MockMakers.INLINE));
		when(level.registryAccess()).thenReturn(registries);
		when(registries.lookupOrThrow(Registries.DAMAGE_TYPE)).thenReturn(types);
		when(types.getOrThrow(ResourceKey.create(Registries.DAMAGE_TYPE, Identifier.parse("lobecorp:implicit_red_skill")))).thenReturn(skill);
		when(level.getGameTime()).thenAnswer(call -> now);
		when(level.clip(any(ClipContext.class))).thenAnswer(call -> {
			ClipContext clip = call.getArgument(0);
			var end = clip.getTo();
			return BlockHitResult.miss(new Vec3(end.x, end.y, Math.min(wall, end.z)), Direction.NORTH, BlockPos.ZERO);
		});
		when(level.getEntitiesOfClass(eq(LivingEntity.class), any(AABB.class), any())).thenAnswer(call -> {
			AABB bounds = call.getArgument(1);
			Predicate<LivingEntity> filter = call.getArgument(2);
			return enemies.stream().filter(enemy -> bounds.intersects(enemy.getBoundingBox())).filter(filter).toList();
		});
		target = enemy(0, 10);
	}

	@AfterEach
	void tearDown() {
		alliances.close();
		packets.close();
	}

	private Mob enemy(double x, double z) {
		var mob = mock(Mob.class, withSettings().mockMaker(MockMakers.INLINE));
		var id = UUID.randomUUID();
		when(mob.getUUID()).thenReturn(id);
		when(level.getEntity(id)).thenReturn(mob);
		when(mob.level()).thenReturn(level);
		when(mob.isAlive()).thenReturn(true);
		when(mob.isAttackable()).thenReturn(true);
		when(mob.attackable()).thenReturn(true);
		when(mob.getDeltaMovement()).thenReturn(Vec3.ZERO);
		when(mob.hurtServer(eq(level), any(DamageSource.class), anyFloat())).thenReturn(true);
		move(mob, new Vec3(x, 0, z));
		enemies.add(mob);
		return mob;
	}

	private void move(Mob mob, Vec3 position) {
		when(mob.position()).thenReturn(position);
		when(mob.getY()).thenReturn(position.y);
		when(mob.getBoundingBox()).thenReturn(new AABB(-0.25, 0, -0.25, 0.25, 2, 0.25).move(position));
		when(queen.distanceTo(mob)).thenReturn((float) position.length());
		when(queen.distanceToSqr(mob)).thenReturn(position.lengthSqr());
		when(mob.distanceToSqr(Vec3.ZERO)).thenReturn(position.lengthSqr());
	}

	private void tick(int time) {
		now = time;
		combat.tick(level);
	}

	private int remaining(QueenSkill skill) {
		return combat.offers().stream().filter(offer -> offer.id().equals(skill.id)).findFirst().orElseThrow().remainingTicks();
	}

	private void loadStarfallSite() {
		var border = mock(WorldBorder.class, withSettings().mockMaker(MockMakers.INLINE));
		when(level.getWorldBorder()).thenReturn(border);
		when(border.isWithinBounds(any(BlockPos.class))).thenReturn(true);
		when(level.isLoaded(any(BlockPos.class))).thenReturn(true);
		when(level.hasChunksAt(any(BlockPos.class), any(BlockPos.class))).thenReturn(true);
	}

	@Test
	void phaseTwoGroundStarfallIgnoresTheCurrentEnemyAndSpawnsOnceAfterWindup() {
		loadStarfallSite();
		when(queen.phase()).thenReturn(2);
		when(queen.getTarget()).thenReturn(target);
		var center = new Vec3(12, 0, 16);
		assertEquals(20, combat.commandPositionRange(STARFALL.id));
		assertFalse(combat.command(STARFALL.id, null));
		assertTrue(combat.commandAt(STARFALL.id, center));
		assertEquals(Map.of(STARFALL.id, 900L), cooldowns);
		assertFalse(combat.command(STARFALL.id, target));
		try (var stars = mockStatic(QueenStars.class, withSettings().mockMaker(MockMakers.INLINE))) {
			tick(19);
			stars.verifyNoInteractions();
			move(target, new Vec3(3, 0, 0));
			tick(20);
			tick(20);
			tick(30);
			stars.verify(() -> QueenStars.starfall(level, queen, center));
			stars.verifyNoMoreInteractions();
		}
		assertFalse(combat.commandAt(STARFALL.id, center));
	}

	@Test
	void entityStarfallStillTracksTheVictimThroughWindup() {
		assertTrue(combat.command(STARFALL.id, target));
		var moved = new Vec3(6, 0, 1);
		move(target, moved);
		try (var stars = mockStatic(QueenStars.class, withSettings().mockMaker(MockMakers.INLINE))) {
			tick(20);
			stars.verify(() -> QueenStars.starfall(level, queen, moved));
			stars.verifyNoMoreInteractions();
		}
	}

	@Test
	void onlyAvailableStarfallAcceptsGroundAndAnInvalidRequestNeverConsumesCooldown() {
		loadStarfallSite();
		var center = new Vec3(5, 0, 6);
		for (var skill : QueenSkill.ALL) {
			if (skill == STARFALL) continue;
			assertEquals(0, combat.commandPositionRange(skill.id));
			assertFalse(combat.commandAt(skill.id, center));
		}
		assertFalse(combat.commandAt(STARFALL.id, null));
		assertFalse(combat.commandAt(STARFALL.id, new Vec3(0, 0, 20.001)));
		assertFalse(combat.commandAt(STARFALL.id, new Vec3(Double.NaN, 0, 0)));
		when(queen.phase()).thenReturn(3);
		assertEquals(0, combat.commandPositionRange(STARFALL.id));
		assertFalse(combat.commandAt(STARFALL.id, center));
		assertTrue(cooldowns.isEmpty());
		verify(queen.getNavigation(), never()).stop();
	}

	@Test
	void starfallRechecksVisibilityAtActivationWithoutFallingBackToAnEnemy() {
		loadStarfallSite();
		when(queen.getTarget()).thenReturn(target);
		assertTrue(combat.commandAt(STARFALL.id, new Vec3(0, 0, 7)));
		doReturn(new BlockHitResult(new Vec3(0, 1, 3), Direction.NORTH, new BlockPos(0, 1, 3), false))
				.when(level).clip(any(ClipContext.class));
		try (var stars = mockStatic(QueenStars.class, withSettings().mockMaker(MockMakers.INLINE))) {
			tick(20);
			stars.verifyNoInteractions();
		}
	}

	@Test
	void laserCountsContactEvenWhenRejectedAndResetsOnlyOnCompletion() {
		var behind = enemy(0, 19);
		var outside = enemy(0, 21);
		var edge = enemy(0.97, 7);
		var wide = enemy(1.1, 8);
		when(target.hurtServer(eq(level), any(DamageSource.class), anyFloat())).thenReturn(false);
		assertTrue(combat.command(LASER.id, target));
		assertEquals(200L, cooldowns.get(LASER.id));
		assertEquals(230, remaining(LASER));
		assertFalse(combat.command(PILLAR_OF_LIGHT.id, target));
		tick(19);
		verify(target, never()).hurtServer(any(), any(), anyFloat());
		tick(20);
		tick(20);
		tick(21);
		verify(target, times(2)).hurtServer(eq(level), any(), eq(4F));
		verify(behind, times(2)).hurtServer(eq(level), any(), eq(4F));
		verify(edge, times(2)).hurtServer(eq(level), any(), eq(4F));
		verify(wide, never()).hurtServer(any(), any(), anyFloat());
		verify(outside, never()).hurtServer(any(), any(), anyFloat());
		EntitySkillCooldownClock.set(queen, LASER.id, 0);
		wall = 5;
		tick(80);
		assertEquals(150, remaining(SWEEP));
		tick(229);
		assertEquals(1, remaining(LASER));
		tick(230);
		assertEquals(Map.of(LASER.id, 200L), cooldowns);
	}

	@Test
	void laserWithoutFirstContactRecoversForTenTicksThenUsesShortCooldown() {
		wall = 6;
		assertTrue(combat.command(LASER.id, target));
		tick(20);
		tick(79);
		wall = 40;
		tick(80);
		assertEquals(10, remaining(SWEEP));
		tick(89);
		assertFalse(combat.command(SWEEP.id, target));
		assertEquals(200L, cooldowns.get(LASER.id));
		tick(90);
		assertEquals(60, remaining(LASER));
		assertEquals(0, remaining(SWEEP));
		verify(target, never()).hurtServer(any(), any(), anyFloat());
	}

	@Test
	void rejectedLaserContactOnLastEligibleTickPreventsTimeout() {
		wall = 5;
		when(target.hurtServer(eq(level), any(), anyFloat())).thenReturn(false);
		assertTrue(combat.command(LASER.id, target));
		tick(78);
		wall = 40;
		tick(79);
		wall = 5;
		tick(80);
		assertEquals(150, remaining(SWEEP));
		verify(target).hurtServer(eq(level), any(), eq(4F));
		combat.transition();
		assertEquals(60, remaining(LASER));
		EntitySkillCooldownClock.set(queen, LASER.id, 17);
		combat.interrupt();
		assertEquals(17, remaining(LASER));
	}

	@Test
	void pillarLocksFiveTicksEarlyAndChecksCylinderAndActualDamage() {
		assertTrue(combat.command(PILLAR_OF_LIGHT.id, target));
		tick(14);
		move(target, new Vec3(0, 0, 12));
		tick(15);
		move(target, new Vec3(0, 0, 15));
		var edge = enemy(1.5, 12);
		move(edge, new Vec3(1.5, 1.4, 12));
		var outside = enemy(1.51, 12);
		tick(20);
		tick(20);
		verify(edge).hurtServer(eq(level), any(), eq(24F));
		verify(target, never()).hurtServer(any(), any(), anyFloat());
		verify(outside, never()).hurtServer(any(), any(), anyFloat());
		EntitySkillCooldownClock.set(queen, PILLAR_OF_LIGHT.id, 131);
		tick(29);
		assertEquals(131, remaining(PILLAR_OF_LIGHT));
		tick(30);
		assertEquals(160, remaining(PILLAR_OF_LIGHT));
	}

	@Test
	void pillarWhenDamageRejectedAndWhenCancelledAfterHitUsesSixty() {
		when(target.hurtServer(eq(level), any(), anyFloat())).thenReturn(false, true);
		assertTrue(combat.command(PILLAR_OF_LIGHT.id, target));
		tick(15);
		tick(20);
		tick(30);
		assertEquals(60, remaining(PILLAR_OF_LIGHT));
		EntitySkillCooldownClock.set(queen, PILLAR_OF_LIGHT.id, 0);
		assertTrue(combat.command(PILLAR_OF_LIGHT.id, target));
		tick(45);
		tick(50);
		verify(target, times(2)).hurtServer(eq(level), any(), eq(24F));
		when(queen.isNoAi()).thenReturn(true);
		tick(51);
		assertEquals(60, remaining(PILLAR_OF_LIGHT));
		assertFalse(combat.command(SWEEP.id, target));
	}

	@Test
	void phaseTwoPillarsKeepThePrimaryAndTwoClosestEnemiesSelectedAtStart() {
		when(queen.phase()).thenReturn(2);
		var excluded = enemy(6, 0);
		var first = enemy(2, 0);
		var second = enemy(-3, 0);
		assertTrue(combat.command(PILLAR_OF_LIGHT.id, target));
		move(excluded, new Vec3(0, 0, 1));
		tick(15);
		when(target.isAlive()).thenReturn(false);
		var replacement = enemy(0, 10);
		tick(20);
		verify(first).hurtServer(eq(level), any(), eq(24F));
		verify(second).hurtServer(eq(level), any(), eq(24F));
		verify(replacement).hurtServer(eq(level), any(), eq(24F));
		verify(excluded, never()).hurtServer(any(), any(), anyFloat());
	}

	@Test
	void stunAndLoadDoNotOverwriteUnrelatedOrRestoredCooldowns() {
		EntitySkillCooldownClock.set(queen, SWEEP.id, 17);
		assertTrue(combat.command(LASER.id, target));
		when(queen.getEffect(Stun.EFFECT)).thenReturn(new MobEffectInstance(Stun.EFFECT, 10, 2));
		tick(1);
		assertEquals(Map.of(SWEEP.id, 17L, LASER.id, 60L), cooldowns);
		assertFalse(combat.command(PILLAR_OF_LIGHT.id, target));
		when(queen.getEffect(Stun.EFFECT)).thenReturn(null);
		assertTrue(combat.command(PILLAR_OF_LIGHT.id, target));
		EntitySkillCooldownClock.set(queen, PILLAR_OF_LIGHT.id, 42);
		var input = mock(ValueInput.class);
		doReturn(Optional.of(Map.of(PILLAR_OF_LIGHT.id, 500L, STAR_BEAM.id, 8L))).when(input).read(eq("QueenCooldowns"), any());
		combat.load(input);
		assertEquals(Map.of(SWEEP.id, 17L, LASER.id, 60L, PILLAR_OF_LIGHT.id, 42L, STAR_BEAM.id, 7L), cooldowns);
	}

	@Test
	void attackChainsOnlyAfterActivationAndExpiresThroughTheSharedClock() {
		move(target, new Vec3(0, 0, 3));
		assertTrue(combat.command(ATTACK.id, target));
		tick(8);
		assertFalse(combat.command(ATTACK.id, target));
		tick(9);
		assertTrue(combat.start(ATTACK, target));
		verify(queen).triggerAnim("main", "attack2");
		tick(18);
		assertFalse(combat.command(ATTACK.id, target));
		tick(22);
		assertEquals(20, remaining(ATTACK));
		verify(target, times(2)).hurtServer(eq(level), any(), eq(8F));
		EntitySkillCooldownClock.set(queen, ATTACK.id, 0);
		assertTrue(combat.start(ATTACK, target));
		tick(31);
		tick(35);
		tick(44);
		assertEquals(0, remaining(ATTACK));
		tick(45);
		assertEquals(20, remaining(ATTACK));
	}

	@Test
	void laserStartsItsClockOnlyOnceTheBodyAndHeadFaceTheSelectedTarget() {
		move(target, new Vec3(10, 0, 0));
		assertTrue(combat.command(LASER.id, target));
		verify(queen).setYRot(-8F);
		assertTrue(combat.offers().isEmpty());
		assertTrue(cooldowns.isEmpty());
		assertFalse(combat.command(SPIN.id, queen));
		queen.yRotO = queen.yBodyRotO = -85;
		queen.yHeadRotO = -80;
		tick(1);
		verify(queen, never()).triggerAnim(anyString(), anyString());
		assertTrue(cooldowns.isEmpty());
		queen.yHeadRotO = -88;
		tick(2);
		verify(queen).triggerAnim("main", LASER.animation);
		assertEquals(230, remaining(LASER));
		assertTrue(combat.castingBeam());
		assertEquals(Map.of(LASER.id, 200L), cooldowns);
		move(target, new Vec3(0, 0, 3));
		queen.yRotO = queen.yBodyRotO = queen.yHeadRotO = 0;
		tick(21);
		verify(target, never()).hurtServer(any(), any(), anyFloat());
		tick(22);
		verify(target).hurtServer(eq(level), any(), eq(4F));
	}

	@Test
	void automaticAimTurnsTowardsThePitchLimitWithoutQueuingACommand() {
		move(target, new Vec3(0, 10, 2));
		assertFalse(combat.start(LASER, target));
		verify(queen).setXRot(-32F);
		assertEquals(0, remaining(LASER));
		assertTrue(cooldowns.isEmpty());
		queen.xRotO = -32;
		assertTrue(combat.start(LASER, target));
		verify(queen).setXRot(-45F);
		assertEquals(230, remaining(LASER));
	}

	@Test
	void losingSightReplacingOrInterruptingAPendingBeamDoesNotSpendItsCooldown() {
		move(target, new Vec3(10, 0, 0));
		assertTrue(combat.command(LASER.id, target));
		when(queen.hasLineOfSight(target)).thenReturn(false);
		tick(1);
		assertEquals(0, remaining(LASER));
		when(queen.hasLineOfSight(target)).thenReturn(true);
		assertTrue(combat.command(LASER.id, target));
		var id = target.getUUID();
		var replacement = enemy(0, 12);
		when(replacement.getUUID()).thenReturn(id);
		when(level.getEntity(id)).thenReturn(replacement);
		tick(2);
		assertFalse(combat.command(LASER.id, target));
		move(replacement, new Vec3(12, 0, 0));
		assertTrue(combat.command(LASER.id, replacement));
		combat.interrupt();
		queen.yRotO = queen.yBodyRotO = queen.yHeadRotO = -90;
		tick(3);
		assertTrue(cooldowns.isEmpty());
		verify(queen, never()).triggerAnim(anyString(), anyString());
	}

	@Test
	void laserTracksDuringWindupAndSlowsAfterTwentyContactTicks() {
		assertTrue(combat.command(LASER.id, target));
		move(target, new Vec3(10, 0, 0));
		tick(1);
		verify(queen).setYRot(-8F);
		move(target, new Vec3(0, 0, 10));
		for (int time = 20; time < 40; time++) tick(time);
		move(target, new Vec3(-8, 0, 0));
		tick(40);
		verify(queen).setYRot(5F);
		verify(target, times(20)).hurtServer(eq(level), any(), eq(4F));
		assertEquals(190, remaining(LASER));
	}

	@Test
	void invalidTargetCannotSteerOrTakeDamageAndAnotherEnemyCanStillCrossTheRay() {
		when(target.attackable()).thenReturn(false);
		assertFalse(combat.command(LASER.id, target));
		when(target.attackable()).thenReturn(true);
		when(target.isAttackable()).thenReturn(false);
		assertFalse(combat.command(LASER.id, target));
		when(target.isAttackable()).thenReturn(true);
		assertTrue(combat.command(LASER.id, target));
		when(queen.isAlliedTo(target)).thenReturn(true);
		var crossing = enemy(0, 8);
		queen.yRotO = 23;
		queen.xRotO = 12;
		var direction = Vec3.directionFromRotation(queen.xRotO, queen.yRotO);
		when(queen.getLookAngle()).thenReturn(direction);
		move(crossing, direction.scale(8));
		tick(20);
		verify(queen).setYRot(23F);
		verify(queen).setXRot(12F);
		verify(target, never()).hurtServer(any(), any(), anyFloat());
		verify(crossing).hurtServer(eq(level), any(), eq(4F));
	}

	@Test
	void interruptionDuringFirstLaserHitStopsTheRestOfTheSameRay() {
		var behind = enemy(0, 15);
		when(target.hurtServer(eq(level), any(), eq(4F))).thenAnswer(call -> {
			combat.interrupt();
			return true;
		});
		assertTrue(combat.command(LASER.id, target));
		tick(20);
		tick(21);
		verify(target).hurtServer(eq(level), any(), eq(4F));
		verify(behind, never()).hurtServer(any(), any(), anyFloat());
		verify(queen).stopTriggeredAnim("main", null);
		assertFalse(combat.castingBeam());
		assertEquals(Map.of(LASER.id, 60L), cooldowns);
	}

	@Test
	void cataclysmFollowsTheOriginalTargetWithItsOwnTurnRateAndStopsOnStun() {
		when(queen.phase()).thenReturn(3);
		assertTrue(combat.command(CATACLYSM_BEAM.id, target));
		move(target, new Vec3(-10, 0, 0));
		tick(23);
		verify(queen).setYRot(11F);
		move(target, new Vec3(0, 0, 10));
		tick(24);
		verify(queen).triggerAnim("main", CATACLYSM_BEAM.animation);
		move(target, new Vec3(10, 0, 0));
		tick(25);
		verify(queen).setYRot(-11F);
		when(queen.getEffect(Stun.EFFECT)).thenReturn(new MobEffectInstance(Stun.EFFECT, 10, 2));
		tick(26);
		move(target, new Vec3(0, 0, 10));
		tick(28);
		verify(target).hurtServer(eq(level), any(), eq(7.2F));
		assertEquals(Map.of(CATACLYSM_BEAM.id, 180L), cooldowns);
	}

	@Test
	void starBeamHitsOnceAndCataclysmChecksEachTargetsOwnInterval() {
		assertTrue(combat.command(STAR_BEAM.id, target));
		tick(20);
		tick(21);
		tick(32);
		verify(target).hurtServer(eq(level), any(), eq(8F));
		assertEquals(60L, cooldowns.get(STAR_BEAM.id));
		when(queen.phase()).thenReturn(3);
		assertEquals(4, combat.offers().size());
		assertFalse(combat.command(LASER.id, target));
		assertTrue(combat.command(CATACLYSM_BEAM.id, target));
		tick(56);
		var late = enemy(0, 14);
		tick(57);
		tick(59);
		tick(60);
		verify(target, times(2)).hurtServer(eq(level), any(), eq(7.2F));
		verify(late).hurtServer(eq(level), any(), eq(7.2F));
		tick(61);
		verify(late, times(2)).hurtServer(eq(level), any(), eq(7.2F));
	}

	private static MobEffectInstance appliedEffect(LivingEntity recipient, String id, int ticks) {
		var effect = ArgumentCaptor.forClass(MobEffectInstance.class);
		verify(recipient).addEffect(effect.capture());
		var applied = effect.getValue();
		assertEquals(Identifier.parse(id), BuiltInRegistries.MOB_EFFECT.getKey(applied.getEffect().value()));
		assertEquals(ticks, applied.getDuration());
		assertEquals(0, applied.getAmplifier());
		return applied;
	}

	private static AttributeMap damageAttributes(LivingEntity recipient) {
		var attributes = new AttributeMap(AttributeSupplier.builder().add(CombatAttributes.DAMAGE_TAKEN).build());
		when(recipient.getAttributes()).thenReturn(attributes);
		when(recipient.getAttributeValue(CombatAttributes.DAMAGE_TAKEN)).thenCallRealMethod();
		return attributes;
	}

	private static float incoming(LivingEntity recipient, DamageSource source) {
		var event = NeoForge.EVENT_BUS.post(new LivingIncomingDamageEvent(recipient, new DamageContainer(source, 8)));
		assertFalse(event.isCanceled());
		return event.getAmount();
	}

	@Test
	void guardHalvesIncomingDamageAfterWindupAndStacksWithTheMarkOnlyOnce() {
		assertTrue(combat.command(DAMAGE_REDUCTION.id, null));
		tick(19);
		verify(queen, never()).addEffect(any());
		tick(20);
		tick(20);
		var guard = appliedEffect(queen, "lobecorp:queen_damage_reduction", 100).getEffect().value();
		assertEquals(MobEffectCategory.BENEFICIAL, guard.getCategory());
		var attributes = damageAttributes(queen);
		var taken = attributes.getInstance(CombatAttributes.DAMAGE_TAKEN);
		taken.setBaseValue(2);
		var source = mock(DamageSource.class, withSettings().mockMaker(MockMakers.INLINE));
		when(source.getEntity()).thenReturn(target);
		assertEquals(16, incoming(queen, source));
		guard.addAttributeModifiers(attributes, 0);
		guard.addAttributeModifiers(attributes, 3);
		assertTrue(taken.hasModifier(Identifier.parse("lobecorp:effect.queen_damage_reduction")));
		assertEquals(8, incoming(queen, source));
		var mark = QueenMobEffects.HATRED_MARK.get();
		mark.addAttributeModifiers(attributes, 0);
		assertEquals(12, incoming(queen, source));
		guard.removeAttributeModifiers(attributes);
		assertEquals(24, incoming(queen, source));
		mark.removeAttributeModifiers(attributes);
		assertEquals(16, incoming(queen, source));
	}

	@Test
	void phaseTwoMarksThreeTargetsAndAllAttackersUseOneIncomingMultiplier() {
		when(queen.phase()).thenReturn(2);
		var first = enemy(3, 0);
		var second = enemy(-4, 0);
		var excluded = enemy(5, 0);
		assertTrue(combat.command(MARK.id, target));
		tick(19);
		verify(target, never()).addEffect(any());
		tick(20);
		tick(30);
		var mark = appliedEffect(target, "lobecorp:hatred_mark", 1200).getEffect().value();
		assertEquals(MobEffectCategory.HARMFUL, mark.getCategory());
		appliedEffect(first, "lobecorp:hatred_mark", 1200);
		appliedEffect(second, "lobecorp:hatred_mark", 1200);
		verify(excluded, never()).addEffect(any());

		var attributes = damageAttributes(target);
		when(target.hasEffect(QueenMobEffects.HATRED_MARK)).thenReturn(true);
		mark.addAttributeModifiers(attributes, 0);
		mark.addAttributeModifiers(attributes, 5);
		assertTrue(attributes.getInstance(CombatAttributes.DAMAGE_TAKEN).hasModifier(Identifier.parse("lobecorp:effect.hatred_mark_damage_taken")));
		var other = mock(DamageSource.class, withSettings().mockMaker(MockMakers.INLINE));
		when(other.getEntity()).thenReturn(excluded);
		assertEquals(12, incoming(target, other));
		move(target, new Vec3(0, 0, 3));
		assertTrue(combat.command(ATTACK.id, target));
		tick(39);
		var source = ArgumentCaptor.forClass(DamageSource.class);
		verify(target).hurtServer(eq(level), source.capture(), eq(8F));
		assertSame(queen, source.getValue().getEntity());
		assertEquals(12, incoming(target, source.getValue()));
		combat.interrupt();
		assertEquals(12, incoming(target, other));
		mark.removeAttributeModifiers(attributes);
		assertEquals(8, incoming(target, other));
		var saved = TagValueOutput.createWithContext(new ProblemReporter.Collector(), RegistryAccess.EMPTY);
		combat.save(saved);
		assertFalse(saved.buildResult().contains("QueenMarked"));
	}

	@Test
	void automaticDefenseSkipsAnActiveGuardAndPurificationKeepsIt() {
		when(queen.getTarget()).thenReturn(target);
		when(queen.getRandom()).thenReturn(RandomSource.create(42));
		when(queen.blockPosition()).thenReturn(BlockPos.ZERO);
		when(queen.hasEffect(QueenMobEffects.QUEEN_DAMAGE_REDUCTION)).thenReturn(true);
		tick(0);
		tick(6);
		assertEquals(Map.of(MARK.id, 400L), cooldowns);
		combat.interrupt();
		when(queen.getActiveEffects()).thenReturn(List.of(new MobEffectInstance(QueenMobEffects.QUEEN_DAMAGE_REDUCTION, 80),
				new MobEffectInstance(QueenMobEffects.HATRED_MARK, 90)));
		assertTrue(combat.command(PURIFICATION.id, null));
		tick(26);
		verify(queen).removeEffect(QueenMobEffects.HATRED_MARK);
		verify(queen, never()).removeEffect(QueenMobEffects.QUEEN_DAMAGE_REDUCTION);
	}

	@Test
	void cancelledMarkRemovalKeepsItsDamageModifierDuringPurification() {
		var attributes = damageAttributes(queen);
		var mark = new MobEffectInstance(QueenMobEffects.HATRED_MARK, 90);
		mark.getEffect().value().addAttributeModifiers(attributes, 0);
		when(queen.getActiveEffects()).thenReturn(List.of(mark));
		when(queen.getAttribute(any())).thenCallRealMethod();
		when(queen.removeEffect(QueenMobEffects.HATRED_MARK)).thenReturn(false);
		when(queen.hasEffect(QueenMobEffects.HATRED_MARK)).thenReturn(true);
		assertTrue(combat.command(PURIFICATION.id, null));
		tick(20);
		verify(queen).removeEffect(QueenMobEffects.HATRED_MARK);
		verify(queen).hasEffect(QueenMobEffects.HATRED_MARK);
		assertEquals(1.5, attributes.getValue(CombatAttributes.DAMAGE_TAKEN));
	}

	@Test
	void legacyMarksWaitForLateTargetsAndAreConsumedOnlyOnceBeforeTheDeadline() {
		var first = enemy(3, 0);
		var second = enemy(-4, 0);
		var late = first.getUUID();
		var absent = second.getUUID();
		when(level.getEntity(late)).thenReturn(null);
		when(level.getEntity(absent)).thenReturn(null);
		var problems = new ProblemReporter.Collector();
		var legacy = TagValueOutput.createWithContext(problems, RegistryAccess.EMPTY);
		legacy.store("QueenMarked", UUIDUtil.CODEC, target.getUUID());
		legacy.store("QueenMarkTargets", UUIDUtil.CODEC.listOf(), List.of(target.getUUID(), late, absent));
		legacy.putLong("QueenMarkUntil", 1220);
		combat.load(TagValueInput.create(problems, RegistryAccess.EMPTY, legacy.buildResult()));
		tick(1200);
		tick(1201);
		appliedEffect(target, "lobecorp:hatred_mark", 20);
		var output = TagValueOutput.createWithContext(problems, RegistryAccess.EMPTY);
		combat.save(output);
		var saved = output.buildResult();
		assertEquals(late, saved.read("QueenMarked", UUIDUtil.CODEC).orElseThrow());
		assertEquals(List.of(late, absent), saved.read("QueenMarkTargets", UUIDUtil.CODEC.listOf()).orElseThrow());
		assertEquals(1220, saved.getLongOr("QueenMarkUntil", 0));
		combat.load(TagValueInput.create(problems, RegistryAccess.EMPTY, saved));
		when(level.getEntity(late)).thenReturn(first);
		tick(1219);
		appliedEffect(first, "lobecorp:hatred_mark", 1);
		when(level.getEntity(absent)).thenReturn(second);
		tick(1220);
		verify(second, never()).addEffect(any());
		verify(target, times(1)).addEffect(any());
	}

	@Test
	void legacyPrimaryNeverReappliesAnExistingOrDispelledEffect() {
		var problems = new ProblemReporter.Collector();
		var legacy = TagValueOutput.createWithContext(problems, RegistryAccess.EMPTY);
		legacy.store("QueenMarked", UUIDUtil.CODEC, target.getUUID());
		legacy.putLong("QueenMarkUntil", 1200);
		combat.load(TagValueInput.create(problems, RegistryAccess.EMPTY, legacy.buildResult()));
		when(target.hasEffect(QueenMobEffects.HATRED_MARK)).thenReturn(true, false);
		tick(1);
		tick(2);
		verify(target).hasEffect(QueenMobEffects.HATRED_MARK);
		verify(target, never()).addEffect(any());
	}

	@Test
	void phaseWeightsAndEntryRejectOutOfRangeAndOccupiedCasts() {
		assertEquals(38, SWEEP.weight(1, 4.5, 1, false));
		assertEquals(0, SWEEP.weight(2, 4.5, 1, false));
		assertEquals(0, REPEL.weight(2, 4, 1, false));
		assertEquals(22, REPEL.weight(2, 4, 2, false));
		assertEquals(0, SPIN.weight(2, 4.1, 2, false));
		assertEquals(0, EFRACTION.weight(1, 12.01, 1, false));
		move(target, new Vec3(0, 0, 6.99));
		assertFalse(combat.command(LASER.id, target));
		assertTrue(cooldowns.isEmpty());
		move(target, new Vec3(0, 0, 7));
		assertTrue(combat.command(LASER.id, target));
		when(queen.phase()).thenReturn(2);
		when(queen.getTarget()).thenReturn(target);
		when(queen.blockPosition()).thenReturn(BlockPos.ZERO);
		when(queen.phaseProtected()).thenReturn(true, false);
		combat.transition();
		tick(1);
		verify(queen).hover(argThat(velocity -> velocity != null && Math.abs(velocity.y - 0.2) < 1.0e-6));
		assertEquals(Map.of(LASER.id, 60L), cooldowns);
		tick(2);
		assertEquals(Map.of(LASER.id, 60L, HELIX_BEAM.id, 1200L), cooldowns);
		assertEquals(145, remaining(SWEEP));
		assertFalse(combat.command(SWEEP.id, target));
	}
}
