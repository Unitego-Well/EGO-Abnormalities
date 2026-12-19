package org.unitego.abnormalities;

import com.google.gson.JsonParser;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.ValueInput;
import org.mockito.MockMakers;
import org.unitego.seedoflight.api.combat.CombatAttachments;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import org.junit.jupiter.api.Test;
import org.unitego.seedoflight.api.containment.GatherAbnormalitiesEvent;
import org.unitego.seedoflight.api.containment.GatherToolProgramsEvent;
import org.unitego.seedoflight.api.containment.GatherWorkProgramsEvent;
import org.unitego.seedoflight.api.containment.ToolProgram;
import org.unitego.seedoflight.api.containment.WorkRisk;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CatalogEntitiesTest {
	@Test void queenConvertsLegacyDeadlinesAndPreservesExistingCooldowns() {
		var queen = mock(AnimatedSpecimen.class, withSettings().mockMaker(MockMakers.INLINE));
		var level = mock(ServerLevel.class, withSettings().mockMaker(MockMakers.INLINE));
		when(queen.level()).thenReturn(level);
		when(queen.phase()).thenReturn(1);
		when(level.getGameTime()).thenReturn(100L);
		var laser = QueenSkill.LASER.id;
		var sweep = QueenSkill.SWEEP.id;
		var values = new AtomicReference<>(Map.of(laser, 12L));
		when(queen.getExistingDataOrNull(CombatAttachments.SKILL_COOLDOWNS)).thenAnswer(call -> values.get());
		doAnswer(call -> values.getAndSet(call.getArgument(1))).when(queen).setData(eq(CombatAttachments.SKILL_COOLDOWNS), anyMap());
		var input = mock(ValueInput.class);
		doReturn(Optional.of(Map.of(laser, 150L, sweep, 130L, QueenSkill.SPIN.id, 90L)))
				.when(input).read(eq("QueenCooldowns"), any());
		var combat = new QueenCombat(queen);
		combat.load(input);
		assertEquals(Map.of(laser, 12L, sweep, 30L), values.get());
		when(level.getGameTime()).thenReturn(8000L);
		assertEquals(30, combat.offers().stream().filter(offer -> offer.id().equals(sweep)).findFirst().orElseThrow().remainingTicks());
	}

	@Test void magicStarRegistrationsAndTurnLimitAreIndependentOfContainment() {
		assertEquals(3, QueenStars.ALL.size());
		for (var type : QueenStars.ALL) assertSame(type.get(), BuiltInRegistries.ENTITY_TYPE.getValue(type.getId()));
		assertSame(CatalogEntities.LEGACY.get(), BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.parse("lobecorp:stand_in_abnormality")));
		var forward = new Vec3(0, 0, 1);
		var turn = MagicStarProjectile.turnTowards(forward, new Vec3(1, 0, 0));
		assertEquals(1, turn.length(), 1e-6);
		assertEquals(12, Math.toDegrees(Math.acos(forward.dot(turn))), 1e-5);
		assertEquals(forward, MagicStarProjectile.turnTowards(forward, Vec3.ZERO));
		assertEquals(1, MagicStarProjectile.turnTowards(forward, forward.reverse()).length(), 1e-6);
	}

	@Test void flightKeepsRangeAndBoundsVerticalSpeed() {
		var near = QueenFlight.velocity(1, new Vec3(0, 20, 4), -2, 0, 1);
		assertTrue(near.z < 0);
		assertEquals(0.28, near.y);
		var far = QueenFlight.velocity(2, new Vec3(0, -20, 12), -10, 0, 1);
		assertEquals(0.42, far.z, 1e-6);
		assertEquals(-0.25, far.y);
		var side = QueenFlight.velocity(1, new Vec3(0, 0, 12), -2, 0, -1);
		assertEquals(0, side.z, 1e-6);
		assertTrue(side.x > 0);
		assertTrue(Double.isFinite(QueenFlight.velocity(1, Vec3.ZERO, 0, 0, 1).lengthSqr()));
	}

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
	void toolsRetainTheirOwnCatalystRatingAndTimedRetaliation() {
		var tools = NeoForge.EVENT_BUS.post(new GatherToolProgramsEvent()).defaults();
		assertEquals(10, tools.values().stream().filter(tool -> !tool.risk().retaliation().isEmpty()).count());
		tools.values().forEach(tool -> assertEquals(tool.mode() == ToolProgram.Mode.INSTANT, tool.risk().retaliation().isEmpty()));
		var adjustment = tools.get(Identifier.parse("lobecorp:behavior_adjustment"));
		assertEquals(new WorkRisk(0, false, Map.of(WorkRisk.Channel.SPIRIT, 4F), 2), adjustment.risk());
		var notes = tools.get(Identifier.parse("lobecorp:notes_from_a_crazed_researcher"));
		assertEquals(new WorkRisk(0, false, Map.of(WorkRisk.Channel.PHYSICS, 8F), 3), notes.risk());
		var happy = tools.get(Identifier.parse("lobecorp:you_must_be_happy"));
		assertEquals(400, happy.duration());
		assertEquals(new WorkRisk(0, false, Map.of(WorkRisk.Channel.PHYSICS, 6F), 1), happy.risk());
		assertEquals(4, tools.get(Identifier.parse("lobecorp:express_train_to_hell")).risk().rating());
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
		assertEquals(83, CatalogEntities.types().size());
		assertEquals(2, CatalogEntities.ANIMATED.size());
		for (var profile : GatherAbnormalitiesEvent.collect()) assertTrue(BuiltInRegistries.ENTITY_TYPE.containsKey(profile.id()));
		for (var type : CatalogEntities.types()) assertSame(type.get(), BuiltInRegistries.ENTITY_TYPE.getValue(type.getId()));
		for (var model : Abnormalities.load().visuals()) {
			assertTrue(model.rating() >= 1 && model.rating() <= 5, model.id());
			if (model.proxy() == null) assertTrue(CatalogEntities.ANIMATED.containsKey(CatalogEntities.Signature.from(model.id())));
			else assertTrue(BuiltInRegistries.ENTITY_TYPE.containsKey(model.proxy()));
		}
	}

	@Test
	void phaseChangeOccursOnceAfterTheOuterDamageScope() {
		var scope = new AnimatedSpecimen.DamageScope();
		var outer = scope.enter(true);
		assertFalse(scope.lethal(3));
		var inner = scope.enter(true);
		assertTrue(scope.lethal(0));
		assertFalse(scope.exit(inner));
		assertTrue(scope.lethal(-12));
		assertTrue(scope.exit(outer));
		var bypass = scope.enter(false);
		assertFalse(scope.lethal(0));
		assertFalse(scope.exit(bypass));
	}

	@Test
	void queenPhasesUseOnlyTheirOwnSkillsAndCompleteLanguagePools() throws IOException {
		assertEquals(22, QueenSkill.ALL.size());
		assertEquals(22, QueenSkill.ALL.stream().map(skill -> skill.id).distinct().count());
		assertEquals(4, QueenSkill.ALL.stream().filter(skill -> skill.supports(3)).count());
		assertEquals(13, QueenLines.POOLS.size());
		assertEquals(64, QueenLines.POOLS.values().stream().mapToInt(List::size).sum());
		for (var language : List.of("en_us", "zh_cn")) {
			try (var stream = getClass().getResourceAsStream("/assets/ego_abnormalities/lang/" + language + ".json")) {
				assertNotNull(stream);
				var entries = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
				for (var pool : QueenLines.POOLS.values()) for (var key : pool) assertTrue(entries.has(key), key);
				for (var skill : QueenSkill.ALL) assertTrue(entries.has(skill.id.toLanguageKey("entity_skill")), skill.name());
			}
		}
		assertEquals(0, QueenSkill.HATRED_CHARGE.weight(3, 2, 1, false));
		assertEquals(44, QueenSkill.HATRED_CHARGE.weight(3, 12, 1, false));
		assertEquals(0, QueenSkill.CONVERGENT.weight(1, 6, 2, false));
		assertEquals(34, QueenSkill.CONVERGENT.weight(2, 6, 2, false));
		assertEquals(0, QueenSkill.SPIN.weight(3, 2, 4, false));
	}

	@Test
	void modelsTexturesAndAnimationClipsShipWithTheStandaloneProvider() throws IOException {
		var root = "/assets/lobecorp/geckolib/";
		var clips = Map.of("training_rabbits", List.of("animation.training_rabbits.new"),
				"the_queen_of_hatred", List.of("idle", "walk", "attack"), "the_queen_of_hatred_snake", List.of("idle", "move", "charge"));
		for (var entry : clips.entrySet()) {
			var name = entry.getKey();
			assertNotNull(getClass().getResource(root + "textures/entity/" + name + ".png"));
			assertNotNull(getClass().getResource(root + "models/entity/" + name + ".geo.json"));
			try (var stream = getClass().getResourceAsStream(root + "animations/entity/" + name + ".animation.json")) {
				assertNotNull(stream);
				var animations = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
						.getAsJsonObject().getAsJsonObject("animations");
				for (var clip : entry.getValue()) assertTrue(animations.has(clip), clip);
				if (name.startsWith("the_queen")) {
					for (var skill : QueenSkill.ALL) {
						if (skill.supports(3) == name.endsWith("snake")) assertTrue(animations.has(skill.animation), skill.name());
					}
				}
			}
		}
		assertNotNull(getClass().getResource(root + "textures/entity/the_queen_of_hatred_hysterical.png"));
	}
}
