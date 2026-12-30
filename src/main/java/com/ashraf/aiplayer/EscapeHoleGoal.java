package com.ashraf.aiplayer;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.ai.goal.Goal;
import net.minecraft.entity.ai.pathing.Path;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;

import java.util.EnumSet;

// إذا علق في حفرة: يبني عموداً من البلوكات تحته ويصعد
public class EscapeHoleGoal extends Goal {
    private final AiPlayerEntity ai;
    private BlockPos base, mining;
    private int targetY, mineTime, placed, time;

    public EscapeHoleGoal(AiPlayerEntity ai) {
        this.ai = ai;
        setControls(EnumSet.of(Control.MOVE, Control.LOOK, Control.JUMP));
    }

    private boolean solid(BlockPos pos) {
        return !ai.getEntityWorld().getBlockState(pos).getCollisionShape(ai.getEntityWorld(), pos).isEmpty();
    }

    // هل يوجد مخرج يمشي إليه من مكانه؟
    private boolean hasExit(BlockPos pos) {
        for (Direction d : Direction.Type.HORIZONTAL) {
            BlockPos side = pos.offset(d);
            if (!solid(side) && !solid(side.up())) return true;
            if (solid(side) && !solid(side.up()) && !solid(side.up(2)) && !solid(pos.up(2))) return true;
        }
        return false;
    }

    // المكان الأعلى الذي يريد الوصول إليه
    private BlockPos higherGoal() {
        BlockPos here = ai.getBlockPos();
        BlockPos goal = ai.lootSpot();
        if (goal == null && ai.plan().next() == SurvivalPlan.Step.CHOP_WOOD) goal = ai.surface();
        if (goal == null && ai.plan().next() == SurvivalPlan.Step.CHOP_WOOD) {
            int top = ai.getEntityWorld().getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES,
                    here.getX(), here.getZ());
            // تحت الأرض: لا توجد طريق، فيبني للأعلى
            if (top >= here.getY() + 4 && !ai.getEntityWorld().isSkyVisible(here)) {
                return new BlockPos(here.getX(), top, here.getZ());
            }
        }
        if (goal == null && !AiPlayerEntity.isHunted()) {
            PlayerEntity player = ai.getEntityWorld().getClosestPlayer(ai, 32);
            if (player != null && player.isOnGround()) goal = player.getBlockPos();
        }
        if (goal == null || goal.getY() < here.getY() + 2) return null;
        Path path = ai.getNavigation().findPathTo(goal, 1);
        return path == null || !path.reachesTarget() ? goal : null;
    }

    @Override
    public boolean canStart() {
        if (ai.age % 40 != 0 || !ai.isOnGround() || ai.isTouchingWater() || ai.isInLava()) return false;
        SurvivalPlan.Step step = ai.plan().next();
        boolean digging = step == SurvivalPlan.Step.MINE_STONE || step == SurvivalPlan.Step.MINE_IRON;
        BlockPos goal = higherGoal();
        if (goal != null) targetY = goal.getY();
        else if (!digging && !hasExit(ai.getBlockPos())) targetY = ai.getBlockY() + 8;
        else return false;
        return true;
    }

    @Override
    public void start() {
        ai.getNavigation().stop();
        base = ai.getBlockPos().toImmutable();
        placed = 0;
        time = 0;
    }

    @Override
    public boolean shouldContinue() {
        if (base == null || placed >= 128 || time > 9000) return false;
        if (ai.getBlockY() >= targetY && ai.isOnGround()) return false;
        // خرج من الحفرة
        return !(placed > 0 && ai.isOnGround() && ai.getEntityWorld().isSkyVisible(ai.getBlockPos())
                && hasExit(ai.getBlockPos()));
    }

    @Override
    public boolean shouldRunEveryTick() {
        return true;
    }

    private boolean diggable(BlockPos pos) {
        World world = ai.getEntityWorld();
        BlockState s = world.getBlockState(pos);
        for (Direction d : Direction.values()) {
            if (!world.getBlockState(pos.offset(d)).getFluidState().isEmpty()) return false;
        }
        return s.isIn(BlockTags.DIRT) || s.isIn(BlockTags.BASE_STONE_OVERWORLD)
                || s.isOf(Blocks.COBBLESTONE) || s.isOf(Blocks.SANDSTONE) || s.isOf(Blocks.GRAVEL);
    }

    // يكسر بلوكاً ويأخذ ما ينفع للبناء
    private void dig(BlockPos pos) {
        if (!pos.equals(mining)) {
            mining = pos.toImmutable();
            mineTime = 0;
        }
        if (++mineTime % 5 == 0) ai.swingHand(Hand.MAIN_HAND);
        ai.getEntityWorld().setBlockBreakingInfo(ai.getId(), pos, Math.min(9, mineTime / 3));
        if (mineTime < 30) return;
        ai.getEntityWorld().setBlockBreakingInfo(ai.getId(), pos, -1);
        BlockState s = ai.getEntityWorld().getBlockState(pos);
        ai.getEntityWorld().breakBlock(pos, false, ai);
        if (s.isIn(BlockTags.DIRT)) ai.inventory().bag().addStack(new ItemStack(Items.DIRT));
        else if (!s.isOf(Blocks.GRAVEL)) ai.plan().cobble++;
        mining = null;
    }

    @Override
    public void tick() {
        time++;
        BlockPos here = ai.getBlockPos();
        if (ai.isOnGround()) base = here.toImmutable();

        // يفرغ السقف أولاً
        BlockPos roof = base.up(2);
        if (solid(roof)) {
            if (diggable(roof)) dig(roof);
            else base = null;
            return;
        }
        // لا يملك بلوكات: يجمع من الجدار
        if (!ai.inventory().hasBuildBlock(ai.plan())) {
            for (Direction d : Direction.Type.HORIZONTAL) {
                for (int y = 0; y <= 1; y++) {
                    BlockPos side = base.offset(d).up(y);
                    if (diggable(side)) {
                        dig(side);
                        return;
                    }
                }
            }
            base = null;
            return;
        }
        ai.getMoveControl().moveTo(base.getX() + 0.5, ai.getY(), base.getZ() + 0.5, 0.5);
        if (ai.isOnGround()) {
            ai.getJumpControl().setActive();
        } else if (ai.getY() >= base.getY() + 1.0
                && ai.getEntityWorld().getBlockState(base).isReplaceable()) {
            var block = ai.inventory().takeBuildBlock(ai.plan());
            if (block != null) {
                ai.getEntityWorld().setBlockState(base, block.getDefaultState());
                ai.swingHand(Hand.MAIN_HAND);
                placed++;
            }
        }
    }

    @Override
    public void stop() {
        base = null;
        mining = null;
    }
}
