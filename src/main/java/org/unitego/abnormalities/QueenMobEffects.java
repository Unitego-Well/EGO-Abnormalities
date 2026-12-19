package org.unitego.abnormalities;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.unitego.seedoflight.api.combat.CombatAttributes;

final class QueenMobEffects {
	private static final DeferredRegister<MobEffect> EFFECTS = DeferredRegister.create(BuiltInRegistries.MOB_EFFECT, "lobecorp");
	static final Identifier MARK_MODIFIER = Identifier.parse("lobecorp:effect.hatred_mark_damage_taken");
	static final DeferredHolder<MobEffect, MobEffect> HATRED_MARK = register(
			"hatred_mark", MobEffectCategory.HARMFUL, MARK_MODIFIER, 0.5);
	static final DeferredHolder<MobEffect, MobEffect> QUEEN_DAMAGE_REDUCTION = register(
			"queen_damage_reduction", MobEffectCategory.BENEFICIAL, Identifier.parse("lobecorp:effect.queen_damage_reduction"), -0.5);
	static final int MARK_TICKS = 1200;
	static final int REDUCTION_TICKS = 100;

	private QueenMobEffects() {}

	private static DeferredHolder<MobEffect, MobEffect> register(String name, MobEffectCategory category,
	                                                           Identifier modifier, double amount) {
		return EFFECTS.register(name, () -> new MobEffect(category, 0xFF69B4) {}
				.addAttributeModifier(CombatAttributes.DAMAGE_TAKEN, modifier, Operation.ADD_MULTIPLIED_TOTAL, _ -> amount));
	}

	static void init(IEventBus bus) {
		EFFECTS.register(bus);
	}
}
