package com.ashraf.aiplayer;

import net.minecraft.entity.ItemEntity;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.storage.ReadView;
import net.minecraft.storage.WriteView;

// حقيبة الـ AI: التقاط الأغراض وترتيبها وحفظها
public class InventorySystem {
    private final SimpleInventory bag = new SimpleInventory(36);

    public SimpleInventory bag() {
        return bag;
    }

    public static boolean isJunk(ItemStack s) {
        return s.isOf(Items.ROTTEN_FLESH) || s.isOf(Items.GRAVEL) || s.isOf(Items.DIRT)
                || s.isOf(Items.POISONOUS_POTATO) || s.isOf(Items.SPIDER_EYE);
    }

    private static boolean isResource(ItemStack s) {
        return s.isIn(ItemTags.LOGS) || s.isIn(ItemTags.PLANKS) || s.isOf(Items.STICK)
                || s.isOf(Items.COBBLESTONE) || s.isOf(Items.COBBLED_DEEPSLATE)
                || s.isOf(Items.COAL) || s.isOf(Items.RAW_IRON) || s.isOf(Items.IRON_INGOT)
                || s.isOf(Items.TORCH);
    }

    private int freeSlots() {
        int free = 0;
        for (int i = 0; i < bag.size(); i++) if (bag.getStack(i).isEmpty()) free++;
        return free;
    }

    public boolean wants(ItemStack s) {
        if (isResource(s)) return true;
        if (isJunk(s)) return freeSlots() > 4;
        if (bag.canInsert(s)) return true;
        for (int i = 0; i < bag.size(); i++) if (isJunk(bag.getStack(i))) return true;
        return false;
    }

    public void pickUpNearby(AiPlayerEntity ai, ServerWorld world) {
        for (ItemEntity item : world.getEntitiesByClass(ItemEntity.class,
                ai.getBoundingBox().expand(1.5, 1.0, 1.5),
                e -> e.isAlive() && !e.cannotPickup() && wants(e.getStack()))) {
            ItemStack stack = item.getStack().copy();
            if (isResource(stack)) {
                // المواد الخام تدخل مخزون الصناعة مباشرة
                addResource(ai.plan(), stack);
                item.discard();
                continue;
            }
            if (!bag.canInsert(stack)) throwJunk(ai, world);
            useTool(ai.plan(), stack);
            ItemStack left = bag.addStack(stack);
            if (left.isEmpty()) item.discard();
            else item.setStack(left);
        }
    }

    private static void addResource(SurvivalPlan plan, ItemStack s) {
        int n = s.getCount();
        if (s.isIn(ItemTags.LOGS)) plan.logs += n;
        else if (s.isIn(ItemTags.PLANKS)) plan.planks += n;
        else if (s.isOf(Items.STICK)) plan.sticks += n;
        else if (s.isOf(Items.COBBLESTONE) || s.isOf(Items.COBBLED_DEEPSLATE)) plan.cobble += n;
        else if (s.isOf(Items.COAL)) plan.coal += n;
        else if (s.isOf(Items.RAW_IRON)) plan.rawIron += n;
        else if (s.isOf(Items.IRON_INGOT)) plan.ingots += n;
        else if (s.isOf(Items.TORCH)) plan.torches += n;
    }

    // إذا التقط أداة جاهزة لا يصنعها من جديد
    private static void useTool(SurvivalPlan plan, ItemStack s) {
        boolean better = s.isOf(Items.STONE_PICKAXE) || s.isOf(Items.IRON_PICKAXE)
                || s.isOf(Items.DIAMOND_PICKAXE) || s.isOf(Items.NETHERITE_PICKAXE);
        if (better) {
            plan.woodPick = true;
            plan.stonePick = true;
        } else if (s.isOf(Items.WOODEN_PICKAXE)) {
            plan.woodPick = true;
        }
    }

    private void throwJunk(AiPlayerEntity ai, ServerWorld world) {
        for (int i = 0; i < bag.size(); i++) {
            if (isJunk(bag.getStack(i))) {
                ItemEntity thrown = ai.dropStack(world, bag.removeStack(i));
                if (thrown != null) thrown.setPickupDelay(100);
                return;
            }
        }
    }

    // يسحب بلوك واحد من الحقيبة أو من الحجر المخزن
    public boolean hasBuildBlock(SurvivalPlan plan) {
        if (plan.cobble > 0) return true;
        for (int i = 0; i < bag.size(); i++) if (bag.getStack(i).isOf(Items.DIRT)) return true;
        return false;
    }

    public net.minecraft.block.Block takeBuildBlock(SurvivalPlan plan) {
        for (int i = 0; i < bag.size(); i++) {
            if (bag.getStack(i).isOf(Items.DIRT)) {
                bag.removeStack(i, 1);
                return net.minecraft.block.Blocks.DIRT;
            }
        }
        if (plan.cobble <= 0) return null;
        plan.cobble--;
        return net.minecraft.block.Blocks.COBBLESTONE;
    }

    public void dropAll(AiPlayerEntity ai, ServerWorld world) {
        for (int i = 0; i < bag.size(); i++) {
            ItemStack s = bag.removeStack(i);
            if (!s.isEmpty()) ai.dropStack(world, s);
        }
    }

    public void save(WriteView view) {
        var list = view.getListAppender("AiBag", ItemStack.CODEC);
        for (int i = 0; i < bag.size(); i++) {
            if (!bag.getStack(i).isEmpty()) list.add(bag.getStack(i));
        }
    }

    public void load(ReadView view) {
        bag.clear();
        for (ItemStack s : view.getTypedListView("AiBag", ItemStack.CODEC)) bag.addStack(s);
    }
}
