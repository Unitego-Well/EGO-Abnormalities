package org.unitego.abnormalities;

import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrowableItemProjectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.event.EventHooks;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.UUID;

/// 女皇技能使用的魔法星投射物，负责飞行碰撞和伤害结算。
final class MagicStarProjectile extends ThrowableItemProjectile {
	/// 同步魔法星外观尺寸的数据字段。
	private static final EntityDataAccessor<Integer> DATA_SIZE =
			SynchedEntityData.defineId(MagicStarProjectile.class, EntityDataSerializers.INT);
	/// 同步魔法星外观变种的数据字段。
	private static final EntityDataAccessor<Integer> DATA_VARIANT =
			SynchedEntityData.defineId(MagicStarProjectile.class, EntityDataSerializers.INT);
	/// 魔法星命中时使用的伤害类型资源键。
	private static final ResourceKey<DamageType> DAMAGE_TYPE =
			ResourceKey.create(Registries.DAMAGE_TYPE, Identifier.parse("lobecorp:magic_star"));
	/// 普通飞行星星的速度，单位为格/游戏刻。
	private static final double SPEED = 1.0;
	/// 普通飞行星星的寿命，单位为游戏刻；路径星星使用独立寿命。
	private static final int MAX_LIFETIME_TICKS = 12;
	/// 追踪目标的最大距离，单位为格。
	private static final double HOMING_RANGE = 12.0;
	/// 每游戏刻允许的最大追踪转角，单位为弧度。
	private static final double HOMING_TURN_RADIANS = Math.toRadians(12.0);
	/// 星星基础伤害相对女皇攻击属性的倍率，再乘星星尺寸倍率。
	private static final double BASE_DAMAGE_RATIO = 0.5;
	/// 最小尺寸爆破星星的爆炸半径，单位为格。
	private static final double BASE_BURST_RADIUS = 1.0;
	/// 近乎反向时使用固定旋转方向的点积阈值。
	private static final double OPPOSITE_DIRECTION_DOT = -0.999;
	/// 折射生成两个分支时相对目标方向的偏转角，单位为弧度。
	private static final float SPLIT_ANGLE = (float) Math.toRadians(15.0);
	/// 每次有效实体碰撞生成的折射子星数量。
	private static final int SPLIT_STAR_COUNT = 2;
	/// 路径星星寿命、折射剩余代数和最近一次命中目标的存档键。
	private static final String STATIONARY_LIFETIME_KEY = "StationaryLifetime";
	/// 魔法星剩余分裂次数的存档字段名称。
	private static final String SPLITS_REMAINING_KEY = "SplitsRemaining";
	/// 魔法星排除目标的存档字段名称。
	private static final String EXCLUDED_TARGET_KEY = "ExcludedTarget";
	/// 单枚星星独立飞行参数的存档键；没有覆盖时保持原有星星规则。
	private static final String FLIGHT_LIFETIME_KEY = "FlightLifetime";
	/// 魔法星伤害倍率的存档字段名称。
	private static final String DAMAGE_MULTIPLIER_KEY = "DamageMultiplier";
	/// 魔法星爆发范围的存档字段名称。
	private static final String BURST_RADIUS_KEY = "BurstRadius";
	private StarSize starSize = StarSize.TINY;
	private int flightLifetimeTicks = MAX_LIFETIME_TICKS;
	@Nullable
	private Double damageMultiplier;
	@Nullable
	private Double burstRadius;
	private int stationaryLifetimeTicks;
	private int splitsRemaining;
	@Nullable
	private UUID excludedTarget;
	// 原版 Owner 可在实体移除后按 UUID 重新解析。飞行中的星只认本次发射的实例。
	@Nullable
	private AnimatedSpecimen sourceQueen;

	public MagicStarProjectile(EntityType<? extends MagicStarProjectile> type, Level level) {
		super(type, level);
	}

	static Vec3 turnTowards(Vec3 current, Vec3 desired) {
		if (current.lengthSqr() == 0.0 || desired.lengthSqr() == 0.0) {
			return current;
		}

		double dot = Mth.clamp(current.dot(desired), -1.0, 1.0);
		double angle = Math.acos(dot);
		if (angle <= HOMING_TURN_RADIANS) {
			return desired;
		}

		if (dot <= OPPOSITE_DIRECTION_DOT) {
			return current.yRot((float) HOMING_TURN_RADIANS);
		}

		double ratio = HOMING_TURN_RADIANS / angle;
		double sine = Math.sin(angle);
		return current.scale(Math.sin((1.0 - ratio) * angle) / sine)
				.add(desired.scale(Math.sin(ratio * angle) / sine)).normalize();
	}

	public static double homingRange() {
		return HOMING_RANGE;
	}

	public void configure(AnimatedSpecimen queen, StarSize size, StarVariant variant, Vec3 position, Vec3 direction) {
		sourceQueen = queen;
		setOwner(queen);
		setStarSize(size);
		setVariant(variant);
		setPos(position);
		setDeltaMovement(direction.normalize().scale(SPEED));
	}

	public StarSize starSize() {
		return starSize;
	}

	/// 路径星星停留在出生位置，接触一个有效敌人后消失。
	public void setStationary(int lifetimeTicks) {
		stationaryLifetimeTicks = lifetimeTicks;
		setDeltaMovement(Vec3.ZERO);
	}

	/// 每条分支独立保存剩余分裂代数，只排除刚命中的目标。
	public void setRefraction(int remaining, @Nullable UUID excluded) {
		splitsRemaining = Math.clamp(remaining, 0, 4);
		excludedTarget = excluded;
	}

	/// 覆盖单枚星星的寿命、攻击属性伤害倍率和爆炸半径，不改变其他技能的默认星星。
	public void setFlightParameters(int lifetimeTicks, double damageMultiplier, double burstRadius) {
		this.flightLifetimeTicks = lifetimeTicks;
		this.damageMultiplier = damageMultiplier;
		this.burstRadius = burstRadius;
	}

	public void setStarSize(StarSize size) {
		starSize = size;
		getEntityData().set(DATA_SIZE, size.wireId());
		refreshDimensions();
	}

	public StarVariant variant() {
		return StarVariant.byId(getEntityData().get(DATA_VARIANT));
	}

	public void setVariant(StarVariant variant) {
		getEntityData().set(DATA_VARIANT, variant.wireId());
	}

	@Override
	public EntityDimensions getDimensions(Pose pose) {
		float width = starSize == null ? StarSize.TINY.width() : starSize.width();
		return EntityDimensions.scalable(width, width);
	}

	@Override
	protected void defineSynchedData(SynchedEntityData.Builder builder) {
		super.defineSynchedData(builder);
		builder.define(DATA_SIZE, StarSize.TINY.wireId());
		builder.define(DATA_VARIANT, StarVariant.A.wireId());
	}

	@Override
	public void onSyncedDataUpdated(EntityDataAccessor<?> accessor) {
		super.onSyncedDataUpdated(accessor);
		if (DATA_SIZE.equals(accessor)) {
			starSize = StarSize.byId(getEntityData().get(DATA_SIZE));
			refreshDimensions();
		}
	}

	@Override
	protected void addAdditionalSaveData(ValueOutput output) {
		super.addAdditionalSaveData(output);
		output.putInt("StarSize", starSize.wireId());
		output.putInt("StarVariant", variant().wireId());
		output.putInt("StarAge", tickCount);
		output.putInt(STATIONARY_LIFETIME_KEY, stationaryLifetimeTicks);
		output.putInt(SPLITS_REMAINING_KEY, splitsRemaining);
		output.putInt(FLIGHT_LIFETIME_KEY, flightLifetimeTicks);
		if (damageMultiplier != null) {
			output.putDouble(DAMAGE_MULTIPLIER_KEY, damageMultiplier);
		}
		if (burstRadius != null) {
			output.putDouble(BURST_RADIUS_KEY, burstRadius);
		}
		if (excludedTarget != null) {
			output.store(EXCLUDED_TARGET_KEY, UUIDUtil.CODEC, excludedTarget);
		}
	}

	@Override
	protected void readAdditionalSaveData(ValueInput input) {
		super.readAdditionalSaveData(input);
		sourceQueen = null;
		setStarSize(StarSize.byId(input.getIntOr("StarSize", StarSize.TINY.wireId())));
		setVariant(StarVariant.byId(input.getIntOr("StarVariant", StarVariant.A.wireId())));
		tickCount = Math.clamp(input.getIntOr("StarAge", 0), 0, 1200);
		stationaryLifetimeTicks = Math.clamp(input.getIntOr(STATIONARY_LIFETIME_KEY, 0), 0, 1200);
		splitsRemaining = Math.clamp(input.getIntOr(SPLITS_REMAINING_KEY, 0), 0, 4);
		flightLifetimeTicks = Math.clamp(input.getIntOr(FLIGHT_LIFETIME_KEY, MAX_LIFETIME_TICKS), 1, 1200);
		damageMultiplier = input.read(DAMAGE_MULTIPLIER_KEY, Codec.doubleRange(0, 100)).orElse(null);
		burstRadius = input.read(BURST_RADIUS_KEY, Codec.doubleRange(0, 32)).orElse(null);
		excludedTarget = input.read(EXCLUDED_TARGET_KEY, UUIDUtil.CODEC).orElse(null);
	}

	@Override
	protected Item getDefaultItem() {
		return Items.NETHER_STAR;
	}

	@Override
	protected double getDefaultGravity() {
		return 0.0;
	}

	@Override
	public void tick() {
		if (isRemoved()) return;
		if (!(level() instanceof ServerLevel level)) {
			setDeltaMovement(getDeltaMovement().normalize().scale(SPEED));
			super.tick();
			return;
		}

		int lifetime = stationaryLifetimeTicks > 0 ? stationaryLifetimeTicks : flightLifetimeTicks;
		var queen = activeQueen(level);
		if (queen == null || tickCount > lifetime || !level.isLoaded(blockPosition())) {
			discard();
			return;
		}

		// 投掷物的 tick 会先施加阻力并再次判定碰撞。星体只推进一次恒速扫掠。
		baseTick();
		if (isRemoved()) return;
		double radius = Math.max(0.25, starSize.width() * 0.55);
		if (stationaryLifetimeTicks > 0) {
			setDeltaMovement(Vec3.ZERO);
			var box = AABB.ofSize(position(), radius * 2, radius * 2, radius * 2);
			var contact = level.getEntitiesOfClass(LivingEntity.class, box, target -> canHit(queen, target))
					.stream().min(Comparator.comparingDouble(target -> target.distanceToSqr(position()))).orElse(null);
			if (contact != null) {
				onHit(new EntityHitResult(contact, contact.getBoundingBox().getCenter()));
			}
		} else {
			fly(level, queen, radius);
		}
		// ServerLevel 在调用 tick 前已递增年龄，最后一刻仍有一次接触机会。
		if (!isRemoved() && tickCount == lifetime) discard();
	}

	@Nullable
	private AnimatedSpecimen activeQueen(ServerLevel level) {
		if (!(getOwner() instanceof AnimatedSpecimen queen) || (sourceQueen != null && sourceQueen != queen)
				|| queen.level() != level || queen.isRemoved() || level.getEntity(queen.getUUID()) != queen
				|| !queen.starsActive()) {
			return null;
		}
		sourceQueen = queen;
		return queen;
	}

	private boolean canHit(AnimatedSpecimen queen, LivingEntity target) {
		return !target.getUUID().equals(excludedTarget) && target.isAlive() && queen.starTarget(target)
				&& level().getEntity(target.getUUID()) == target;
	}

	private Vec3 flightDirection() {
		var movement = getDeltaMovement();
		return movement.lengthSqr() > 1.0E-6 ? movement.normalize() : new Vec3(0, 0, 1);
	}

	private void fly(ServerLevel level, AnimatedSpecimen queen, double radius) {
		Vec3 start = position();
		Vec3 direction = flightDirection();
		if (getType() == QueenStars.HOMING.get()) {
			var target = nearestTarget(level, queen, start);
			if (target != null) {
				direction = turnTowards(direction, target.getBoundingBox().getCenter().subtract(start).normalize());
			}
		}
		setDeltaMovement(direction.scale(SPEED));
		updateRotation();
		Vec3 destination = start.add(getDeltaMovement());
		if (!level.isLoaded(BlockPos.containing(destination))) {
			discard();
			return;
		}
		var block = level.clip(new ClipContext(start, destination,
				ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));
		boolean blocked = block.getType() != HitResult.Type.MISS;
		Vec3 end = blocked ? block.getLocation() : destination;
		var sweep = new AABB(start, end).inflate(radius);
		var candidates = new ArrayList<>(level.getEntitiesOfClass(LivingEntity.class, sweep,
				target -> canHit(queen, target)));
		candidates.sort(Comparator.comparingDouble(target -> target.getBoundingBox().distanceToSqr(start)));
		for (var target : candidates) {
			var expanded = target.getBoundingBox().inflate(radius);
			Vec3 point = expanded.contains(start) ? start : expanded.clip(start, end).orElse(null);
			if (point == null) continue;
			var hit = new EntityHitResult(target, point);
			if (EventHooks.onProjectileImpact(this, hit)) continue;
			onHit(hit);
			return;
		}
		if (blocked && !EventHooks.onProjectileImpact(this, block)) {
			onHit(block);
		} else if (!isRemoved()) {
			setPos(destination);
		}
	}

	@Override
	protected boolean canHitEntity(Entity entity) {
		return level() instanceof ServerLevel && entity instanceof LivingEntity target
				&& getOwner() instanceof AnimatedSpecimen queen && canHit(queen, target);
	}

	@Override
	protected void onHit(HitResult hitResult) {
		if (isRemoved() || !(level() instanceof ServerLevel level)) return;
		var queen = activeQueen(level);
		if (queen == null || (hitResult instanceof EntityHitResult hit && !canHitEntity(hit.getEntity()))) {
			discard();
			return;
		}

		Vec3 point = hitResult.getLocation();
		setPos(point);
		boolean burst = getType() == QueenStars.BURST.get();
		if (!burst && hitResult.getType() == HitResult.Type.BLOCK) {
			discard();
			return;
		}
		float damage = (float) (queen.getAttributeValue(Attributes.ATTACK_DAMAGE)
				* (damageMultiplier == null ? BASE_DAMAGE_RATIO * starSize.scale() : damageMultiplier));
		var damageSource = new DamageSource(level.registryAccess()
				.lookupOrThrow(Registries.DAMAGE_TYPE).getOrThrow(DAMAGE_TYPE), this, queen);
		if (burst) {
			double radius = burstRadius == null ? BASE_BURST_RADIUS * starSize.scale() : burstRadius;
			AABB bounds = AABB.ofSize(point, radius * 2, radius * 2, radius * 2);
			for (var target : level.getEntitiesOfClass(LivingEntity.class, bounds,
					candidate -> candidate.getBoundingBox().distanceToSqr(point) <= radius * radius)) {
				if (isRemoved() || activeQueen(level) != queen) break;
				if (canHit(queen, target)) target.hurtServer(level, damageSource, damage);
			}
		} else if (hitResult instanceof EntityHitResult hit && hit.getEntity() instanceof LivingEntity target) {
			target.hurtServer(level, damageSource, damage);
			if (splitsRemaining > 0 && !isRemoved() && activeQueen(level) == queen) {
				split(level, queen, target, point);
			}
		}
		if (!isRemoved()) discard();
	}

	@Nullable
	private LivingEntity nearestTarget(ServerLevel level, AnimatedSpecimen queen, Vec3 origin) {
		double diameter = HOMING_RANGE * 2;
		var bounds = AABB.ofSize(origin, diameter, diameter, diameter);
		return level.getEntitiesOfClass(LivingEntity.class, bounds, target -> canHit(queen, target)
						&& target.distanceToSqr(origin) <= HOMING_RANGE * HOMING_RANGE)
				.stream().min(Comparator.comparingDouble(target -> target.distanceToSqr(origin))).orElse(null);
	}

	private void split(ServerLevel level, AnimatedSpecimen queen, LivingEntity hitTarget, Vec3 point) {
		// 父星按本代排除项定初始方向，子星从下一刻起只排除这次命中的目标。
		var nearest = nearestTarget(level, queen, point);
		Vec3 base = nearest == null ? flightDirection() : nearest.getBoundingBox().getCenter().subtract(point).normalize();
		for (int index = 0; index < SPLIT_STAR_COUNT; index++) {
			if (isRemoved() || activeQueen(level) != queen) return;
			Vec3 direction = base.yRot(index == 0 ? -SPLIT_ANGLE : SPLIT_ANGLE);
			var child = new MagicStarProjectile(QueenStars.HOMING.get(), level);
			child.configure(queen, starSize, variant(), point.add(direction.scale(starSize.width())), direction);
			child.setRefraction(splitsRemaining - 1, hitTarget.getUUID());
			level.addFreshEntity(child);
		}
	}

	public enum StarSize {
		TINY(0, 0.2F), SMALL(1, 0.5F), MEDIUM(2, 1.0F), LARGE(3, 2.5F);

		private final int wireId;
		private final float width;

		StarSize(int wireId, float width) {
			this.wireId = wireId;
			this.width = width;
		}

		public static StarSize byId(int id) {
			return switch (Mth.clamp(id, 0, 3)) {
				case 1 -> SMALL;
				case 2 -> MEDIUM;
				case 3 -> LARGE;
				default -> TINY;
			};
		}

		public int wireId() {
			return wireId;
		}

		public float width() {
			return width;
		}

		public double scale() {
			return width / TINY.width;
		}
	}

	public enum StarVariant {
		A(0), B(1), C(2), D(3);

		private final int wireId;

		StarVariant(int wireId) {
			this.wireId = wireId;
		}

		public int wireId() {
			return wireId;
		}

		public static StarVariant byId(int id) {
			return switch (Mth.clamp(id, 0, 3)) {
				case 1 -> B;
				case 2 -> C;
				case 3 -> D;
				default -> A;
			};
		}
	}
}
