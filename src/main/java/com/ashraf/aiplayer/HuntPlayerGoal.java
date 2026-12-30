package com.ashraf.aiplayer;

import net.minecraft.entity.ai.goal.Goal;
import net.minecraft.entity.player.PlayerEntity;

import java.util.EnumSet;

// إذا صار دمك 3 قلوب أو أقل يطاردك
public class HuntPlayerGoal extends Goal {
    private final AiPlayerEntity ai;
    private PlayerEntity target;

    public HuntPlayerGoal(AiPlayerEntity ai) {
        this.ai = ai;
        setControls(EnumSet.of(Control.MOVE, Control.LOOK));
    }

    @Override
    public boolean canStart() {
        target = ai.getEntityWorld().getClosestPlayer(ai, 32);
        return target != null && target.isAlive() && !target.isCreative() && !target.isSpectator()
                && (target.getHealth() <= 6 || ai.readyToFight()) && ai.canSee(target);
    }

    @Override
    public boolean shouldContinue() {
        return target != null && target.isAlive() && !target.isCreative() && !target.isSpectator()
                && (target.getHealth() <= 6 || (AiPlayerEntity.isHunted() && ai.getHealth() > 14))
                && target.getEntityWorld() == ai.getEntityWorld()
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
        if (ai.tryAttack(target)) {
            // يقفز ويتحرك حولك
            if (ai.isOnGround()) ai.getJumpControl().setActive();
            ai.getMoveControl().strafeTo(-0.2f, ai.getRandom().nextBoolean() ? 0.8f : -0.8f);
        }
    }

    @Override
    public void start() {
        ai.setHuntingPlayer(true);
    }

    @Override
    public void stop() {
        ai.setHuntingPlayer(false);
        ai.getNavigation().stop();
    }
}
