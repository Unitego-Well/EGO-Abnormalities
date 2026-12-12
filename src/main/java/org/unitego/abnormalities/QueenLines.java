package org.unitego.abnormalities;

import com.google.gson.JsonParser;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class QueenLines {
	static final Map<String, List<String>> POOLS = load();
	private long next;

	private static Map<String, List<String>> load() {
		var resource = QueenLines.class.getResourceAsStream("/assets/lobecorp/callouts/the_queen_of_hatred.json");
		try (var reader = new InputStreamReader(Objects.requireNonNull(resource), StandardCharsets.UTF_8)) {
			var pools = new HashMap<String, List<String>>();
			JsonParser.parseReader(reader).getAsJsonObject().entrySet().forEach(entry -> {
				var lines = entry.getValue().getAsJsonArray().asList().stream().map(value -> value.getAsString()).toList();
				if (lines.isEmpty()) throw new IllegalArgumentException(entry.getKey());
				pools.put(entry.getKey(), lines);
			});
			return Map.copyOf(pools);
		} catch (IOException failure) {
			throw new UncheckedIOException(failure);
		}
	}

	void say(AnimatedSpecimen queen, String event, boolean priority) {
		if (!(queen.level() instanceof ServerLevel level) || !priority && level.getGameTime() < next) return;
		var choices = POOLS.get(event);
		var message = Component.translatable(choices.get(queen.getRandom().nextInt(choices.size())));
		for (var player : level.players()) {
			if (player.distanceToSqr(queen) <= 40 * 40) player.sendSystemMessage(message, true);
		}
		next = level.getGameTime() + 22;
	}
}
