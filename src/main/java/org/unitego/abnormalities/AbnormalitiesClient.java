package org.unitego.abnormalities;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

@Mod(value = "ego_abnormalities", dist = Dist.CLIENT)
public final class AbnormalitiesClient {
	public AbnormalitiesClient(IEventBus bus) {
		if (ModList.get().isLoaded("lobecorp")) return;
		bus.addListener((RegisterClientPayloadHandlersEvent event) -> event.register(QueenLines.Cue.TYPE,
				(cue, context) -> QueenCalloutPlayback.play(context.player(), cue)));
		bus.addListener(QueenCalloutPlayback::registerReload);
		var events = NeoForge.EVENT_BUS;
		events.addListener((ClientTickEvent.Post event) -> QueenCalloutPlayback.tick(Minecraft.getInstance().level));
		// Set up the layers before SeedOfLight composites this frame at normal priority.
		events.addListener(EventPriority.HIGH, (RenderFrameEvent.Post event) -> QueenCalloutPlayback.syncWindows());
		events.addListener((LevelEvent.Unload event) -> {
			if (event.getLevel() instanceof ClientLevel) QueenCalloutPlayback.clear();
		});
		events.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> QueenCalloutPlayback.clear());
		events.addListener((GameShuttingDownEvent event) -> QueenCalloutPlayback.clear());
	}
}
