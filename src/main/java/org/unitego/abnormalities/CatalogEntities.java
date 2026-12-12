package org.unitego.abnormalities;

import com.google.gson.JsonObject;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.ArrayList;
import java.util.List;

final class CatalogEntities {
	static final DeferredRegister.Entities REGISTER = DeferredRegister.createEntities("lobecorp");
	private static final List<DeferredHolder<EntityType<?>, EntityType<StandIn>>> TYPES = new ArrayList<>();

	static void init(IEventBus bus, List<Visual> visuals) {
		for (var visual : visuals) {
			TYPES.add(REGISTER.registerEntityType(visual.id(), (type, level) -> new StandIn(type, level, visual),
					MobCategory.CREATURE, builder -> builder.sized(0.6F, 1.4F)));
		}
		REGISTER.register(bus);
		bus.addListener((EntityAttributeCreationEvent event) -> {
			for (var type : TYPES) event.put(type.get(), Mob.createMobAttributes().build());
		});
	}

	static List<DeferredHolder<EntityType<?>, EntityType<StandIn>>> types() {
		return List.copyOf(TYPES);
	}

	record Visual(String id, Identifier proxy, float scale, String name, boolean escapable) {
		static Visual read(JsonObject entry) {
			var appearance = entry.getAsJsonObject("stand_in");
			var proxy = Identifier.parse(appearance.get("entity_type").getAsString());
			float scale = appearance.get("scale").getAsFloat();
			if (!proxy.getNamespace().equals("minecraft") || !(scale > 0) || !Float.isFinite(scale)) {
				throw new IllegalArgumentException("Invalid appearance: " + proxy);
			}
			return new Visual(entry.get("id").getAsString(), proxy, scale, entry.getAsJsonObject("names").get("en_us").getAsString(),
					entry.get("escapable").getAsBoolean());
		}
	}

	static final class StandIn extends Mob {
		final Visual visual;

		StandIn(EntityType<? extends Mob> type, Level level, Visual visual) {
			super(type, level);
			this.visual = visual;
			setInvulnerable(!visual.escapable());
		}

		@Override
		public Component getDisplayName() {
			if (hasCustomName()) return super.getDisplayName();
			return Component.translatableWithFallback("entity.lobecorp." + visual.id(), visual.name());
		}
	}
}
