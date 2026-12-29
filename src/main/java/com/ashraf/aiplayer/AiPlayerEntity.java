package com.ashraf.aiplayer;

import net.minecraft.entity.EntityType;
import net.minecraft.entity.ai.goal.Goal;
import net.minecraft.entity.ai.goal.SwimGoal;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.PathAwareEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

public class AiPlayerEntity extends PathAwareEntity {
    private int wood;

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
        goalSelector.add(1, new ChopGoal());
        goalSelector.add(2, new FollowGoal());
    }

    private boolean playerNear(double distance) {
        PlayerEntity player = getEntityWorld().getClosestPlayer(this, distance);
        return player != null;
    }

    // يقطع خشب الأشجار القريبة (وليس خشب البيوت)
    private class ChopGoal extends Goal {
        private final Set<BlockPos> unreachable = new HashSet<>();
        private BlockPos log;
        private int time;

        ChopGoal() {
            setControls(EnumSet.of(Control.MOVE, Control.LOOK));
        }

        // الجذع جزء من شجرة إذا وُجدت أوراق فوقه
        private boolean isTreeLog(BlockPos pos) {
            if (!getEntityWorld().getBlockState(pos).isIn(BlockTags.LOGS)) return false;
            for (BlockPos near : BlockPos.iterate(pos.add(-2, 0, -2), pos.add(2, 7, 2))) {
                if (getEntityWorld().getBlockState(near).isIn(BlockTags.LEAVES)) return true;
            }
            return false;
        }

        @Override
        public boolean canStart() {
            if (!playerNear(20) || getRandom().nextInt(10) != 0) return false;
            log = BlockPos.findClosest(getBlockPos(), 12, 4,
                    pos -> !unreachable.contains(pos) && isTreeLog(pos))
                    .map(BlockPos::toImmutable).orElse(null);
            return log != null;
        }

        @Override
        public boolean shouldContinue() {
            return log != null && playerNear(24)
                    && getEntityWorld().getBlockState(log).isIn(BlockTags.LOGS);
        }

        @Override
        public void start() {
            time = 0;
        }

        @Override
        public void tick() {
            Vec3d center = Vec3d.ofCenter(log);
            getLookControl().lookAt(center.x, center.y, center.z);
            time++;
            if (squaredDistanceTo(center) < 20) {
                getNavigation().stop();
                if (time % 5 == 0) swingHand(Hand.MAIN_HAND);
                if (time >= 30) {
                    getEntityWorld().breakBlock(log, false, AiPlayerEntity.this);
                    wood++;
                    setCustomName(Text.literal("AI | Wood: " + wood));
                    setCustomNameVisible(true);
                    log = null;
                }
            } else {
                getNavigation().startMovingTo(center.x, center.y, center.z, 1.1);
                if (time > 100) {
                    unreachable.add(log);
                    log = null;
                }
            }
        }

        @Override
        public void stop() {
            getNavigation().stop();
        }
    }

    // يتبع أقرب لاعب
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
