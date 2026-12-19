package org.unitego.abnormalities;

import com.google.gson.JsonObject;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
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
import org.unitego.seedoflight.api.combat.DangerRating;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.SpecimenIdentity;

import java.util.ArrayList;
import java.util.List;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

final class CatalogEntities {
	static final DeferredRegister.Entities REGISTER = DeferredRegister.createEntities("lobecorp");
	private static final List<DeferredHolder<EntityType<?>, EntityType<StandIn>>> TYPES = new ArrayList<>();
	static final EnumMap<Signature, DeferredHolder<EntityType<?>, EntityType<AnimatedSpecimen>>> ANIMATED = new EnumMap<>(Signature.class);
	private static final Map<String, Visual> APPEARANCES = new HashMap<>();
	private static final Visual FALLBACK = new Visual(Identifier.parse("lobecorp:stand_in_abnormality"), false,
			Identifier.withDefaultNamespace("pig"), 1, "Abnormality", false, 0);
	static final DeferredHolder<EntityType<?>, EntityType<StandIn>> LEGACY = REGISTER.registerEntityType(FALLBACK.id(),
			LegacyStandIn::new, MobCategory.MISC, builder -> builder.sized(0.6F, 1.4F));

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
		QueenStars.init(bus);
		for (var visual : visuals) {
			if (visual.proxy == null) {
				var signature = Signature.from(visual.id());
				ANIMATED.put(signature, REGISTER.registerEntityType(visual.id(), (type, level) -> new AnimatedSpecimen(type, level, visual, signature),
						MobCategory.CREATURE, builder -> signature == Signature.QUEEN
								? builder.sized(0.6F, 1.8F).eyeHeight(1.62F) : builder.sized(0.625F, 1.375F).eyeHeight(1F)));
				continue;
			}
			APPEARANCES.put(visual.definition().toString(), visual);
			if (!visual.dedicated()) continue;
			TYPES.add(REGISTER.registerEntityType(visual.id(), (type, level) -> new StandIn(type, level, visual),
					MobCategory.CREATURE, builder -> builder.sized(0.6F, 1.4F)));
		}
		REGISTER.register(bus);
		bus.addListener((EntityAttributeCreationEvent event) -> {
			event.put(LEGACY.get(), Mob.createMobAttributes().add(Attributes.ATTACK_DAMAGE, 3).add(Attributes.MOVEMENT_SPEED, 0.25).build());
			ANIMATED.forEach((signature, type) -> event.put(type.get(), AnimatedSpecimen.attributes(signature)));
			for (var type : TYPES) event.put(type.get(), Mob.createMobAttributes().add(Attributes.ATTACK_DAMAGE, 3)
					.add(Attributes.MOVEMENT_SPEED, 0.25).build());
		});
	}

	static List<DeferredHolder<EntityType<?>, EntityType<StandIn>>> types() {
		return List.copyOf(TYPES);
	}

	record Visual(Identifier definition, boolean dedicated, Identifier proxy, float scale, String name, boolean escapable, int rating) {
		String id() { return definition.getPath(); }

		static Visual read(JsonObject entry) {
			var definition = Identifier.fromNamespaceAndPath("lobecorp", entry.get("id").getAsString());
			var nativeEntity = entry.get("native_entity");
			boolean dedicated = nativeEntity != null && !nativeEntity.isJsonNull() && !nativeEntity.getAsString().isBlank();
			if (dedicated && !definition.equals(Identifier.parse(nativeEntity.getAsString()))) {
				throw new IllegalArgumentException("Mismatched native entity for " + definition);
			}
			var appearance = entry.getAsJsonObject("stand_in");
			Identifier proxy = dedicated ? null : FALLBACK.proxy();
			if (appearance != null) proxy = Identifier.parse(appearance.get("entity_type").getAsString());
			float scale = appearance == null || !appearance.has("scale") ? 1 : appearance.get("scale").getAsFloat();
			if (proxy != null && !proxy.getNamespace().equals("minecraft") || !(scale > 0) || !Float.isFinite(scale)) {
				throw new IllegalArgumentException("Invalid appearance: " + proxy);
			}
			boolean escapable = entry.has("escapable") && entry.get("escapable").getAsBoolean();
			if (escapable && entry.has("kind") && "TOOL".equals(entry.get("kind").getAsString())) {
				throw new IllegalArgumentException("Tool cannot escape: " + definition);
			}
			return new Visual(definition, dedicated, proxy, scale, entry.getAsJsonObject("names").get("en_us").getAsString(),
					escapable, Abnormalities.rating(entry));
		}
	}

	private static final class LegacyStandIn extends StandIn implements SpecimenIdentity {
		private LegacyStandIn(EntityType<StandIn> type, Level level) {
			super(type, level, FALLBACK);
		}

		@Override public Optional<Identifier> definitionId() {
			var profile = appearance();
			return profile == FALLBACK ? Optional.empty() : Optional.of(profile.definition());
		}
	}

	static class StandIn extends PathfinderMob implements DangerRating {
		private static final EntityDataAccessor<String> DEFINITION = SynchedEntityData.defineId(StandIn.class, EntityDataSerializers.STRING);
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
		@Override public int dangerRating() { return appearance().rating(); }

		@Override protected void defineSynchedData(SynchedEntityData.Builder builder) {
			super.defineSynchedData(builder);
			builder.define(DEFINITION, "");
		}

		Visual appearance() {
			return visual == FALLBACK ? APPEARANCES.getOrDefault(getEntityData().get(DEFINITION), FALLBACK) : visual;
		}

		private boolean canEscape() {
			var profile = appearance();
			if (profile == FALLBACK) return false;
			if (level() instanceof ServerLevel level && level.getServer().isSameThread()) {
				return FacilityService.find(level.getServer()).flatMap(service -> service.program(profile.definition()))
						.map(program -> program.risk().escapable()).orElse(profile.escapable());
			}
			return profile.escapable();
		}

		void escaped(boolean active) {
			if (visual.proxy() != null) {
				boolean escapable = canEscape();
				setInvulnerable(!escapable);
				active = active && escapable;
			}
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
			if (visual == FALLBACK) {
				var definition = getEntityData().get(DEFINITION);
				if (!definition.isEmpty()) output.store("definition", Identifier.CODEC, Identifier.parse(definition));
			} else if (visual.proxy() != null) {
				output.store("definition", Identifier.CODEC, visual.definition());
			}
		}

		@Override
		protected void readAdditionalSaveData(ValueInput input) {
			super.readAdditionalSaveData(input);
			boolean active = input.getBooleanOr("escaped", false);
			if (visual.proxy() != null) {
				setPersistenceRequired();
				if (visual == FALLBACK) {
					var definition = input.read("definition", Identifier.CODEC).map(Identifier::toString).orElse("");
					if (hostile() && !getEntityData().get(DEFINITION).equals(definition)) escaped(false);
					getEntityData().set(DEFINITION, definition);
				} else if (active && input.keySet().contains("definition")) {
					// Earlier standalone saves omitted the key. An explicit conflict cannot transfer a breach.
					active = input.read("definition", Identifier.CODEC).filter(visual.definition()::equals).isPresent();
				}
			}
			escaped(active);
		}

		@Override
		public Component getDisplayName() {
			if (hasCustomName()) return super.getDisplayName();
			var display = appearance();
			return Component.translatableWithFallback("entity.lobecorp." + display.id(), display.name());
		}
	}
}
