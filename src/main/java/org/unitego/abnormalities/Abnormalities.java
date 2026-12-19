package org.unitego.abnormalities;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.resources.Identifier;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;
import org.unitego.seedoflight.api.containment.GatherAbnormalitiesEvent;
import org.unitego.seedoflight.api.containment.GatherAbnormalitiesEvent.Profile;
import org.unitego.seedoflight.api.containment.GatherToolProgramsEvent;
import org.unitego.seedoflight.api.containment.GatherWorkProgramsEvent;
import org.unitego.seedoflight.api.containment.ResearchBlueprint;
import org.unitego.seedoflight.api.containment.ToolProgram;
import org.unitego.seedoflight.api.containment.WorkIncidentEvent;
import org.unitego.seedoflight.api.containment.WorkProgram;
import org.unitego.seedoflight.api.containment.WorkRisk;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Mod("ego_abnormalities")
public final class Abnormalities {
	private static final List<String> RATINGS = List.of("ZAYIN", "TETH", "HE", "WAW", "ALEPH");

	static int rating(JsonObject entry) {
		return RATINGS.indexOf(entry.get("danger_level").getAsString()) + 1;
	}

	enum Placement { FREE, FIT }

	private static final ModConfigSpec.Builder CLIENT = new ModConfigSpec.Builder();
	static final ModConfigSpec.EnumValue<Placement> PLACEMENT = CLIENT.defineEnum("queenCalloutPlacement", Placement.FREE);

	public Abnormalities(IEventBus bus, ModContainer container) {
		var catalog = load();
		if (!ModList.get().isLoaded("lobecorp")) {
			container.registerConfig(ModConfig.Type.CLIENT, CLIENT.build());
			bus.addListener(QueenLines::register);
			QueenMobEffects.init(bus);
			CatalogEntities.init(bus, catalog.visuals());
			NeoForge.EVENT_BUS.addListener((WorkIncidentEvent event) -> {
				if (event.specimen() instanceof CatalogEntities.StandIn specimen) specimen.escaped(event.escaped());
			});
		}
		NeoForge.EVENT_BUS.addListener((GatherAbnormalitiesEvent event) -> catalog.profiles().forEach(event::register));
		NeoForge.EVENT_BUS.addListener((GatherWorkProgramsEvent event) -> catalog.programs().forEach(event::register));
		NeoForge.EVENT_BUS.addListener((GatherToolProgramsEvent event) -> catalog.tools().forEach(event::register));
	}

	record Catalog(List<Profile> profiles, List<CatalogEntities.Visual> visuals, Map<Identifier, WorkProgram> programs,
	               Map<Identifier, ToolProgram> tools) {}

	static Catalog load() {
		return load(Abnormalities.class.getResourceAsStream("/data/ego_abnormalities/catalog/abnormalities.json"));
	}

	static Catalog load(InputStream resource) {
		try (var reader = new InputStreamReader(Objects.requireNonNull(resource, "Missing catalog"), StandardCharsets.UTF_8)) {
			var root = JsonParser.parseReader(reader).getAsJsonObject();
			if (root.get("schema_version").getAsInt() != 1) throw new IllegalArgumentException("Unsupported catalog schema");
			var profiles = new LinkedHashMap<Identifier, Profile>();
			var visuals = new ArrayList<CatalogEntities.Visual>();
			var programs = new HashMap<Identifier, WorkProgram>();
			var tools = new HashMap<Identifier, ToolProgram>();
			for (var value : root.getAsJsonArray("entries")) {
				var entry = value.getAsJsonObject();
				var visual = CatalogEntities.Visual.read(entry);
				var profile = read(entry, visual.definition());
				if (profiles.putIfAbsent(profile.id(), profile) != null) {
					throw new IllegalArgumentException("Duplicate abnormality: " + profile.id());
				}
				if (entry.get("kind").getAsString().equals("TOOL")) {
					var tool = entry.getAsJsonObject("tool");
					var work = entry.getAsJsonObject("work");
					work.addProperty("rating", rating(entry));
					tool.add("risk", work);
					tool.add("research_stages", entry.get("research_stages"));
					if (tool.has("effect")) tool.addProperty("effect", "lobecorp:" + tool.get("effect").getAsString().toLowerCase(Locale.ROOT));
					tools.put(profile.id(), ToolProgram.CODEC.parse(JsonOps.INSTANCE, tool).getOrThrow());
				} else {
					programs.put(profile.id(), program(entry, profile, visual));
				}
				visuals.add(visual);
			}
			return new Catalog(List.copyOf(profiles.values()), List.copyOf(visuals), Map.copyOf(programs), Map.copyOf(tools));
		} catch (IOException exception) {
			throw new UncheckedIOException(exception);
		}
	}

	private static WorkProgram program(JsonObject entry, Profile profile, CatalogEntities.Visual visual) {
		var preferences = new HashMap<Identifier, Double>();
		var chances = entry.getAsJsonObject("work").getAsJsonObject("preferences");
		chances.entrySet().forEach(chance -> preferences.put(Identifier.fromNamespaceAndPath("lobecorp", chance.getKey()),
				chance.getValue().getAsDouble()));
		var stages = WorkProgram.Stage.CODEC.listOf().parse(JsonOps.INSTANCE, entry.get("research_stages")).getOrThrow();
		var work = entry.getAsJsonObject("work");
		work.addProperty("escapable", visual.escapable());
		work.addProperty("rating", visual.rating());
		var risk = WorkRisk.CODEC.parse(JsonOps.INSTANCE, work).getOrThrow();
		return new WorkProgram(profile.boxes(), preferences, stages, 1, 1, true, risk);
	}

	private static Profile read(JsonObject entry, Identifier species) {
		var equipment = entry.getAsJsonObject("equipment");
		var gifts = equipment == null || !equipment.has("curios") ? List.<Identifier>of()
				: Identifier.CODEC.listOf().parse(JsonOps.INSTANCE, equipment.get("curios")).getOrThrow();
		var recipes = new HashMap<Identifier, ResearchBlueprint>();
		for (var value : entry.getAsJsonArray("blueprints")) {
			var recipe = value.getAsJsonObject();
			var id = Identifier.parse(recipe.get("id").getAsString());
			recipe.addProperty("abnormality", species.toString());
			if (recipes.putIfAbsent(id, ResearchBlueprint.CODEC.parse(JsonOps.INSTANCE, recipe).getOrThrow()) != null) {
				throw new IllegalArgumentException("Duplicate blueprint: " + id);
			}
		}
		return new Profile(species, entry.getAsJsonObject("work").get("boxes").getAsInt(), gifts, recipes);
	}
}
