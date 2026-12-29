package com.ashraf.aiplayer;

import net.minecraft.entity.ai.goal.Goal;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Hand;

import java.util.EnumSet;

// إذا صار دمك 3 قلوب أو أقل يطاردك
public class HuntPlayerGoal extends Goal {
    private final AiPlayerEntity ai;
    private PlayerEntity target;
    private int attackWait;

    public HuntPlayerGoal(AiPlayerEntity ai) {
        this.ai = ai;
        setControls(EnumSet.of(Control.MOVE, Control.LOOK));
    }

    @Override
    public boolean canStart() {
        target = ai.getEntityWorld().getClosestPlayer(ai, 32);
        return target != null && target.isAlive() && !target.isCreative() && !target.isSpectator()
                && target.getHealth() <= 6 && ai.canSee(target);
    }

    @Override
    public boolean shouldContinue() {
        return target != null && target.isAlive() && !target.isCreative() && !target.isSpectator()
                && target.getHealth() <= 6 && target.getEntityWorld() == ai.getEntityWorld()
                && ai.squaredDistanceTo(target) < 64 * 64;
    }

    @Override
    public boolean shouldRunEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        ai.getLookControl().lookAt(target);
        if (ai.age % 5 == 0 || ai.getNavigation().isIdle()) {
            ai.getNavigation().startMovingTo(target, 1.2);
        }
        if (attackWait > 0) attackWait--;
        if (attackWait == 0 && ai.squaredDistanceTo(target) < 6 && ai.canSee(target)
                && ai.getEntityWorld() instanceof ServerWorld world) {
            ai.swingHand(Hand.MAIN_HAND);
            float power = ai.plan().ironMade >= 2 ? 6.0f : 4.0f;
            target.damage(world, world.getDamageSources().mobAttack(ai), power);
            attackWait = 20;
        }
    }

    @Override
    public void stop() {
        ai.getNavigation().stop();
    }
}
