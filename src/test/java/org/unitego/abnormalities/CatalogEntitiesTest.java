package org.unitego.abnormalities;

import net.minecraft.core.registries.BuiltInRegistries;
import net.neoforged.fml.ModList;
import org.junit.jupiter.api.Test;
import org.unitego.seedoflight.api.containment.GatherAbnormalitiesEvent;

import static org.junit.jupiter.api.Assertions.*;

class CatalogEntitiesTest {
	@Test
	void catalogRegistersWithoutFacilitiesOrGear() {
		var mods = ModList.get();
		assertTrue(mods.isLoaded("seed_of_light"));
		assertFalse(mods.isLoaded("lobecorp"));
		assertFalse(mods.isLoaded("containment"));
		assertFalse(mods.isLoaded("ego_curios"));
		assertFalse(mods.isLoaded("ego_equipment"));
		assertEquals(85, GatherAbnormalitiesEvent.collect().size());
		assertEquals(83, CatalogEntities.types().size());
		for (var type : CatalogEntities.types()) assertSame(type.get(), BuiltInRegistries.ENTITY_TYPE.getValue(type.getId()));
		for (var model : Abnormalities.load().visuals()) assertTrue(BuiltInRegistries.ENTITY_TYPE.containsKey(model.proxy()));
	}
}
