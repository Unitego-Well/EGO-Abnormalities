package org.unitego.abnormalities;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.control.LookControl;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;
import org.mockito.MockedStatic;
import org.unitego.seedoflight.api.combat.CombatAttachments;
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
		when(mob.getDeltaMovement()).thenReturn(Vec3.ZERO);
		when(mob.hurtServer(eq(level), any(DamageSource.class), anyFloat())).thenReturn(true);
		move(mob, new Vec3(x, 0, z));
		enemies.add(mob);
		return mob;
	}

	private void move(Mob mob, Vec3 position) {
		when(mob.position()).thenReturn(position);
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

	@Test
	void marksRoundTripWithTheLegacyPrimaryAndExpireAtTheOriginalDeadline() {
		when(queen.phase()).thenReturn(2);
		var first = enemy(3, 0);
		var second = enemy(-4, 0);
		var excluded = enemy(5, 0);
		assertTrue(combat.command(MARK.id, target));
		tick(20);
		var problems = new ProblemReporter.Collector();
		var output = TagValueOutput.createWithContext(problems, RegistryAccess.EMPTY);
		combat.save(output);
		var saved = output.buildResult();
		assertEquals(target.getUUID(), saved.read("QueenMarked", UUIDUtil.CODEC).orElseThrow());
		assertEquals(List.of(target.getUUID(), first.getUUID(), second.getUUID()),
				saved.read("QueenMarkTargets", UUIDUtil.CODEC.listOf()).orElseThrow());
		var restored = new QueenCombat(queen);
		restored.load(TagValueInput.create(problems, RegistryAccess.EMPTY, saved));
		assertTrue(restored.marked(second, 1219));
		assertFalse(restored.marked(excluded, 1219));
		assertFalse(restored.marked(target, 1220));
		saved.remove("QueenMarkTargets");
		restored.load(TagValueInput.create(problems, RegistryAccess.EMPTY, saved));
		assertTrue(restored.marked(target, 1219));
		assertFalse(restored.marked(second, 1219));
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
