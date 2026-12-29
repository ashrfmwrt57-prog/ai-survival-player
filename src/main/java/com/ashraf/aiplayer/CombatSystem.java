package com.ashraf.aiplayer;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Hand;

import java.util.ArrayList;
import java.util.List;

public final class CombatSystem {
    private record HitBack(AiPlayerEntity ai, PlayerEntity player) {}
    private static final List<HitBack> pending = new ArrayList<>();

    public static void register() {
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
                if (hit.ai().isAlive() && !hit.ai().isRetreating() && hit.player().getHealth() > 2
                        && hit.ai().squaredDistanceTo(hit.player()) < 25
                        && hit.player().getEntityWorld() instanceof ServerWorld world) {
                    hit.ai().swingHand(Hand.MAIN_HAND);
                    hit.player().damage(world, world.getDamageSources().mobAttack(hit.ai()), 2.0f);
                }
            }
            pending.clear();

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
            if (nearest == null || ai.squaredDistanceTo(mob) < ai.squaredDistanceTo(nearest)) {
                nearest = mob;
            }
        }
        if (nearest == null) {
            if (ticks % 40 == 0) ai.heal(1.0f);
            return;
        }
        // وقت الهروب لا يقاتل
        if (ai.isRetreating()) return;
        ai.getLookControl().lookAt(nearest);
        ai.getNavigation().startMovingTo(nearest, 1.2);
        if (ticks % 15 == 0 && ai.squaredDistanceTo(nearest) < 6) {
            ai.swingHand(Hand.MAIN_HAND);
            float power = ai.plan().ironMade >= 2 ? 6.0f : 4.0f; // السيف الحديدي أقوى
            nearest.damage(world, world.getDamageSources().mobAttack(ai), power);
        }
    }
}
