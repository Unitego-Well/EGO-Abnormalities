package org.unitego.abnormalities;

import com.google.gson.JsonObject;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.MeleeAttackGoal;
import net.minecraft.world.entity.ai.goal.target.NearestAttackableTargetGoal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.ArrayList;
import java.util.List;
import java.util.EnumMap;

final class CatalogEntities {
	static final DeferredRegister.Entities REGISTER = DeferredRegister.createEntities("lobecorp");
	private static final List<DeferredHolder<EntityType<?>, EntityType<StandIn>>> TYPES = new ArrayList<>();
	static final EnumMap<Signature, DeferredHolder<EntityType<?>, EntityType<AnimatedSpecimen>>> ANIMATED = new EnumMap<>(Signature.class);

	enum Signature {
		RABBITS("training_rabbits"), QUEEN("the_queen_of_hatred");
		final String path;
		Signature(String path) { this.path = path; }
		static Signature from(String path) {
			for (var value : values()) if (value.path.equals(path)) return value;
			throw new IllegalArgumentException("Missing appearance for " + path);
		}
	}

	static void init(IEventBus bus, List<Visual> visuals) {
		for (var visual : visuals) {
			if (visual.proxy == null) {
				var signature = Signature.from(visual.id);
				ANIMATED.put(signature, REGISTER.registerEntityType(visual.id, (type, level) -> new AnimatedSpecimen(type, level, visual, signature),
						MobCategory.CREATURE, builder -> signature == Signature.QUEEN
								? builder.sized(0.6F, 1.8F).eyeHeight(1.62F) : builder.sized(0.625F, 1.375F).eyeHeight(1F)));
				continue;
			}
			TYPES.add(REGISTER.registerEntityType(visual.id(), (type, level) -> new StandIn(type, level, visual),
					MobCategory.CREATURE, builder -> builder.sized(0.6F, 1.4F)));
		}
		REGISTER.register(bus);
		bus.addListener((EntityAttributeCreationEvent event) -> {
			ANIMATED.forEach((signature, type) -> event.put(type.get(), AnimatedSpecimen.attributes(signature)));
			for (var type : TYPES) event.put(type.get(), Mob.createMobAttributes().add(Attributes.ATTACK_DAMAGE, 3)
					.add(Attributes.MOVEMENT_SPEED, 0.25).build());
		});
	}

	static List<DeferredHolder<EntityType<?>, EntityType<StandIn>>> types() {
		return List.copyOf(TYPES);
	}

	record Visual(String id, Identifier proxy, float scale, String name, boolean escapable) {
		static Visual read(JsonObject entry) {
			var appearance = entry.getAsJsonObject("stand_in");
			var id = entry.get("id").getAsString();
			var proxy = appearance == null ? null : Identifier.parse(appearance.get("entity_type").getAsString());
			float scale = appearance == null ? 1 : appearance.get("scale").getAsFloat();
			if (proxy != null && !proxy.getNamespace().equals("minecraft") || !(scale > 0) || !Float.isFinite(scale)) {
				throw new IllegalArgumentException("Invalid appearance: " + proxy);
			}
			return new Visual(id, proxy, scale, entry.getAsJsonObject("names").get("en_us").getAsString(),
					entry.get("escapable").getAsBoolean());
		}
	}

	static class StandIn extends PathfinderMob {
		final Visual visual;
		private MeleeAttackGoal pursuit;
		private NearestAttackableTargetGoal<Player> targeting;

		StandIn(EntityType<? extends PathfinderMob> type, Level level, Visual visual) {
			super(type, level);
			this.visual = visual;
			setInvulnerable(!visual.escapable());
			setPersistenceRequired();
		}

		boolean hostile() { return pursuit != null; }

		void escaped(boolean active) {
			if (active == (pursuit != null)) return;
			if (active) {
				pursuit = new MeleeAttackGoal(this, 1, true);
				targeting = new NearestAttackableTargetGoal<>(this, Player.class, true);
				goalSelector.addGoal(1, pursuit);
				targetSelector.addGoal(1, targeting);
			} else {
				goalSelector.removeGoal(pursuit);
				targetSelector.removeGoal(targeting);
				pursuit = null;
				targeting = null;
				setTarget(null);
				getNavigation().stop();
			}
		}

		@Override
		protected void addAdditionalSaveData(ValueOutput output) {
			super.addAdditionalSaveData(output);
			output.putBoolean("escaped", pursuit != null);
		}

		@Override
		protected void readAdditionalSaveData(ValueInput input) {
			super.readAdditionalSaveData(input);
			escaped(input.getBooleanOr("escaped", false));
		}

		@Override
		public Component getDisplayName() {
			if (hasCustomName()) return super.getDisplayName();
			return Component.translatableWithFallback("entity.lobecorp." + visual.id(), visual.name());
		}
	}
}
