package org.unitego.abnormalities;

import com.google.gson.JsonParser;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

final class QueenLines {
	static final Identifier FILE = Identifier.parse("lobecorp:callouts/the_queen_of_hatred.json");
	static final Map<String, List<String>> POOLS = load();
	private long next;

	private static Map<String, List<String>> load() {
		var resource = QueenLines.class.getResourceAsStream("/assets/" + FILE.getNamespace() + "/" + FILE.getPath());
		try (var reader = new InputStreamReader(Objects.requireNonNull(resource), StandardCharsets.UTF_8)) {
			return read(reader);
		} catch (IOException failure) {
			throw new UncheckedIOException(failure);
		}
	}

	static Map<String, List<String>> read(Reader reader) {
		var pools = new HashMap<String, List<String>>();
		JsonParser.parseReader(reader).getAsJsonObject().entrySet().forEach(entry -> {
			var lines = entry.getValue().getAsJsonArray().asList().stream().map(value -> value.getAsString()).toList();
			if (lines.isEmpty()) throw new IllegalArgumentException(entry.getKey());
			pools.put(entry.getKey(), lines);
		});
		return Map.copyOf(pools);
	}

	static void register(RegisterPayloadHandlersEvent event) {
		event.registrar("1").playToClient(Cue.TYPE, Cue.CODEC);
	}

	void say(AnimatedSpecimen queen, Event event, boolean priority) {
		if (!(queen.level() instanceof ServerLevel level) || !priority && level.getGameTime() < next) return;
		PacketDistributor.sendToPlayersTrackingEntity(queen, new Cue(queen.getId(), event.ordinal(), priority));
		next = level.getGameTime() + 22;
	}

	record Cue(int entityId, int pool, boolean priority) implements CustomPacketPayload {
		static final Type<Cue> TYPE = new Type<>(Identifier.parse("ego_abnormalities:queen_callout"));
		static final StreamCodec<ByteBuf, Cue> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Cue::entityId, ByteBufCodecs.VAR_INT, Cue::pool,
				ByteBufCodecs.BOOL, Cue::priority, Cue::new);

		@Override public Type<Cue> type() { return TYPE; }

		Event event() {
			return pool >= 0 && pool < Event.ALL.length ? Event.ALL[pool] : null;
		}
	}

	enum Event {
		ENGAGE(1, true, 2),
		PHASE_ONE_MONOLOGUE(1, false, 1),
		MARK_VILLAIN(0, true, 1),
		PHASE_ONE_SPELL(1, false, 1),
		PHASE_ONE_LASER(1, true, 2),
		PHASE_TWO_TRANSITION(2, true, 3),
		PHASE_TWO_SWEEP_BURST(2, true, 3),
		PHASE_TWO_MONOLOGUE(2, false, 2),
		PHASE_TWO_ATTACK(2, false, 1),
		PHASE_TWO_BREATHER(2, false, 2),
		PHASE_TWO_LASER(2, true, 2),
		PHASE_THREE_TRANSITION(3, true, 4),
		PHASE_THREE_WHISPER(3, false, 2);

		private static final Event[] ALL = values();
		final String key = name().toLowerCase(Locale.ROOT);
		final int phase;
		final boolean major;
		final int count;

		Event(int phase, boolean major, int count) {
			this.phase = phase;
			this.major = major;
			this.count = count;
		}
	}
}
