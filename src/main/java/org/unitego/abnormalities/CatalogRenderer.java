package org.unitego.abnormalities;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import org.unitego.abnormalities.CatalogEntities.StandIn;

import java.util.Map;
import java.util.WeakHashMap;

@EventBusSubscriber(modid = "ego_abnormalities", value = Dist.CLIENT)
public final class CatalogRenderer extends EntityRenderer<StandIn, CatalogRenderer.State> {
	private final Map<StandIn, Entity> proxies = new WeakHashMap<>();

	@SubscribeEvent
	public static void register(EntityRenderersEvent.RegisterRenderers event) {
		for (var type : CatalogEntities.types()) event.registerEntityRenderer(type.get(), CatalogRenderer::new);
		CatalogEntities.ANIMATED.forEach((signature, type) -> event.registerEntityRenderer(type.get(), context -> new SpecimenRenderer(context, signature)));
	}

	private CatalogRenderer(EntityRendererProvider.Context context) {
		super(context);
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	@SuppressWarnings("unchecked")
	public void extractRenderState(StandIn entity, State state, float partialTick) {
		super.extractRenderState(entity, state, partialTick);
		var proxy = proxies.computeIfAbsent(entity, target -> BuiltInRegistries.ENTITY_TYPE.getOptional(target.visual.proxy())
				.orElseThrow().create(target.level(), EntitySpawnReason.LOAD));
		state.delegate = null;
		state.visual = null;
		if (proxy == null) return;
		proxy.absSnapTo(entity.getX(), entity.getY(), entity.getZ(), entity.getYRot(partialTick), entity.getXRot(partialTick));
		state.delegate = (EntityRenderer<Entity, EntityRenderState>) entityRenderDispatcher.getRenderer(proxy);
		state.visual = state.delegate.createRenderState(proxy, partialTick);
		state.visual.nameTag = null;
		state.scale = entity.visual.scale();
	}

	@Override
	public void submit(State state, PoseStack poses, SubmitNodeCollector collector, CameraRenderState camera) {
		super.submit(state, poses, collector, camera);
		if (state.delegate == null) return;
		poses.pushPose();
		try {
			poses.scale(state.scale, state.scale, state.scale);
			state.delegate.submit(state.visual, poses, collector, camera);
		} finally {
			poses.popPose();
		}
	}

	static final class State extends EntityRenderState {
		private EntityRenderer<Entity, EntityRenderState> delegate;
		private EntityRenderState visual;
		private float scale;
	}
}
