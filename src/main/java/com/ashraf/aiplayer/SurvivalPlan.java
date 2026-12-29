package com.ashraf.aiplayer;

public class SurvivalPlan {
    public enum Step {
        CHOP_WOOD, CRAFT_PLANKS, CRAFT_STICKS, CRAFT_TABLE, PLACE_TABLE,
        CRAFT_WOOD_PICKAXE, MINE_STONE, CRAFT_STONE_PICKAXE,
        CRAFT_STONE_AXE, CRAFT_STONE_SWORD, DONE
    }

    public int logs, planks, sticks, cobble, table;
    public boolean tablePlaced, woodPick, stonePick, stoneAxe, stoneSword;

    public Step next() {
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
        return Step.DONE;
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
            default -> { }
        }
    }
}
