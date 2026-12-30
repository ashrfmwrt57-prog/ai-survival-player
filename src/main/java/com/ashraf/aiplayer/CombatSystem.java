package com.ashraf.aiplayer;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.SpawnReason;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;

import java.util.ArrayList;
import java.util.List;

public final class CombatSystem {
    private record HitBack(AiPlayerEntity ai, PlayerEntity player) {}
    private static final List<HitBack> pending = new ArrayList<>();

    private record Respawn(EntityType<?> type, int tick) {}
    private static final List<Respawn> respawns = new ArrayList<>();

    public static void register() {
        // إذا مات يرجع بعد 5 ثوان بجانب اللاعب (ويبدأ من الصفر)
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof AiPlayerEntity
                    && entity.getEntityWorld() instanceof ServerWorld world) {
                respawns.add(new Respawn(entity.getType(), world.getServer().getTicks() + 100));
            }
        });

        // إذا ضربته ضربة، يردها لك مرة واحدة
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (entity instanceof AiPlayerEntity ai
                    && source.getAttacker() instanceof PlayerEntity player) {
                pending.add(new HitBack(ai, player));
            }
        });

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            for (HitBack hit : pending) {
                // لا يقتلك: يتوقف إذا كان دمك قليلاً
                // وقت المطاردة: HuntPlayerGoal و FleeGoal هما المسؤولان
                if (hit.ai().isAlive() && !hit.ai().isRetreating() && !AiPlayerEntity.isHunted()
                        && !hit.ai().isHuntingPlayer() && hit.player().getHealth() > 2
                        && hit.ai().isFacing(hit.player())) {
                    hit.ai().tryAttack(hit.player(), 2.0f);
                }
            }
            pending.clear();

            if (!server.getPlayerManager().getPlayerList().isEmpty()) {
                ServerPlayerEntity player = server.getPlayerManager().getPlayerList().get(0);
                respawns.removeIf(r -> {
                    if (server.getTicks() < r.tick()) return false;
                    if (!(player.getEntityWorld() instanceof ServerWorld world)) return false;
                    Entity born = r.type().create(world, SpawnReason.MOB_SUMMONED);
                    if (born == null) return true;
                    double x = player.getX(), y = player.getY(), z = player.getZ();
                    if (!world.getDimension().hasCeiling()) {
                        double angle = world.getRandom().nextDouble() * Math.PI * 2;
                        x += Math.cos(angle) * 48;
                        z += Math.sin(angle) * 48;
                        BlockPos ground = BlockPos.ofFloored(x, y, z);
                        world.getChunk(ground); // يحمّل المنطقة قبل قياس الارتفاع
                        y = world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES,
                                ground.getX(), ground.getZ());
                    }
                    born.refreshPositionAndAngles(x, y, z, 0, 0);
                    world.spawnEntity(born);
                    player.sendMessage(Text.literal("AI: I'm back!"), false);
                    return true;
                });
            }

            for (ServerWorld world : server.getWorlds()) {
                List<AiPlayerEntity> players = new ArrayList<>();
                for (Entity e : world.iterateEntities()) {
                    if (e instanceof AiPlayerEntity ai && ai.isAlive()) players.add(ai);
                }
                for (AiPlayerEntity ai : players) fight(world, ai, server.getTicks());
            }
        });
    }

    private static void fight(ServerWorld world, AiPlayerEntity ai, int ticks) {
        HostileEntity nearest = null;
        for (HostileEntity mob : world.getEntitiesByClass(HostileEntity.class,
                ai.getBoundingBox().expand(12),
                m -> m.isAlive() && m.getType() != EntityType.CREEPER
                        && m.getType() != EntityType.ENDERMAN && ai.canSee(m))) {
            // الوحوش تهاجمه
            if (!(mob.getTarget() instanceof PlayerEntity)) mob.setTarget(ai);
            boolean threat = ai.squaredDistanceTo(mob) < 16 || ai.getAttacker() == mob;
            if (threat && (nearest == null || ai.squaredDistanceTo(mob) < ai.squaredDistanceTo(nearest))) {
                nearest = mob;
            }
        }
        if (nearest == null) {
            if (ticks % 40 == 0) ai.heal(1.0f);
            return;
        }
        // وقت الهروب أو مطاردة اللاعب لا يقاتل الوحوش
        if (ai.isRetreating() || ai.isHuntingPlayer()) return;
        ai.equipWeapon(false);
        ai.face(nearest);
        ai.getNavigation().startMovingTo(nearest, 1.2);
        ai.tryAttack(nearest);
    }
}
