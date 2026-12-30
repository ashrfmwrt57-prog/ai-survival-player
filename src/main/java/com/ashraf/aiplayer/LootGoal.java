package com.ashraf.aiplayer;

import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.ai.goal.Goal;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

// يمشي للأغراض القريبة، ويروح لمكان موتك إذا قتلك
public class LootGoal extends Goal {
    private final AiPlayerEntity ai;
    private final Set<Integer> skipped = new HashSet<>();
    private ItemEntity item;
    private BlockPos spot;
    private int spotTime, walkTime;

    public LootGoal(AiPlayerEntity ai) {
        this.ai = ai;
        setControls(EnumSet.of(Control.MOVE, Control.LOOK));
    }

    // يُستدعى إذا قتل لاعباً
    public void goTo(BlockPos pos) {
        spot = pos;
        spotTime = 1200; // دقيقة
        skipped.clear();
    }

    public BlockPos spot() {
        return spot;
    }

    private ItemEntity find() {
        List<ItemEntity> items = ai.getEntityWorld().getEntitiesByClass(ItemEntity.class,
                ai.getBoundingBox().expand(8, 4, 8),
                e -> e.isAlive() && !skipped.contains(e.getId())
                        && ai.inventory().wants(e.getStack()));
        ItemEntity best = null;
        for (ItemEntity e : items) {
            if (best == null || ai.squaredDistanceTo(e) < ai.squaredDistanceTo(best)) best = e;
        }
        return best;
    }

    @Override
    public boolean canStart() {
        if (!(ai.getEntityWorld() instanceof ServerWorld)) return false;
        if (spot != null) return true;
        if (ai.age % 20 != 0) return false;
        item = find();
        return item != null;
    }

    @Override
    public boolean shouldContinue() {
        return spot != null || (item != null && item.isAlive());
    }

    @Override
    public boolean shouldRunEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        if (spot != null && --spotTime <= 0) spot = null;
        if (item == null || !item.isAlive()) {
            walkTime = 0;
            item = find();
        }
        if (item != null) {
            if (ai.age % 5 == 0) ai.getNavigation().startMovingTo(item, 1.2);
            if (++walkTime > 100) {
                skipped.add(item.getId());
                item = null;
            }
            return;
        }
        if (spot == null) return;
        if (ai.getBlockPos().isWithinDistance(spot, 3)) {
            spot = null; // وصل ولم يبق شيء
        } else if (ai.age % 10 == 0) {
            ai.getNavigation().startMovingTo(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, 1.2);
        }
    }

    @Override
    public void stop() {
        item = null;
        ai.getNavigation().stop();
    }
}
