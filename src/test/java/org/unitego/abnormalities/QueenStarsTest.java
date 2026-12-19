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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockMakers;
import org.unitego.abnormalities.MagicStarProjectile.StarSize;
import org.unitego.abnormalities.MagicStarProjectile.StarVariant;
import org.unitego.seedoflight.api.virtual.VirtualSpace;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class QueenStarsTest {
	private static final Vec3 FORWARD = new Vec3(0, 0, 1);
	private static final RegistryAccess BUILT_INS = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
	private final ServerLevel level = mock(ServerLevel.class, withSettings().mockMaker(MockMakers.INLINE));
	private final AnimatedSpecimen queen = mock(AnimatedSpecimen.class, withSettings().mockMaker(MockMakers.INLINE));
	private final UUID owner = UUID.randomUUID();
	private final List<MagicStarProjectile> spawned = new ArrayList<>();
	private final List<LivingEntity> targets = new ArrayList<>();
	private Holder.Reference<DamageType> starDamage;

	@BeforeEach
	@SuppressWarnings("unchecked")
	void setup() {
		when(queen.getUUID()).thenReturn(owner);
		when(queen.level()).thenReturn(level);
		when(queen.starsActive()).thenReturn(true);
		when(queen.starTarget(any(LivingEntity.class))).thenReturn(true);
		when(queen.getAttributeValue(Attributes.ATTACK_DAMAGE)).thenReturn(8D);
		when(queen.getRandom()).thenReturn(RandomSource.create(42));
		when(queen.position()).thenReturn(Vec3.ZERO);
		when(queen.getEyePosition()).thenReturn(Vec3.ZERO);
		when(queen.phase()).thenReturn(1);
		when(level.getEntity(owner)).thenReturn(queen);
		when(level.getEntityInAnyDimension(owner)).thenReturn(queen);
		when(level.isLoaded(any(BlockPos.class))).thenReturn(true);
		when(level.addFreshEntity(any(MagicStarProjectile.class))).thenAnswer(call -> spawned.add(call.getArgument(0)));
		when(level.clip(any(ClipContext.class))).thenAnswer(call -> {
			ClipContext clip = call.getArgument(0);
			return BlockHitResult.miss(clip.getTo(), Direction.NORTH, BlockPos.containing(clip.getTo()));
		});
		when(level.getEntitiesOfClass(eq(LivingEntity.class), any(AABB.class), any())).thenAnswer(call -> {
			AABB bounds = call.getArgument(1);
			Predicate<LivingEntity> filter = call.getArgument(2);
			return targets.stream().filter(target -> bounds.intersects(target.getBoundingBox())).filter(filter).toList();
		});
		var registries = mock(RegistryAccess.class);
		Registry<DamageType> types = mock(Registry.class);
		starDamage = mock(Holder.Reference.class, withSettings().mockMaker(MockMakers.INLINE));
		when(level.registryAccess()).thenReturn(registries);
		when(registries.lookupOrThrow(Registries.DAMAGE_TYPE)).thenReturn(types);
		when(types.getOrThrow(ResourceKey.create(Registries.DAMAGE_TYPE, Identifier.parse("lobecorp:magic_star"))))
				.thenReturn(starDamage);
	}

	private LivingEntity target(AABB box) {
		var target = mock(LivingEntity.class, withSettings().mockMaker(MockMakers.INLINE));
		var id = UUID.randomUUID();
		when(target.getUUID()).thenReturn(id);
		when(level.getEntity(id)).thenReturn(target);
		when(target.level()).thenReturn(level);
		when(target.isAlive()).thenReturn(true);
		when(target.getBoundingBox()).thenReturn(box);
		when(target.distanceToSqr(any(Vec3.class)))
				.thenAnswer(call -> box.getCenter().distanceToSqr(call.<Vec3>getArgument(0)));
		targets.add(target);
		return target;
	}

	private MagicStarProjectile star(EntityType<MagicStarProjectile> type, StarSize size) {
		var star = new MagicStarProjectile(type, level);
		star.configure(queen, size, StarVariant.C, Vec3.ZERO, FORWARD);
		return star;
	}

	private static void tick(MagicStarProjectile star) {
		star.tickCount++;
		star.tick();
	}

	private static CompoundTag save(MagicStarProjectile star) {
		var output = TagValueOutput.createWithContext(new ProblemReporter.Collector(), BUILT_INS);
		star.addAdditionalSaveData(output);
		return output.buildResult();
	}

	private void wall(double distance) {
		var point = FORWARD.scale(distance);
		doReturn(new BlockHitResult(point, Direction.NORTH, BlockPos.containing(point), false))
				.when(level).clip(any(ClipContext.class));
	}

	@Test
	void spinStartsAlongTheQueensFacingAndSweepKeepsBothEdges() {
		Vec3 forward = new Vec3(1, 0, 0);
		for (int phase : List.of(1, 2)) {
			when(queen.phase()).thenReturn(phase);
			QueenStars.scatter(level, queen, forward, true);
			assertEquals(phase == 1 ? 8 : 12, spawned.size());
			assertEquals(0, spawned.getFirst().getDeltaMovement().distanceTo(forward), 1e-6);
			for (var star : spawned) {
				assertSame(QueenStars.HOMING.get(), star.getType());
				assertSame(StarSize.MEDIUM, star.starSize());
				assertSame(queen, star.getOwner());
			}
			spawned.clear();
			QueenStars.scatter(level, queen, forward, false);
			assertEquals(phase == 1 ? 3 : 6, spawned.size());
			assertTrue(spawned.stream().allMatch(star -> star.getType() == QueenStars.NORMAL.get()
					&& star.starSize() == StarSize.TINY));
			assertEquals(forward.yRot((float) Math.toRadians(-45)).normalize(), spawned.getFirst().getDeltaMovement());
			assertEquals(forward.yRot((float) Math.toRadians(45)).normalize(), spawned.getLast().getDeltaMovement());
			spawned.clear();
		}
	}

	@Test
	void sweepUsesSizeAndNearestBoxBeforeTheWallAndHitsOnlyOnce() {
		var farther = target(new AABB(-0.1, -0.1, 1.1, 0.1, 0.1, 1.3));
		var grazing = target(new AABB(0.26, -0.1, 0.9, 0.4, 0.1, 1.2));
		var ally = target(new AABB(-0.1, -0.1, 0.1, 0.1, 0.1, 0.2));
		when(queen.starTarget(ally)).thenReturn(false);
		var star = star(QueenStars.NORMAL.get(), StarSize.SMALL);
		wall(0.98);
		tick(star);
		assertTrue(star.isRemoved());
		assertEquals(0.625, star.position().z, 1e-6);
		star.tick();
		var source = ArgumentCaptor.forClass(DamageSource.class);
		verify(grazing).hurtServer(eq(level), source.capture(), eq(10F));
		assertSame(starDamage, source.getValue().typeHolder());
		assertSame(star, source.getValue().getDirectEntity());
		assertSame(queen, source.getValue().getEntity());
		verify(farther, never()).hurtServer(any(), any(), anyFloat());
		verify(ally, never()).hurtServer(any(), any(), anyFloat());
	}

	@Test
	void blockedRefractionDoesNotReachTheTargetOrSpawnChildren() {
		var behind = target(new AABB(-0.1, -0.1, 0.95, 0.1, 0.1, 1.2));
		wall(0.5);
		QueenStars.refract(level, queen, FORWARD);
		tick(spawned.getFirst());
		assertTrue(spawned.getFirst().isRemoved());
		assertEquals(FORWARD.scale(0.5), spawned.getFirst().position());
		assertEquals(1, spawned.size());
		verify(behind, never()).hurtServer(any(), any(), anyFloat());
	}

	@Test
	void trailIsCenteredAndAcceptsExactlyOneContactOnTickForty() {
		QueenStars.trail(level, queen, Vec3.ZERO);
		var star = spawned.getFirst();
		var above = target(new AABB(-0.1, 0.6, -0.1, 0.1, 0.7, 0.1));
		star.tickCount = 38;
		tick(star);
		assertFalse(star.isRemoved());
		assertEquals(Vec3.ZERO, star.position());
		var farther = target(new AABB(0.5, -0.5, 0.5, 0.6, -0.4, 0.6));
		var below = target(new AABB(-0.1, -0.6, -0.1, 0.1, -0.5, 0.1));
		tick(star);
		assertTrue(star.isRemoved());
		verify(below).hurtServer(eq(level), any(), eq(20F));
		verify(farther, never()).hurtServer(any(), any(), anyFloat());
		verify(above, never()).hurtServer(any(), any(), anyFloat());
		verify(level, never()).clip(any(ClipContext.class));
	}

	@Test
	void normalStarMovesOneBlockPerTickThroughItsLastTickAndHandlesMissingVelocity() {
		var star = star(QueenStars.NORMAL.get(), StarSize.TINY);
		star.setDeltaMovement(Vec3.ZERO);
		for (int age = 1; age <= 12; age++) {
			tick(star);
			assertEquals(age, star.position().z, 1e-6);
			assertEquals(age == 12, star.isRemoved());
		}
		var expired = star(QueenStars.NORMAL.get(), StarSize.TINY);
		expired.tickCount = 12;
		tick(expired);
		assertTrue(expired.isRemoved());
		assertEquals(Vec3.ZERO, expired.position());
	}

	@Test
	void homingUsesTheTwelveBlockSphereAndSkipsExcludedAndStaleTargets() {
		var excluded = target(AABB.ofSize(new Vec3(-1, 0, 0), 0.2, 0.2, 0.2));
		var stale = target(AABB.ofSize(new Vec3(-2, 0, 0), 0.2, 0.2, 0.2));
		when(level.getEntity(stale.getUUID())).thenReturn(null);
		var outside = target(AABB.ofSize(new Vec3(-9, 0, 9), 0.2, 0.2, 0.2));
		var star = star(QueenStars.HOMING.get(), StarSize.MEDIUM);
		star.setRefraction(0, excluded.getUUID());
		tick(star);
		assertEquals(FORWARD, star.position());
		target(AABB.ofSize(new Vec3(12, 0, 1), 0.2, 0.2, 0.2));
		tick(star);
		assertEquals(Math.sin(Math.toRadians(12)), star.getDeltaMovement().x, 1e-6);
		assertEquals(1, star.getDeltaMovement().length(), 1e-6);
		verify(outside, never()).hurtServer(any(), any(), anyFloat());
	}

	@Test
	void refractionSpawnsTwoHomingBranchesAtContactAndExcludesOnlyTheLatestVictim() {
		QueenStars.refract(level, queen, FORWARD);
		var parent = spawned.getFirst();
		var first = target(new AABB(-0.1, -0.1, 0.9, 0.1, 0.1, 1.1));
		target(AABB.ofSize(new Vec3(3, 0, 0), 0.2, 0.2, 0.2));
		assertEquals(4, save(parent).getIntOr("SplitsRemaining", -1));
		tick(parent);
		assertTrue(parent.isRemoved());
		assertEquals(3, spawned.size());
		for (int index = 1; index <= 2; index++) {
			var child = spawned.get(index);
			assertSame(QueenStars.HOMING.get(), child.getType());
			assertSame(queen, child.getOwner());
			assertSame(parent.starSize(), child.starSize());
			assertSame(parent.variant(), child.variant());
			var aim = FORWARD.yRot((float) Math.toRadians(index == 1 ? -15 : 15));
			assertEquals(0, child.position().distanceTo(parent.position().add(aim.scale(0.5))), 1e-7);
			assertEquals(0, child.getDeltaMovement().distanceTo(aim.normalize()), 1e-7);
			var saved = save(child);
			assertEquals(3, saved.getIntOr("SplitsRemaining", -1));
			assertEquals(first.getUUID(), saved.read("ExcludedTarget", UUIDUtil.CODEC).orElseThrow());
		}
		var second = target(new AABB(-0.8, -0.1, 1.5, 0.8, 0.1, 1.7));
		tick(spawned.get(1));
		assertEquals(5, spawned.size());
		var next = save(spawned.getLast());
		assertEquals(2, next.getIntOr("SplitsRemaining", -1));
		assertEquals(second.getUUID(), next.read("ExcludedTarget", UUIDUtil.CODEC).orElseThrow());
		verify(first).hurtServer(eq(level), any(), eq(10F));
		verify(second).hurtServer(eq(level), any(), eq(10F));
	}

	@Test
	void savedLastGenerationRebindsItsOwnerButDoesNotSplitOrRehitTheExcludedUuid() {
		var previous = target(AABB.ofSize(Vec3.ZERO, 0.2, 0.2, 0.2));
		var next = target(AABB.ofSize(FORWARD, 0.2, 0.2, 0.2));
		var original = star(QueenStars.HOMING.get(), StarSize.SMALL);
		original.tickCount = 16;
		original.setRefraction(0, previous.getUUID());
		original.setFlightParameters(17, 1.5, 2.5);
		var saved = save(original);
		assertEquals(owner, saved.read("Owner", UUIDUtil.CODEC).orElseThrow());
		assertEquals(1, saved.getIntOr("StarSize", -1));
		assertEquals(2, saved.getIntOr("StarVariant", -1));
		assertEquals(16, saved.getIntOr("StarAge", -1));
		assertEquals(17, saved.getIntOr("FlightLifetime", -1));
		assertEquals(1.5, saved.getDoubleOr("DamageMultiplier", -1));
		assertEquals(2.5, saved.getDoubleOr("BurstRadius", -1));
		var loaded = new MagicStarProjectile(QueenStars.HOMING.get(), level);
		loaded.readAdditionalSaveData(TagValueInput.create(new ProblemReporter.Collector(), BUILT_INS, saved));
		loaded.setDeltaMovement(FORWARD);
		assertEquals(saved, save(loaded));
		tick(loaded);
		assertTrue(loaded.isRemoved());
		assertTrue(spawned.isEmpty());
		verify(previous, never()).hurtServer(any(), any(), anyFloat());
		verify(next).hurtServer(eq(level), any(), eq(12F));
	}

	@Test
	@SuppressWarnings("unchecked")
	void phaseTwoStarfallUsesTheFixedCenterAndBurstsAtTheWallWithItsOwnDamageAndRadius() {
		var space = mock(VirtualSpace.class, withSettings().mockMaker(MockMakers.INLINE));
		var node = mock(VirtualSpace.Node.class, withSettings().mockMaker(MockMakers.INLINE));
		var random = mock(RandomSource.class);
		var border = mock(WorldBorder.class, withSettings().mockMaker(MockMakers.INLINE));
		when(level.getWorldBorder()).thenReturn(border);
		when(border.isWithinBounds(any(BlockPos.class))).thenReturn(true);
		when(queen.phase()).thenReturn(2);
		when(queen.getRandom()).thenReturn(random);
		when(random.nextInt(3)).thenReturn(2);
		try (var spaces = mockStatic(VirtualSpace.class, withSettings().mockMaker(MockMakers.INLINE))) {
			spaces.when(() -> VirtualSpace.of(level)).thenReturn(space);
			spaces.when(() -> VirtualSpace.whilePresent(level, queen)).thenCallRealMethod();
			QueenStars.starfall(level, queen, Vec3.ZERO);
		}
		var present = ArgumentCaptor.forClass(BooleanSupplier.class);
		ArgumentCaptor<Predicate<VirtualSpace.Node>> update = ArgumentCaptor.forClass(Predicate.class);
		verify(space).spawn(any(), eq(200), present.capture(), update.capture());
		assertTrue(present.getValue().getAsBoolean());
		when(node.age()).thenReturn(1, 5, 6);
		assertTrue(update.getValue().test(node));
		assertTrue(update.getValue().test(node));
		assertEquals(1, spawned.size());
		assertTrue(update.getValue().test(node));
		assertEquals(2, spawned.size());
		var star = spawned.getFirst();
		assertSame(QueenStars.BURST.get(), star.getType());
		assertEquals(new Vec3(0, 12, 0), star.position());
		assertEquals(40, save(star).getIntOr("FlightLifetime", -1));
		var point = new Vec3(0, 11.25, 0);
		doReturn(new BlockHitResult(point, Direction.UP, BlockPos.containing(point), false))
				.when(level).clip(any(ClipContext.class));
		var edge = target(new AABB(2.49, 11.2, -0.1, 3, 11.3, 0.1));
		var corner = target(new AABB(2, 11.2, 2, 2.2, 11.3, 2.2));
		var ally = target(new AABB(1, 11.2, 0, 1.2, 11.3, 0.1));
		when(queen.starTarget(ally)).thenReturn(false);
		tick(star);
		assertTrue(star.isRemoved());
		assertEquals(point, star.position());
		verify(edge).hurtServer(eq(level), any(), eq(8F));
		verify(corner, never()).hurtServer(any(), any(), anyFloat());
		verify(ally, never()).hurtServer(any(), any(), anyFloat());
		when(level.getEntity(owner)).thenReturn(null);
		assertFalse(present.getValue().getAsBoolean());
	}

	@Test
	void ownerReplacementWithTheSameUuidCannotInheritLiveStars() {
		var star = star(QueenStars.HOMING.get(), StarSize.SMALL);
		var replacement = mock(AnimatedSpecimen.class, withSettings().mockMaker(MockMakers.INLINE));
		when(replacement.getUUID()).thenReturn(owner);
		when(replacement.level()).thenReturn(level);
		when(replacement.starsActive()).thenReturn(true);
		when(queen.isRemoved()).thenReturn(true);
		when(level.getEntity(owner)).thenReturn(replacement);
		when(level.getEntityInAnyDimension(owner)).thenReturn(replacement);
		tick(star);
		assertTrue(star.isRemoved());
		verify(level, never()).clip(any());
	}

	@Test
	void lostSourceOrUnloadedDestinationEndsFlightBeforeTracing() {
		var missing = star(QueenStars.NORMAL.get(), StarSize.TINY);
		when(level.getEntity(owner)).thenReturn(null);
		tick(missing);
		assertTrue(missing.isRemoved());
		when(level.getEntity(owner)).thenReturn(queen);
		var unloaded = star(QueenStars.NORMAL.get(), StarSize.TINY);
		when(level.isLoaded(BlockPos.containing(FORWARD))).thenReturn(false);
		tick(unloaded);
		assertTrue(unloaded.isRemoved());
		var moved = star(QueenStars.NORMAL.get(), StarSize.TINY);
		var other = mock(ServerLevel.class, withSettings().mockMaker(MockMakers.INLINE));
		when(queen.level()).thenReturn(other);
		tick(moved);
		assertTrue(moved.isRemoved());
		verify(level, never()).clip(any());
	}

	@Test
	void damageCallbackInvalidatingTheQueenStopsBothSplittingAndFurtherBurstDamage() {
		var victim = target(AABB.ofSize(new Vec3(0, 0, 0.6), 0.2, 0.2, 0.2));
		var bystander = target(AABB.ofSize(new Vec3(0.8, 0, 0.4), 0.2, 0.2, 0.2));
		when(victim.hurtServer(eq(level), any(), anyFloat())).thenAnswer(call -> {
			when(queen.starsActive()).thenReturn(false);
			return true;
		});
		QueenStars.refract(level, queen, FORWARD);
		tick(spawned.getFirst());
		assertTrue(spawned.getFirst().isRemoved());
		assertEquals(1, spawned.size());
		when(queen.starsActive()).thenReturn(true);
		var burst = star(QueenStars.BURST.get(), StarSize.TINY);
		tick(burst);
		assertTrue(burst.isRemoved());
		verify(victim).hurtServer(eq(level), any(), eq(10F));
		verify(victim).hurtServer(eq(level), any(), eq(4F));
		verify(bystander, never()).hurtServer(any(), any(), anyFloat());
	}
}
