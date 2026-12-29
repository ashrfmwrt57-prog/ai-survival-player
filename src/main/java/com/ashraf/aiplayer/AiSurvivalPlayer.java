package com.ashraf.aiplayer;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.entity.SpawnReason;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.command.CommandManager;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

public class AiSurvivalPlayer implements ModInitializer {
    public static final RegistryKey<EntityType<?>> KEY = RegistryKey.of(
            RegistryKeys.ENTITY_TYPE, Identifier.of("ai_survival_player", "ai_player"));

    public static final EntityType<AiPlayerEntity> AI_PLAYER = Registry.register(
            Registries.ENTITY_TYPE, KEY,
            EntityType.Builder.create(AiPlayerEntity::new, SpawnGroup.CREATURE)
                    .dimensions(0.6f, 1.8f)
                    .build(KEY));

    @Override
    public void onInitialize() {
        FabricDefaultAttributeRegistry.register(AI_PLAYER, AiPlayerEntity.createAttributes());

        // الأمر /aiplayer يُظهر اللاعب الذكي بجانبك
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) ->
                dispatcher.register(CommandManager.literal("aiplayer").executes(context -> {
                    var source = context.getSource();
                    AI_PLAYER.spawn(source.getWorld(),
                            BlockPos.ofFloored(source.getPosition()), SpawnReason.COMMAND);
                    source.sendFeedback(() -> Text.literal("AI player joined!"), false);
                    return 1;
                })));
    }
}
