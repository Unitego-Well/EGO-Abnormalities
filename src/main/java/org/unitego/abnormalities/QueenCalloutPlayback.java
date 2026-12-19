package org.unitego.abnormalities;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.client.event.AddClientReloadListenersEvent;
import net.neoforged.neoforge.client.resources.VanillaClientListeners;
import org.unitego.abnormalities.Abnormalities.Placement;
import org.unitego.abnormalities.CatalogEntities.Signature;
import org.unitego.seedoflight.api.client.window.SubWindowLayer;
import org.unitego.seedoflight.api.client.window.SubWindowOptions;
import org.unitego.seedoflight.api.client.window.SubWindowRenderContext.Frame;
import org.unitego.seedoflight.api.client.window.WindowRect;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

final class QueenCalloutPlayback implements SubWindowLayer {
	private static final int DEFAULT_DURATION_TICKS = 80;
	private static final int PRIORITY_DURATION_TICKS = 110;
	private static final int MAX_CONCURRENT_CALLOUTS = 7;

	private static final int PHASE_ONE_COLOR = 0xFFFFC4EC;
	private static final int PHASE_ONE_OUTLINE = 0xFF3A0D2E;
	private static final int PHASE_TWO_COLOR = 0xFFFF42A1;
	private static final int PHASE_TWO_OUTLINE = 0xFF280417;
	private static final int PHASE_THREE_COLOR = 0xFFE6192E;
	private static final int PHASE_THREE_OUTLINE = 0xFF140004;

	private static final Map<AnimatedSpecimen, QueenCalloutPlayback> ACTIVE = new IdentityHashMap<>();
	private static final Random RANDOM = new Random();
	private static Map<String, List<String>> pools = QueenLines.POOLS;
	private static final int CACHE_LIMIT = 32;
	private static final LinkedHashMap<Phrase, QueenCalloutRenderer.Line> TEMPLATES = new LinkedHashMap<>();
	private static Language language;
	private static boolean unicode;
	private static boolean japanese;
	private static int guiWidth;
	private static int guiHeight;
	private static SubWindowOptions area;

	private final AnimatedSpecimen queen;
	private final List<ActiveCallout> activeCallouts = new ArrayList<>();
	private final QueenCalloutRenderer renderer = new QueenCalloutRenderer();
	private double angle = RANDOM.nextDouble(Math.TAU);
	private boolean dirty = true;
	private boolean changed;
	private double lastTime;
	private Placement placement = Placement.FREE;
	private QueenCalloutRenderer.Canvas previous;

	private QueenCalloutPlayback(AnimatedSpecimen queen) {
		this.queen = queen;
	}

	static void registerReload(AddClientReloadListenersEvent event) {
		var reload = Identifier.parse("ego_abnormalities:queen_callout_pools");
		event.addListener(reload, (ResourceManagerReloadListener) manager -> {
			clear();
			TEMPLATES.clear();
			try (var reader = manager.openAsReader(QueenLines.FILE)) {
				pools = QueenLines.read(reader);
			} catch (IOException | RuntimeException failure) {
				pools = QueenLines.POOLS;
				LogUtils.getLogger().warn("Using bundled Queen callouts", failure);
			}
		});
		event.addDependency(VanillaClientListeners.FONTS, reload);
	}

	static void play(Player player, QueenLines.Cue cue) {
		var event = cue.event();
		if (event == null || !(player.level() instanceof ClientLevel level)
				|| !(level.getEntity(cue.entityId()) instanceof AnimatedSpecimen queen)
				|| queen.getType() != CatalogEntities.ANIMATED.get(Signature.QUEEN).get() || !queen.isAlive()) return;

		var pool = new ArrayList<>(pools.getOrDefault(event.key, QueenLines.POOLS.get(event.key)));
		Collections.shuffle(pool, RANDOM);
		int count = Math.min(event.count, pool.size());
		boolean major = event.major || cue.priority();
		var playback = ACTIVE.computeIfAbsent(queen, QueenCalloutPlayback::new);
		int phase = event.phase == 0 ? queen.phase() : event.phase;
		double spawnDistance = player.distanceTo(queen);
		for (int index = 0; index < count; index++) {
			playback.spawnSingle(level.getGameTime(), phase, pool.get(index), major, spawnDistance);
		}
	}

	private void spawnSingle(long gameTime, int phase, String translationKey, boolean major, double spawnDistance) {
		dirty = true;
		if (activeCallouts.size() >= MAX_CONCURRENT_CALLOUTS) activeCallouts.removeFirst();
		var motion = QueenCalloutMotion.create(RANDOM, angle, phase, spawnDistance);
		angle = (angle + Math.PI * (3 - Math.sqrt(5))) % Math.TAU;
		int duration = major ? PRIORITY_DURATION_TICKS : DEFAULT_DURATION_TICKS;
		activeCallouts.add(new ActiveCallout(new Phrase(phase, translationKey, major), motion, gameTime, duration));
	}

	private static QueenCalloutRenderer.Line layout(int phase, String translationKey, boolean major) {
		int textColor = switch (phase) {
			case 2 -> PHASE_TWO_COLOR;
			case 3 -> PHASE_THREE_COLOR;
			default -> PHASE_ONE_COLOR;
		};
		int outlineColor = switch (phase) {
			case 2 -> PHASE_TWO_OUTLINE;
			case 3 -> PHASE_THREE_OUTLINE;
			default -> PHASE_ONE_OUTLINE;
		};

		Component component = Component.translatable(translationKey).withStyle(style -> style.withColor(textColor).withBold(major));
		return QueenCalloutRenderer.prepare(Minecraft.getInstance().font, component, outlineColor);
	}

	static void tick(ClientLevel level) {
		if (ACTIVE.isEmpty()) return;
		var iterator = ACTIVE.entrySet().iterator();
		while (iterator.hasNext()) {
			var entry = iterator.next();
			var queen = entry.getKey();
			var playback = entry.getValue();
			if (level == null || queen.level() != level || level.getEntity(queen.getId()) != queen || !queen.isAlive()) {
				playback.close();
				iterator.remove();
			} else {
				long now = level.getGameTime();
				playback.dirty |= playback.activeCallouts.removeIf(line -> now - line.started >= line.duration);
				if (playback.activeCallouts.isEmpty()) playback.renderer.hide();
			}
		}
	}

	private static void refreshFonts(Minecraft client) {
		if (language != Language.getInstance()
				|| unicode != client.options.forceUnicodeFont().get() || japanese != client.options.japaneseGlyphVariants().get()) {
			language = Language.getInstance();
			unicode = client.options.forceUnicodeFont().get();
			japanese = client.options.japaneseGlyphVariants().get();
			TEMPLATES.clear();
			for (var playback : ACTIVE.values()) {
				playback.dirty = true;
				for (var line : playback.activeCallouts) line.layout = null;
			}
		}
	}

	static void syncWindows() {
		if (ACTIVE.isEmpty()) return;
		var client = Minecraft.getInstance();
		refreshFonts(client);
		var main = client.getWindow();
		syncWindows(main.getGuiScaledWidth(), main.getGuiScaledHeight(), Abnormalities.PLACEMENT.get());
	}

	static void syncWindows(int width, int height, Placement placement) {
		if (width <= 0 || height <= 0) return;
		if (guiWidth != width || guiHeight != height) {
			area = QueenCalloutRenderer.area(width, height);
			guiWidth = width;
			guiHeight = height;
		}
		for (var playback : ACTIVE.values()) {
			playback.placement = placement;
			if (!playback.activeCallouts.isEmpty()) playback.renderer.show(area, playback);
		}
	}

	@Override
	public boolean extendToWorkArea() {
		return placement == Placement.FREE;
	}

	@Override
	public WindowRect prepare(Frame frame, WindowRect game, WindowRect area) {
		var client = Minecraft.getInstance();
		if (client.player == null || client.level != queen.level() || !queen.isAlive()
				|| client.level.getEntity(queen.getId()) != queen) {
			dirty = true;
			renderer.reset();
			return WindowRect.EMPTY;
		}
		var canvas = new QueenCalloutRenderer.Canvas(area, game, frame.guiScale(), placement);
		double time = client.level.getGameTime() + (double) frame.partialTick();
		changed = dirty || time != lastTime || !canvas.equals(previous);
		if (!changed) return renderer.overflow();
		dirty = false;
		lastTime = time;
		previous = canvas;
		renderer.reset();
		for (var line : activeCallouts) {
			if (line.layout == null) line.layout = line.phrase.template().instantiate();
			renderer.add(canvas, line.layout, line.motion, time - line.started, line.duration);
		}
		return renderer.overflow();
	}

	@Override
	public boolean changed() {
		return changed;
	}

	@Override
	public void draw(RenderTarget target, WindowRect viewport, boolean overflow) {
		renderer.flush(target, viewport, overflow);
	}

	static void clear() {
		ACTIVE.values().forEach(QueenCalloutPlayback::close);
		ACTIVE.clear();
	}

	private void close() {
		renderer.close();
		activeCallouts.clear();
	}

	private record Phrase(int phase, String key, boolean major) {
		QueenCalloutRenderer.Line template() {
			var template = TEMPLATES.get(this);
			if (template != null) return template;
			template = layout(phase, key, major);
			if (TEMPLATES.size() >= CACHE_LIMIT) TEMPLATES.pollFirstEntry();
			TEMPLATES.put(this, template);
			return template;
		}
	}

	private static final class ActiveCallout {
		private final Phrase phrase;
		private final QueenCalloutMotion motion;
		private final long started;
		private final int duration;
		private QueenCalloutRenderer.Line layout;

		private ActiveCallout(Phrase phrase, QueenCalloutMotion motion, long started, int duration) {
			this.phrase = phrase;
			this.motion = motion;
			this.started = started;
			this.duration = duration;
		}
	}

}
