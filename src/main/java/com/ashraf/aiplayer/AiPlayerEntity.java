package com.ashraf.aiplayer;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.ai.goal.Goal;
import net.minecraft.entity.ai.goal.SwimGoal;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.PathAwareEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.world.World;

import java.util.EnumSet;

public class AiPlayerEntity extends PathAwareEntity {
    public AiPlayerEntity(EntityType<? extends PathAwareEntity> type, World world) {
        super(type, world);
        setPersistent();
    }

    public static DefaultAttributeContainer.Builder createAttributes() {
        return MobEntity.createMobAttributes()
                .add(EntityAttributes.MAX_HEALTH, 20.0)
                .add(EntityAttributes.MOVEMENT_SPEED, 0.3)
                .add(EntityAttributes.FOLLOW_RANGE, 48.0);
    }

    @Override
    protected void initGoals() {
        goalSelector.add(0, new SwimGoal(this));
        goalSelector.add(1, new FollowGoal());
    }

    // المرحلة الأولى: يتبع أقرب لاعب
    private class FollowGoal extends Goal {
        private PlayerEntity target;

        FollowGoal() {
            setControls(EnumSet.of(Control.MOVE, Control.LOOK));
        }

        @Override
        public boolean canStart() {
            target = getEntityWorld().getClosestPlayer(AiPlayerEntity.this, 48);
            return target != null && squaredDistanceTo(target) > 16;
        }

        @Override
        public boolean shouldContinue() {
            return target != null && target.isAlive() && squaredDistanceTo(target) > 9;
        }

        @Override
        public void tick() {
            getLookControl().lookAt(target);
            getNavigation().startMovingTo(target, 1.1);
        }

        @Override
        public void stop() {
            getNavigation().stop();
        }
    }
}
