package com.ashraf.aiplayer;

import net.minecraft.storage.ReadView;
import net.minecraft.storage.WriteView;
import net.minecraft.util.math.BlockPos;

public class SurvivalPlan {
    public enum Step {
        CHOP_WOOD, CRAFT_PLANKS, CRAFT_STICKS, CRAFT_TABLE, PLACE_TABLE,
        CRAFT_WOOD_PICKAXE, MINE_STONE, CRAFT_STONE_PICKAXE,
        CRAFT_STONE_AXE, CRAFT_STONE_SWORD,
        MINE_IRON, CRAFT_TORCHES, PLACE_FURNACE, SMELT_IRON, CRAFT_IRON, DONE
    }

    // ترتيب الصناعة: الحديد المطلوب ثم العصي (المجموع 33 و 7)
    public enum Iron {
        PICKAXE(3, 2), SWORD(2, 1), CHESTPLATE(8, 0), LEGGINGS(7, 0),
        HELMET(5, 0), BOOTS(4, 0), AXE(3, 2), SHOVEL(1, 2);

        final int ingots, sticks;

        Iron(int ingots, int sticks) {
            this.ingots = ingots;
            this.sticks = sticks;
        }
    }

    public int logs, planks, sticks, cobble, table;
    public boolean tablePlaced, woodPick, stonePick, stoneAxe, stoneSword;
    public int coal, rawIron, ingots, fuel, torches, ironMade;
    public boolean furnacePlaced, stocked;
    public BlockPos tableAt, furnaceAt;

    public Iron nextIron() {
        return ironMade < Iron.values().length ? Iron.values()[ironMade] : null;
    }

    public Step next() {
        Iron item = nextIron();
        if (stoneSword && item == null) return Step.DONE;
        if (!tablePlaced) {
            if (table > 0) return Step.PLACE_TABLE;
            return planks >= 4 ? Step.CRAFT_TABLE : wood();
        }
        if (!woodPick) {
            if (sticks < 2) return stick();
            return planks >= 3 ? Step.CRAFT_WOOD_PICKAXE : wood();
        }
        if (!stonePick) return stoneTool(3, 2, Step.CRAFT_STONE_PICKAXE);
        if (!stoneAxe) return stoneTool(3, 2, Step.CRAFT_STONE_AXE);
        if (!stoneSword) return stoneTool(2, 1, Step.CRAFT_STONE_SWORD);

        // التجهيز قبل النزول: طاولة احتياطية وعصي كافية
        if (!stocked) {
            if (table == 0) return planks >= 4 ? Step.CRAFT_TABLE : wood();
            if (sticks < 12) return stick();
            stocked = true;
        }
        if (ingots >= item.ingots) {
            return sticks < item.sticks ? stick() : Step.CRAFT_IRON;
        }
        if (rawIron >= item.ingots - ingots && (fuel > 0 || coal > 0)) {
            if (furnacePlaced) return Step.SMELT_IRON;
            return cobble >= 8 ? Step.PLACE_FURNACE : Step.MINE_STONE;
        }
        // قطعة فحم تبقى دائماً للفرن
        if (torches < 4 && coal >= 2 && sticks > 7) return Step.CRAFT_TORCHES;
        return Step.MINE_IRON;
    }

    private Step wood() {
        return logs > 0 ? Step.CRAFT_PLANKS : Step.CHOP_WOOD;
    }

    private Step stick() {
        return planks >= 2 ? Step.CRAFT_STICKS : wood();
    }

    private Step stoneTool(int stone, int stickCount, Step craft) {
        if (sticks < stickCount) return stick();
        return cobble >= stone ? craft : Step.MINE_STONE;
    }

    public void apply(Step s) {
        switch (s) {
            case CRAFT_PLANKS -> { logs--; planks += 4; }
            case CRAFT_STICKS -> { planks -= 2; sticks += 4; }
            case CRAFT_TABLE -> { planks -= 4; table++; }
            case PLACE_TABLE -> { table--; tablePlaced = true; }
            case CRAFT_WOOD_PICKAXE -> { planks -= 3; sticks -= 2; woodPick = true; }
            case CRAFT_STONE_PICKAXE -> { cobble -= 3; sticks -= 2; stonePick = true; }
            case CRAFT_STONE_AXE -> { cobble -= 3; sticks -= 2; stoneAxe = true; }
            case CRAFT_STONE_SWORD -> { cobble -= 2; sticks--; stoneSword = true; }
            case CRAFT_TORCHES -> { coal--; sticks--; torches += 4; }
            case PLACE_FURNACE -> { cobble -= 8; furnacePlaced = true; }
            case SMELT_IRON -> {
                if (fuel == 0) { coal--; fuel = 8; }
                fuel--;
                rawIron--;
                ingots++;
            }
            case CRAFT_IRON -> {
                Iron item = nextIron();
                ingots -= item.ingots;
                sticks -= item.sticks;
                ironMade++;
            }
            default -> { }
        }
    }

    public void save(WriteView view) {
        int[] n = {logs, planks, sticks, cobble, table, coal, rawIron, ingots, fuel, torches, ironMade};
        for (int i = 0; i < n.length; i++) view.putInt("PlanN" + i, n[i]);
        boolean[] b = {tablePlaced, woodPick, stonePick, stoneAxe, stoneSword, furnacePlaced, stocked};
        for (int i = 0; i < b.length; i++) view.putBoolean("PlanB" + i, b[i]);
        if (tableAt != null) view.putLong("TableAt", tableAt.asLong());
        if (furnaceAt != null) view.putLong("FurnaceAt", furnaceAt.asLong());
    }

    public void load(ReadView view) {
        int[] n = new int[11];
        for (int i = 0; i < n.length; i++) n[i] = view.getInt("PlanN" + i, 0);
        logs = n[0]; planks = n[1]; sticks = n[2]; cobble = n[3]; table = n[4];
        coal = n[5]; rawIron = n[6]; ingots = n[7]; fuel = n[8]; torches = n[9]; ironMade = n[10];
        tablePlaced = view.getBoolean("PlanB0", false);
        woodPick = view.getBoolean("PlanB1", false);
        stonePick = view.getBoolean("PlanB2", false);
        stoneAxe = view.getBoolean("PlanB3", false);
        stoneSword = view.getBoolean("PlanB4", false);
        furnacePlaced = view.getBoolean("PlanB5", false);
        stocked = view.getBoolean("PlanB6", false);
        long t = view.getLong("TableAt", Long.MIN_VALUE);
        long f = view.getLong("FurnaceAt", Long.MIN_VALUE);
        tableAt = t == Long.MIN_VALUE ? null : BlockPos.fromLong(t);
        furnaceAt = f == Long.MIN_VALUE ? null : BlockPos.fromLong(f);
    }
}
    

