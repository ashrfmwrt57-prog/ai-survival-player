package com.ashraf.aiplayer;

import net.minecraft.component.DataComponentTypes;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.ai.goal.Goal;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.ChickenEntity;
import net.minecraft.entity.passive.CowEntity;
import net.minecraft.entity.passive.PigEntity;
import net.minecraft.entity.passive.SheepEntity;

import java.util.EnumSet;

// إذا قلّ أكله يصيد حيوانات
public class FoodHuntGoal extends Goal {
    private final AiPlayerEntity ai;
    private AnimalEntity prey;
    private int time, lootTime;

    public FoodHuntGoal(AiPlayerEntity ai) {
        this.ai = ai;
        setControls(EnumSet.of(Control.MOVE, Control.LOOK));
    }

    private boolean isFood(AnimalEntity a) {
        return a.isAlive() && !a.isBaby() && !a.hasCustomName() && ai.canSee(a)
                && (a instanceof CowEntity || a instanceof PigEntity
                || a instanceof SheepEntity || a instanceof ChickenEntity);
    }

    @Override
    public boolean canStart() {
        if (ai.age % 40 != 0 || AiPlayerEntity.isHunted() || ai.foodCount() >= 3) return false;
        prey = null;
        for (AnimalEntity a : ai.getEntityWorld().getEntitiesByClass(AnimalEntity.class,
                ai.getBoundingBox().expand(16, 6, 16), this::isFood)) {
            if (prey == null || ai.squaredDistanceTo(a) < ai.squaredDistanceTo(prey)) prey = a;
        }
        return prey != null;
    }

    @Override
    public boolean shouldContinue() {
        // بعد القتل يبقى حتى يجمع اللحم
        return prey != null && !AiPlayerEntity.isHunted() && (prey.isAlive() ? time < 300 : lootTime < 80);
    }

    @Override
    public boolean shouldRunEveryTick() {
        return true;
    }

    @Override
    public void start() {
        time = 0;
        lootTime = 0;
    }

    private void collectDrops() {
        lootTime++;
        for (ItemEntity item : ai.getEntityWorld().getEntitiesByClass(ItemEntity.class,
                prey.getBoundingBox().expand(4, 2, 4),
                e -> e.isAlive() && e.getStack().contains(DataComponentTypes.FOOD)
                        && ai.inventory().wants(e.getStack()))) {
            if (ai.age % 5 == 0) ai.getNavigation().startMovingTo(item, 1.1);
            return;
        }
        // ينتظر قليلاً حتى يسقط اللحم
        if (lootTime > 20) lootTime = 80;
    }

    @Override
    public void tick() {
        if (!prey.isAlive()) {
            collectDrops();
            return;
        }
        time++;
        if (ai.age % 5 == 0) ai.getNavigation().startMovingTo(prey, 1.2);
        ai.tryAttack(prey);
    }

    @Override
    public void stop() {
        prey = null;
        ai.getNavigation().stop();
    }
}
