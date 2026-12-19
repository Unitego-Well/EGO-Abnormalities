package org.unitego.abnormalities;

import com.google.gson.JsonParser;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.neoforge.common.NeoForge;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockMakers;
import org.unitego.abnormalities.CatalogEntities.StandIn;
import org.unitego.seedoflight.api.containment.FacilityService;
import org.unitego.seedoflight.api.containment.GatherAbnormalitiesEvent;
import org.unitego.seedoflight.api.containment.SpecimenIdentity;
import org.unitego.seedoflight.api.containment.WorkIncidentEvent;
import org.unitego.seedoflight.api.containment.WorkProgram;
import org.unitego.seedoflight.api.containment.WorkRisk;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StandInTest {
	private static final String LEGACY = "lobecorp:stand_in_abnormality";
	private static final String GIRL = "lobecorp:scorched_girl";
	private static final String TOOL = "lobecorp:theresia";
	private final RegistryAccess registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
	private final ServerLevel level = mock(ServerLevel.class, withSettings().mockMaker(MockMakers.INLINE));
	private final MinecraftServer server = mock(MinecraftServer.class, withSettings().mockMaker(MockMakers.INLINE));

	@BeforeEach
	void setup() {
		when(level.getServer()).thenReturn(server);
		when(server.isSameThread()).thenReturn(true);
		when(level.enabledFeatures()).thenReturn(FeatureFlags.DEFAULT_FLAGS);
		when(level.registryAccess()).thenReturn(registries);
	}

	private static CompoundTag saved(String type, String definition, boolean escaped) {
		var tag = new CompoundTag();
		tag.putString("id", type);
		if (definition != null) tag.putString("definition", definition);
		tag.putBoolean("escaped", escaped);
		return tag;
	}

	private StandIn load(CompoundTag tag) {
		var input = TagValueInput.create(new ProblemReporter.Collector(), registries, tag);
		return assertInstanceOf(StandIn.class, EntityType.create(input, level, EntitySpawnReason.LOAD).orElseThrow());
	}

	private CompoundTag save(StandIn entity) {
		var problems = new ProblemReporter.Collector();
		var output = TagValueOutput.createWithContext(problems, registries);
		assertTrue(entity.save(output));
		assertTrue(problems.isEmpty(), problems::getReport);
		return output.buildResult();
	}

	@Test
	void catalogUsesSharedDefaultsAndRejectsConflictingRegistrations() {
		var entry = """
				{"id":"sample","kind":"MANAGEMENT","danger_level":"TETH","names":{"en_us":"Sample"},
				 "stand_in":{"entity_type":"minecraft:goat"},"blueprints":[],"research_stages":[],
				 "work":{"boxes":1,"preferences":{"instinct":0.5}}}
				""";
		var catalog = readCatalog(entry);
		var visual = catalog.visuals().getFirst();
		assertFalse(visual.dedicated());
		assertEquals(Identifier.parse("minecraft:goat"), visual.proxy());
		assertEquals(1F, visual.scale());
		assertFalse(visual.escapable());
		assertFalse(catalog.programs().get(Identifier.parse("lobecorp:sample")).risk().escapable());
		assertThrows(IllegalArgumentException.class, () -> readCatalog(entry, entry));
		var invalid = JsonParser.parseString(entry).getAsJsonObject();
		invalid.addProperty("native_entity", GIRL);
		assertThrows(IllegalArgumentException.class, () -> readCatalog(invalid.toString()));
		invalid.remove("native_entity");
		invalid.addProperty("kind", "TOOL");
		invalid.addProperty("escapable", true);
		assertThrows(IllegalArgumentException.class, () -> readCatalog(invalid.toString()));
	}

	private static Abnormalities.Catalog readCatalog(String... entries) {
		var json = "{\"schema_version\":1,\"entries\":[" + String.join(",", entries) + "]}";
		return Abnormalities.load(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
	}

	@Test
	void catalogTypesAndBothProxyFormatsResolveTheSameDefinitions() throws IOException {
		var definitions = new HashSet<Identifier>();
		int proxies = 0;
		try (var stream = getClass().getResourceAsStream("/data/ego_abnormalities/catalog/abnormalities.json")) {
			assertNotNull(stream);
			var catalog = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
			for (var value : catalog.getAsJsonArray("entries")) {
				var entry = value.getAsJsonObject();
				var id = entry.get("native_entity").getAsString();
				assertEquals("lobecorp:" + entry.get("id").getAsString(), id);
				assertTrue(definitions.add(Identifier.parse(id)), id);
				if (!entry.has("stand_in")) {
					var signature = CatalogEntities.Signature.from(entry.get("id").getAsString());
					assertEquals(id, CatalogEntities.ANIMATED.get(signature).getId().toString());
					continue;
				}
				proxies++;
				var proxy = entry.getAsJsonObject("stand_in");
				var dedicated = load(saved(id, null, false));
				var legacy = load(saved(LEGACY, id, false));
				assertFalse(dedicated instanceof SpecimenIdentity, id);
				assertInstanceOf(SpecimenIdentity.class, legacy, id);
				assertSame(dedicated.appearance(), legacy.appearance(), id);
				assertEquals(Identifier.parse(proxy.get("entity_type").getAsString()), legacy.appearance().proxy(), id);
				assertEquals(proxy.get("scale").getAsFloat(), legacy.appearance().scale(), id);
				assertEquals(Abnormalities.rating(entry), legacy.dangerRating(), id);
				for (var entity : List.of(dedicated, legacy)) {
					assertEquals(Identifier.parse(id), SpecimenIdentity.resolve(entity).orElseThrow());
					assertEquals(!entry.get("escapable").getAsBoolean(), entity.isInvulnerable(), id);
					assertTrue(entity.isPersistenceRequired(), id);
					var result = save(entity);
					assertEquals(entity == legacy ? LEGACY : id, result.getStringOr("id", ""));
					assertEquals(id, result.getStringOr("definition", ""));
				}
			}
		}
		assertEquals(83, proxies);
		assertEquals(85, definitions.size());
		for (var profile : GatherAbnormalitiesEvent.collect()) assertTrue(definitions.remove(profile.id()));
		assertTrue(definitions.isEmpty());
	}

	@Test
	void dedicatedTypeKeepsItsOwnIdentityAndRejectsConflictingBreachState() {
		var earlier = load(saved(GIRL, null, true));
		assertTrue(earlier.hostile());
		assertTrue(load(save(earlier)).hostile());
		for (var conflict : List.of("lobecorp:the_knight_of_despair", "other:scorched_girl", "bad id")) {
			var tag = saved(GIRL, conflict, true);
			tag.putBoolean("Invulnerable", true);
			var entity = load(tag);
			assertFalse(entity.hostile(), conflict);
			assertFalse(entity.isInvulnerable(), conflict);
			assertSame(earlier.appearance(), entity.appearance());
			assertTrue(SpecimenIdentity.matches(entity, Identifier.parse(GIRL)));
			assertEquals(GIRL, save(entity).getStringOr("definition", ""));
		}
		var malformed = saved(GIRL, null, true);
		malformed.putInt("definition", 1);
		assertFalse(load(malformed).hostile());
	}

	@Test
	void unboundOrNonProxyDefinitionsCannotBorrowThePreviousAppearanceOrAttack() {
		var entity = load(saved(LEGACY, GIRL, true));
		assertTrue(entity.hostile());
		for (var id : List.of("other:scorched_girl", "lobecorp:missing", "lobecorp:training_rabbits",
				"lobecorp:the_queen_of_hatred", LEGACY, "bad id", "")) {
			var tag = saved(LEGACY, id.isEmpty() ? null : id, true);
			entity.load(TagValueInput.create(new ProblemReporter.Collector(), registries, tag));
			assertEquals("stand_in_abnormality", entity.appearance().id(), id);
			assertTrue(SpecimenIdentity.resolve(entity).isEmpty(), id);
			assertEquals(0, entity.dangerRating(), id);
			assertTrue(entity.isInvulnerable(), id);
			NeoForge.EVENT_BUS.post(new WorkIncidentEvent(entity, true));
			assertFalse(entity.hostile(), id);
			var result = save(entity);
			assertFalse(result.getBooleanOr("escaped", true), id);
			assertEquals(Identifier.tryParse(id) == null || id.isEmpty() ? "" : id, result.getStringOr("definition", ""));
		}
	}

	@Test
	void toolsIgnoreStaleEscapesWhileValidBreachesSurviveReloadAndRecapture() {
		for (var type : List.of(TOOL, LEGACY)) {
			var tool = load(saved(type, TOOL, true));
			assertFalse(tool.hostile());
			NeoForge.EVENT_BUS.post(new WorkIncidentEvent(tool, true));
			assertFalse(tool.hostile());
			assertTrue(tool.isInvulnerable());
		}
		var legacy = load(saved(LEGACY, GIRL, false));
		NeoForge.EVENT_BUS.post(new WorkIncidentEvent(legacy, true));
		var restored = load(save(legacy));
		assertTrue(restored.hostile());
		assertEquals(legacy.getUUID(), restored.getUUID());
		NeoForge.EVENT_BUS.post(new WorkIncidentEvent(restored, false));
		assertFalse(load(save(restored)).hostile());
	}

	@Test
	void workProgramOverridesAreResolvedWithTheBoundDefinition() {
		var service = mock(FacilityService.class);
		var marksman = "lobecorp:der_freischutz";
		var preferences = Map.of(Identifier.parse("lobecorp:instinct"), 0.5);
		when(service.program(Identifier.parse(GIRL))).thenReturn(Optional.of(
				new WorkProgram(1, preferences, List.of(), 1, 1, true, new WorkRisk(1, false, Map.of()))));
		when(service.program(Identifier.parse(marksman))).thenReturn(Optional.of(
				new WorkProgram(1, preferences, List.of(), 1, 1, true, new WorkRisk(1, true, Map.of()))));
		try (var lookup = mockStatic(FacilityService.class, withSettings().mockMaker(MockMakers.INLINE))) {
			lookup.when(() -> FacilityService.find(server)).thenReturn(Optional.of(service));
			for (var type : List.of(GIRL, LEGACY)) {
				var entity = load(saved(type, GIRL, true));
				assertTrue(entity.isInvulnerable());
				assertFalse(entity.hostile());
			}
			var enabled = load(saved(marksman, marksman, true));
			assertTrue(enabled.hostile());
			assertFalse(enabled.isInvulnerable());
		}
	}
}
