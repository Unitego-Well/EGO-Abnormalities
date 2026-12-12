package org.unitego.abnormalities;

import com.geckolib.constant.dataticket.DataTicket;
import com.geckolib.model.GeoModel;
import com.geckolib.renderer.GeoEntityRenderer;
import com.geckolib.renderer.base.GeoRenderState;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.resources.Identifier;
import org.unitego.abnormalities.CatalogEntities.Signature;

final class SpecimenRenderer extends GeoEntityRenderer<AnimatedSpecimen, LivingEntityRenderState> {
	private static final DataTicket<Integer> PHASE = DataTicket.create("ego_abnormalities:phase", Integer.class);

	SpecimenRenderer(EntityRendererProvider.Context context, Signature signature) {
		super(context, new Model(signature));
	}

	@Override public void addRenderData(AnimatedSpecimen entity, Void related, LivingEntityRenderState state, float partialTick) {
		((GeoRenderState) state).addGeckolibData(PHASE, entity.phase());
	}

	private static final class Model extends GeoModel<AnimatedSpecimen> {
		private static final Identifier SNAKE = Identifier.parse("lobecorp:entity/the_queen_of_hatred_snake");
		private static final Identifier HYSTERICAL = texture("the_queen_of_hatred_hysterical");
		private static final Identifier SNAKE_TEXTURE = texture("the_queen_of_hatred_snake");
		private final Identifier model;
		private final Identifier texture;
		Model(Signature signature) {
			model = Identifier.fromNamespaceAndPath("lobecorp", "entity/" + signature.path);
			texture = texture(signature.path);
		}
		private static Identifier texture(String path) { return Identifier.fromNamespaceAndPath("lobecorp", "geckolib/textures/entity/" + path + ".png"); }
		@Override public Identifier getModelResource(GeoRenderState state) {
			return state.getOrDefaultGeckolibData(PHASE, 1) == 3 ? SNAKE : model;
		}
		@Override public Identifier getTextureResource(GeoRenderState state) {
			return switch (state.getOrDefaultGeckolibData(PHASE, 1)) {
				case 2 -> HYSTERICAL;
				case 3 -> SNAKE_TEXTURE;
				default -> texture;
			};
		}
		@Override public Identifier getAnimationResource(AnimatedSpecimen entity) { return entity.phase() == 3 ? SNAKE : model; }
	}
}
