package org.unitego.abnormalities;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.joml.Quaternionf;
import org.unitego.abnormalities.MagicStarProjectile.StarSize;
import org.unitego.abnormalities.MagicStarProjectile.StarVariant;
import org.unitego.seedoflight.api.transform.LcTransform;
import org.unitego.seedoflight.api.virtual.VirtualSpace;

import java.util.List;

final class QueenStars {
	private static final DeferredRegister.Entities TYPES = DeferredRegister.createEntities("lobecorp");
	static final DeferredHolder<EntityType<?>, EntityType<MagicStarProjectile>> NORMAL = register("magic_normal_star");
	static final DeferredHolder<EntityType<?>, EntityType<MagicStarProjectile>> HOMING = register("magic_homing_star");
	static final DeferredHolder<EntityType<?>, EntityType<MagicStarProjectile>> BURST = register("magic_burst_star");
	static final List<DeferredHolder<EntityType<?>, EntityType<MagicStarProjectile>>> ALL = List.of(NORMAL, HOMING, BURST);

	private QueenStars() {}

	private static DeferredHolder<EntityType<?>, EntityType<MagicStarProjectile>> register(String name) {
		return TYPES.registerEntityType(name, MagicStarProjectile::new, MobCategory.MISC,
				builder -> builder.sized(StarSize.TINY.width(), StarSize.TINY.width()));
	}

	static void init(IEventBus bus) { TYPES.register(bus); }

	private static MagicStarProjectile create(ServerLevel level, AnimatedSpecimen queen, EntityType<MagicStarProjectile> type,
	                                          StarSize size, Vec3 position, Vec3 direction) {
		var star = new MagicStarProjectile(type, level);
		star.configure(queen, size, StarVariant.byId(queen.getRandom().nextInt(4)), position, direction);
		return star;
	}

	static void refract(ServerLevel level, AnimatedSpecimen queen, Vec3 target) {
		var direction = target.subtract(queen.getEyePosition()).normalize();
		var origin = queen.getEyePosition().add(direction.scale(queen.getBbWidth()));
		var star = create(level, queen, NORMAL.get(), StarSize.SMALL, origin, direction);
		star.setRefraction(4, null);
		level.addFreshEntity(star);
	}

	static void scatter(ServerLevel level, AnimatedSpecimen queen, Vec3 direction, boolean spin) {
		boolean second = queen.phase() == 2;
		int count = spin ? (second ? 12 : 8) : (second ? 6 : 3);
		for (int index = 0; index < count; index++) {
			var aim = spin ? Vec3.directionFromRotation(0, 360F * index / count)
					: direction.yRot((float) Math.toRadians(-45 + 90.0 * index / (count - 1)));
			var origin = queen.position().add(0, 1.2, 0).add(aim.scale(0.8));
			level.addFreshEntity(create(level, queen, spin ? HOMING.get() : NORMAL.get(),
					spin ? StarSize.MEDIUM : StarSize.TINY, origin, aim));
		}
	}

	static void trail(ServerLevel level, AnimatedSpecimen queen, Vec3 position) {
		var star = create(level, queen, NORMAL.get(), StarSize.MEDIUM, position, Vec3.ZERO);
		star.setStationary(40);
		level.addFreshEntity(star);
	}

	static void starfall(ServerLevel level, AnimatedSpecimen queen, Vec3 center) {
		var anchor = new LcTransform(center, new Quaternionf(), new Vec3(1, 1, 1));
		int interval = queen.phase() == 2 ? 5 : 10;
		VirtualSpace.of(level).spawn(anchor, 200, VirtualSpace.whilePresent(level, queen), node -> {
			if (!queen.starsActive() || !level.isLoaded(BlockPos.containing(center))) return false;
			if ((node.age() - 1) % interval != 0) return true;
			var random = queen.getRandom();
			double angle = random.nextDouble() * Math.TAU;
			double radius = Math.sqrt(random.nextDouble()) * 2.5;
			var origin = center.add(Math.cos(angle) * radius, 12 + random.nextDouble() * 6, Math.sin(angle) * radius);
			var position = BlockPos.containing(origin);
			if (!level.isLoaded(position) || !level.getWorldBorder().isWithinBounds(position)) return true;
			var type = ALL.get(random.nextInt(ALL.size())).get();
			var star = create(level, queen, type, StarSize.MEDIUM, origin, new Vec3(0, -1, 0));
			star.setFlightParameters(40, 1, 2.5);
			level.addFreshEntity(star);
			return true;
		});
	}
}
