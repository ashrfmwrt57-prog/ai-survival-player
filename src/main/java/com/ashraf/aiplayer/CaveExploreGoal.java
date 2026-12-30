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
import net.minecraft.world.LightType;
import net.minecraft.world.World;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

// بعد إكمال الخطة: يستكشف الكهوف القريبة ويجمع خاماتها
public class CaveExploreGoal extends Goal {
    private final AiPlayerEntity ai;
    private final Set<BlockPos> visited = new HashSet<>();
    private BlockPos ore, spot;
    private int walkTime, mineTime;

    public CaveExploreGoal(AiPlayerEntity ai) {
        this.ai = ai;
        setControls(EnumSet.of(Control.MOVE, Control.LOOK));
    }

    // خامات إضافية تسقط كأغراض ويلتقطها
    public static boolean isExtraOre(BlockState s) {
        return s.isIn(BlockTags.DIAMOND_ORES) || s.isIn(BlockTags.GOLD_ORES)
                || s.isIn(BlockTags.REDSTONE_ORES) || s.isIn(BlockTags.LAPIS_ORES)
                || s.isIn(BlockTags.EMERALD_ORES) || s.isIn(BlockTags.COPPER_ORES);
    }

    private boolean isOre(BlockPos pos) {
        World world = ai.getEntityWorld();
        BlockState s = world.getBlockState(pos);
        if (visited.contains(pos) || !(isExtraOre(s) || s.isIn(BlockTags.IRON_ORES)
                || s.isIn(BlockTags.COAL_ORES))) return false;
        boolean exposed = false;
        for (Direction d : Direction.values()) {
            BlockState near = world.getBlockState(pos.offset(d));
            if (!near.getFluidState().isEmpty()) return false;
            if (near.isAir()) exposed = true;
        }
        return exposed && world.getLightLevel(LightType.SKY, pos.up()) < 8;
    }

    private boolean isCaveSpot(BlockPos pos) {
        World world = ai.getEntityWorld();
        return !visited.contains(pos) && !pos.isWithinDistance(ai.getBlockPos(), 5)
                && world.getBlockState(pos).isAir() && world.getBlockState(pos.up()).isAir()
                && world.getLightLevel(LightType.SKY, pos) == 0
                && !world.getBlockState(pos.down()).getCollisionShape(world, pos.down()).isEmpty()
                && world.getBlockState(pos.down()).getFluidState().isEmpty();
    }

    private boolean nearPlayer() {
        PlayerEntity player = ai.getEntityWorld().getClosestPlayer(ai, -1);
        return player == null || ai.squaredDistanceTo(player) < 32 * 32;
    }

    private boolean search() {
        walkTime = 0;
        mineTime = 0;
        ore = BlockPos.findClosest(ai.getBlockPos(), 8, 5, this::isOre)
                .map(BlockPos::toImmutable).orElse(null);
        if (ore != null) return true;
        spot = BlockPos.findClosest(ai.getBlockPos(), 16, 10, this::isCaveSpot)
                .map(BlockPos::toImmutable).orElse(null);
        if (spot == null) return false;
        Path path = ai.getNavigation().findPathTo(spot, 1);
        if (path == null || !path.reachesTarget()) {
            visited.add(spot);
            spot = null;
            return false;
        }
        return true;
    }

    @Override
    public boolean canStart() {
        if (ai.age % 40 != 0 || AiPlayerEntity.isHunted()
                || ai.plan().next() != SurvivalPlan.Step.DONE || !nearPlayer()) return false;
        if (visited.size() > 500) visited.clear();
        return search();
    }

    @Override
    public boolean shouldContinue() {
        return (ore != null || spot != null) && !AiPlayerEntity.isHunted() && nearPlayer();
    }

    @Override
    public boolean shouldRunEveryTick() {
        return true;
    }

    private void placeTorch() {
        World world = ai.getEntityWorld();
        BlockPos pos = ai.getBlockPos();
        if (ai.plan().torches > 0 && world.getBlockState(pos).isAir()
                && world.getLightLevel(LightType.BLOCK, pos) < 5
                && world.getLightLevel(LightType.SKY, pos) < 8
                && Blocks.TORCH.getDefaultState().canPlaceAt(world, pos)) {
            world.setBlockState(pos, Blocks.TORCH.getDefaultState());
            ai.plan().torches--;
        }
    }

    @Override
    public void tick() {
        placeTorch();
        if (ore != null) {
            if (ai.squaredDistanceTo(ore.toCenterPos()) < 20) {
                ai.getNavigation().stop();
                if (!ai.getMainHandStack().isOf(Items.IRON_PICKAXE)) {
                    ai.setStackInHand(Hand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));
                }
                ai.getLookControl().lookAt(ore.getX() + 0.5, ore.getY() + 0.5, ore.getZ() + 0.5);
                if (++mineTime % 5 == 0) ai.swingHand(Hand.MAIN_HAND);
                ai.getEntityWorld().setBlockBreakingInfo(ai.getId(), ore, Math.min(9, mineTime / 3));
                if (mineTime >= 30) {
                    ai.getEntityWorld().setBlockBreakingInfo(ai.getId(), ore, -1);
                    ai.getEntityWorld().breakBlock(ore, true, ai);
                    visited.add(ore);
                    search();
                }
            } else {
                if (ai.age % 10 == 0) {
                    ai.getNavigation().startMovingTo(ore.getX() + 0.5, ore.getY(), ore.getZ() + 0.5, 1.0);
                }
                if (++walkTime > 200) {
                    visited.add(ore);
                    search();
                }
            }
        } else if (spot != null) {
            if (ai.age % 10 == 0) {
                ai.getNavigation().startMovingTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, 0.9);
            }
            if (ai.getBlockPos().isWithinDistance(spot, 2) || ++walkTime > 300) {
                visited.add(spot);
                spot = null;
                search();
            }
        }
    }

    @Override
    public void stop() {
        ore = null;
        spot = null;
        ai.getNavigation().stop();
    }
}
