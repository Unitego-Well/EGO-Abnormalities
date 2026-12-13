package org.unitego.abnormalities;

import com.geckolib.constant.dataticket.DataTicket;
import com.geckolib.renderer.GeoEntityRenderer;
import com.geckolib.renderer.base.GeoRenderState;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.resources.Identifier;
import org.unitego.abnormalities.CatalogEntities.Signature;
import org.unitego.seedoflight.api.client.GeoAssets;

final class SpecimenRenderer extends GeoEntityRenderer<AnimatedSpecimen, LivingEntityRenderState> {
	private static final DataTicket<Integer> PHASE = DataTicket.create("ego_abnormalities:phase", Integer.class);

	SpecimenRenderer(EntityRendererProvider.Context context, Signature signature) {
		super(context, new Model(signature));
	}

	@Override public void addRenderData(AnimatedSpecimen entity, Void related, LivingEntityRenderState state, float partialTick) {
		((GeoRenderState) state).addGeckolibData(PHASE, entity.phase());
	}

	private static final class Model extends GeoAssets<AnimatedSpecimen> {
		private static final Identifier SNAKE = Identifier.parse("lobecorp:entity/the_queen_of_hatred_snake");
		private static final Identifier HYSTERICAL = texture(Identifier.parse("lobecorp:entity/the_queen_of_hatred_hysterical"));
		private static final Identifier SNAKE_TEXTURE = texture(SNAKE);
		Model(Signature signature) {
			super(Identifier.fromNamespaceAndPath("lobecorp", "entity/" + signature.path));
		}
		@Override public Identifier getModelResource(GeoRenderState state) {
			return state.getOrDefaultGeckolibData(PHASE, 1) == 3 ? SNAKE : super.getModelResource(state);
		}
		@Override public Identifier getTextureResource(GeoRenderState state) {
			return switch (state.getOrDefaultGeckolibData(PHASE, 1)) {
				case 2 -> HYSTERICAL;
				case 3 -> SNAKE_TEXTURE;
				default -> super.getTextureResource(state);
			};
		}
		@Override public Identifier getAnimationResource(AnimatedSpecimen entity) {
			return entity.phase() == 3 ? SNAKE : super.getAnimationResource(entity);
		}
	}
}
