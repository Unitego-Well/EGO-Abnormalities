package org.unitego.abnormalities;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import org.junit.jupiter.api.Test;
import org.unitego.seedoflight.api.containment.GatherAbnormalitiesEvent;
import org.unitego.seedoflight.api.containment.GatherToolProgramsEvent;
import org.unitego.seedoflight.api.containment.GatherWorkProgramsEvent;
import org.unitego.seedoflight.api.containment.WorkRisk;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class CatalogEntitiesTest {
	@Test
	void regularWorkExcludesToolsAndUnlocksAllCatalogBlueprints() {
		var programs = NeoForge.EVENT_BUS.post(new GatherWorkProgramsEvent()).defaults();
		assertEquals(68, programs.size());
		assertFalse(programs.containsKey(Identifier.parse("lobecorp:theresia")));
		int blueprints = 0;
		for (var profile : GatherAbnormalitiesEvent.collect()) {
			var program = programs.get(profile.id());
			if (program == null) {
				assertTrue(profile.blueprints().isEmpty());
				continue;
			}
			assertEquals(profile.boxes(), program.boxes());
			assertEquals(4, program.preferences().size());
			var unlocked = new HashSet<Identifier>();
			for (var stage : program.stages()) unlocked.addAll(stage.blueprints());
			assertEquals(profile.blueprints().keySet(), unlocked);
			blueprints += unlocked.size();
		}
		assertEquals(129, blueprints);
	}

	@Test
	void toolsHaveSeparateStagesAndNeverProduceRegularBoxes() {
		var tools = NeoForge.EVENT_BUS.post(new GatherToolProgramsEvent()).defaults();
		var work = NeoForge.EVENT_BUS.post(new GatherWorkProgramsEvent()).defaults();
		assertEquals(17, tools.size());
		assertEquals(9, tools.values().stream().filter(tool -> tool.effect().isPresent()).count());
		tools.forEach((species, tool) -> {
			assertFalse(work.containsKey(species));
			assertEquals(3, tool.stages().size());
		});
	}

	@Test
	void workRiskFollowsTheCatalogEvenWithoutContainment() {
		var programs = NeoForge.EVENT_BUS.post(new GatherWorkProgramsEvent()).defaults();
		var risk = programs.get(Identifier.parse("lobecorp:der_freischutz")).risk();
		assertEquals(3, risk.counter());
		assertEquals(3, risk.rating());
		assertEquals(3.5F, risk.retaliation().get(WorkRisk.Channel.EROSION));
		assertEquals(39, programs.values().stream().filter(program -> program.risk().escapable() && program.risk().counter() > 0).count());
	}

	@Test
	void catalogRegistersWithoutFacilitiesOrGear() {
		var mods = ModList.get();
		assertTrue(mods.isLoaded("seed_of_light"));
		assertFalse(mods.isLoaded("lobecorp"));
		assertFalse(mods.isLoaded("containment"));
		assertFalse(mods.isLoaded("ego_curios"));
		assertFalse(mods.isLoaded("ego_equipment"));
		assertEquals(85, GatherAbnormalitiesEvent.collect().size());
		assertEquals(85, CatalogEntities.types().size());
		for (var profile : GatherAbnormalitiesEvent.collect()) assertTrue(BuiltInRegistries.ENTITY_TYPE.containsKey(profile.id()));
		for (var type : CatalogEntities.types()) assertSame(type.get(), BuiltInRegistries.ENTITY_TYPE.getValue(type.getId()));
		for (var model : Abnormalities.load().visuals()) assertTrue(BuiltInRegistries.ENTITY_TYPE.containsKey(model.proxy()));
	}
}
