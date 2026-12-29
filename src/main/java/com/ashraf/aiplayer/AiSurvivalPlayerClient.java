package com.ashraf.aiplayer;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.minecraft.client.render.entity.BipedEntityRenderer;
import net.minecraft.client.render.entity.model.BipedEntityModel;
import net.minecraft.client.render.entity.model.EntityModelLayers;
import net.minecraft.client.render.entity.state.BipedEntityRenderState;
import net.minecraft.util.Identifier;

public class AiSurvivalPlayerClient implements ClientModInitializer {
    private static final Identifier SKIN =
            Identifier.ofVanilla("textures/entity/player/wide/steve.png");

    @Override
    public void onInitializeClient() {
        EntityRendererRegistry.register(AiSurvivalPlayer.AI_PLAYER, context ->
                new BipedEntityRenderer<AiPlayerEntity, BipedEntityRenderState,
                        BipedEntityModel<BipedEntityRenderState>>(context,
                        new BipedEntityModel<>(context.getPart(EntityModelLayers.PLAYER)), 0.5f) {
                    @Override
                    public BipedEntityRenderState createRenderState() {
                        return new BipedEntityRenderState();
                    }

                    @Override
                    public Identifier getTexture(BipedEntityRenderState state) {
                        return SKIN;
                    }
                });
    }
}
