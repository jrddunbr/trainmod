package org.ja4.trainmod;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.resources.Identifier;

final class CrewRenderer<T extends RailwayCrew> extends HumanoidMobRenderer<T, HumanoidRenderState, HumanoidModel<HumanoidRenderState>> {
    private final Identifier texture;

    CrewRenderer(EntityRendererProvider.Context context, String role) {
        super(context, new HumanoidModel<>(context.bakeLayer(ModelLayers.ZOMBIE)), 0.3f);
        texture = Identifier.fromNamespaceAndPath(Trainmod.ID, "textures/entity/" + role + ".png");
    }

    @Override
    public HumanoidRenderState createRenderState() { return new HumanoidRenderState(); }

    @Override
    protected HumanoidModel.ArmPose getArmPose(T crew, net.minecraft.world.entity.HumanoidArm arm) {
        if (crew instanceof SecurityGuard && crew.getMainArm() == arm && crew.isUsingItem()
            && crew.getUseItem().is(net.minecraft.world.item.Items.BOW)) return HumanoidModel.ArmPose.BOW_AND_ARROW;
        return super.getArmPose(crew, arm);
    }

    @Override
    public Identifier getTextureLocation(HumanoidRenderState state) { return texture; }
}
