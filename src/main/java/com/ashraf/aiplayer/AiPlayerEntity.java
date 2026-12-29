package com.ashraf.aiplayer;

import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.ai.NoPenaltyTargeting;
import net.minecraft.entity.ai.goal.Goal;
import net.minecraft.entity.ai.goal.SwimGoal;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.PathAwareEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

public class AiPlayerEntity extends PathAwareEntity {
    private final SurvivalPlan plan = new SurvivalPlan();
    private static boolean hunted; // وضع المطاردة
    private int panic;

    static {
        // أوامر الدردشة
        ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
            String text = message.getContent().getString().trim().toLowerCase();
            if (text.equals("spuudren") || text.equals("speedrun")) {
                hunted = true;
                sender.sendMessage(Text.literal("Hunt started! Catch me!"), false);
            } else if (text.equals("stop")) {
                hunted = false;
                sender.sendMessage(Text.literal("Friends again."), false);
            }
        });
    }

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
        goalSelector.add(1, new FleeGoal());
        goalSelector.add(2, new WorkGoal());
        goalSelector.add(3, new FollowGoal());
    }

    @Override
    public boolean damage(ServerWorld world, DamageSource source, float amount) {
        boolean hurt = super.damage(world, source, amount);
        // إذا ضربته: يهرب أحياناً، ودائماً إذا كان دمه قليلاً
        if (hurt && source.getAttacker() instanceof PlayerEntity
                && (getHealth() <= 8 || getRandom().nextBoolean())) {
            panic = 120;
        }
        return hurt;
    }

    @Override
    public void tick() {
        super.tick();
        if (panic > 0) panic--;
        if (!hunted || age % 10 != 0 || getEntityWorld().isClient()) return;
        // بوصلة: الاتجاه والمسافة على الشاشة
        if (getEntityWorld().getClosestPlayer(this, -1) instanceof ServerPlayerEntity player) {
            double dx = getX() - player.getX();
            double dz = getZ() - player.getZ();
            float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
            float turn = MathHelper.wrapDegrees(yaw - player.getYaw());
            String way = Math.abs(turn) < 45 ? "AHEAD" : Math.abs(turn) > 135 ? "BEHIND"
                    : turn > 0 ? "RIGHT" : "LEFT";
            player.sendMessage(Text.literal("AI: " + way + " " + (int) distanceTo(player) + " blocks"), true);
        }
    }

    private class FleeGoal extends Goal {
        private PlayerEntity threat;

        FleeGoal() {
            setControls(EnumSet.of(Control.MOVE, Control.LOOK));
        }

        @Override
        public boolean canStart() {
            threat = getEntityWorld().getClosestPlayer(AiPlayerEntity.this, 20);
            if (threat == null) return false;
            return panic > 0 || (hunted && squaredDistanceTo(threat) < 256);
        }

        @Override
        public boolean shouldRunEveryTick() {
            return true;
        }

        @Override
        public void tick() {
            if (getNavigation().isIdle() || age % 10 == 0) {
                Vec3d away = NoPenaltyTargeting.findFrom(AiPlayerEntity.this, 16, 7,
                        new Vec3d(threat.getX(), threat.getY(), threat.getZ()));
                if (away != null) getNavigation().startMovingTo(away.x, away.y, away.z, 1.35);
            }
            // إذا حاصرته يقاتل (ولا يقتلك)
            if (hunted && age % 20 == 0 && squaredDistanceTo(threat) < 6 && threat.getHealth() > 2
                    && getEntityWorld() instanceof ServerWorld world) {
                swingHand(Hand.MAIN_HAND);
                threat.damage(world, world.getDamageSources().mobAttack(AiPlayerEntity.this), 2.0f);
            }
        }
    }

    private class WorkGoal extends Goal {
        private final Set<BlockPos> unreachable = new HashSet<>();
        private BlockPos log, table, stair, mining;
        private Direction dir = Direction.NORTH;
        private int mineTime, walkTime, cooldown;

        WorkGoal() {
            setControls(EnumSet.of(Control.MOVE, Control.LOOK));
        }

        @Override
        public boolean canStart() {
            return plan.next() != SurvivalPlan.Step.DONE;
        }

        @Override
        public boolean shouldRunEveryTick() {
            return true;
        }

        @Override
        public void tick() {
            SurvivalPlan.Step step = plan.next();
            setCustomName(Text.literal("AI | " + step + " | W:" + plan.logs
                    + " P:" + plan.planks + " S:" + plan.cobble));
            setCustomNameVisible(true);

            if (cooldown > 0) {
                cooldown--;
                return;
            }

            switch (step) {
                case CHOP_WOOD -> chop();
                case MINE_STONE -> digDown();
                case PLACE_TABLE -> placeTable();
                case CRAFT_PLANKS, CRAFT_STICKS, CRAFT_TABLE -> craft(step);
                case CRAFT_WOOD_PICKAXE -> craftAtTable(step, Items.WOODEN_PICKAXE);
                case CRAFT_STONE_PICKAXE -> craftAtTable(step, Items.STONE_PICKAXE);
                case CRAFT_STONE_AXE -> craftAtTable(step, Items.STONE_AXE);
                case CRAFT_STONE_SWORD -> craftAtTable(step, Items.STONE_SWORD);
                default -> { }
            }
        }

        private void craft(SurvivalPlan.Step step) {
            plan.apply(step);
            swingHand(Hand.MAIN_HAND);
            cooldown = 20;
        }

        private void craftAtTable(SurvivalPlan.Step step, Item result) {
            if (table == null || !getEntityWorld().getBlockState(table).isOf(Blocks.CRAFTING_TABLE)) {
                plan.tablePlaced = false;
                return;
            }
            Vec3d center = Vec3d.ofCenter(table);
            if (squaredDistanceTo(center) > 16) {
                getNavigation().startMovingTo(center.x, center.y, center.z, 1.1);
                if (++walkTime > 200) {
                    walkTime = 0;
                    plan.tablePlaced = false;
                }
                return;
            }
            walkTime = 0;
            getNavigation().stop();
            craft(step);
            setStackInHand(Hand.MAIN_HAND, new ItemStack(result));
        }

        private void placeTable() {
            World world = getEntityWorld();
            for (Direction d : Direction.Type.HORIZONTAL) {
                for (int y = -1; y <= 1; y++) {
                    BlockPos pos = getBlockPos().offset(d).up(y);
                    BlockState state = world.getBlockState(pos);
                    if (state.isReplaceable() && state.getFluidState().isEmpty()
                            && !world.getBlockState(pos.down()).getCollisionShape(world, pos.down()).isEmpty()) {
                        world.setBlockState(pos, Blocks.CRAFTING_TABLE.getDefaultState());
                        table = pos.toImmutable();
                        craft(SurvivalPlan.Step.PLACE_TABLE);
                        return;
                    }
                }
            }
            wander();
        }

        private boolean isTreeLog(BlockPos pos) {
            if (!getEntityWorld().getBlockState(pos).isIn(BlockTags.LOGS)) return false;
            for (BlockPos near : BlockPos.iterate(pos.add(-2, 0, -2), pos.add(2, 7, 2))) {
                if (getEntityWorld().getBlockState(near).isIn(BlockTags.LEAVES)) return true;
            }
            return false;
        }

        private void chop() {
            if (log == null || !getEntityWorld().getBlockState(log).isIn(BlockTags.LOGS)) {
                walkTime = 0;
                log = BlockPos.findClosest(getBlockPos(), 16, 6,
                        pos -> !unreachable.contains(pos) && isTreeLog(pos))
                        .map(BlockPos::toImmutable).orElse(null);
                if (log == null) {
                    wander();
                    cooldown = 20;
                    return;
                }
            }
            Vec3d center = Vec3d.ofCenter(log);
            if (squaredDistanceTo(center) < 20) {
                getNavigation().stop();
                if (mine(log)) {
                    plan.logs++;
                    log = null;
                }
            } else {
                getNavigation().startMovingTo(center.x, center.y, center.z, 1.1);
                if (++walkTime > 200) {
                    unreachable.add(log);
                    log = null;
                }
            }
        }

        private void digDown() {
            if (stair == null) {
                stair = getBlockPos().offset(dir).down().toImmutable();
                walkTime = 0;
                if (!isSafe(stair)) {
                    turn();
                    return;
                }
            }
            for (BlockPos pos : new BlockPos[]{stair.up(2), stair.up(), stair}) {
                BlockState state = getEntityWorld().getBlockState(pos);
                if (!state.getCollisionShape(getEntityWorld(), pos).isEmpty()) {
                    getNavigation().stop();
                    boolean stone = state.isOf(Blocks.STONE) || state.isOf(Blocks.COBBLESTONE);
                    if (mine(pos) && stone) plan.cobble++;
                    return;
                }
            }
            Vec3d target = Vec3d.ofBottomCenter(stair);
            getMoveControl().moveTo(target.x, target.y, target.z, 1.0);
            if (getBlockPos().equals(stair)) stair = null;
            else if (++walkTime > 60) turn();
        }

        private boolean isSafe(BlockPos next) {
            World world = getEntityWorld();
            if (world.getBlockState(next.down()).getCollisionShape(world, next.down()).isEmpty()) return false;
            for (BlockPos pos : new BlockPos[]{next.down(), next, next.up(), next.up(2)}) {
                if (!world.getBlockState(pos).getFluidState().isEmpty()) return false;
                for (Direction d : Direction.values()) {
                    if (!world.getBlockState(pos.offset(d)).getFluidState().isEmpty()) return false;
                }
            }
            for (BlockPos pos : new BlockPos[]{next, next.up(), next.up(2)}) {
                BlockState s = world.getBlockState(pos);
                boolean natural = s.isIn(BlockTags.DIRT) || s.isIn(BlockTags.BASE_STONE_OVERWORLD)
                        || s.isOf(Blocks.SAND) || s.isOf(Blocks.GRAVEL) || s.isOf(Blocks.COBBLESTONE);
                if (!natural && !s.getCollisionShape(world, pos).isEmpty()) return false;
            }
            return true;
        }

        private void turn() {
            dir = dir.rotateYClockwise();
            stair = null;
            cooldown = 10;
        }

        private void wander() {
            if (!getNavigation().isIdle()) return;
            Vec3d spot = NoPenaltyTargeting.find(AiPlayerEntity.this, 12, 5);
            if (spot != null) getNavigation().startMovingTo(spot.x, spot.y, spot.z, 1.0);
        }

        private boolean mine(BlockPos pos) {
            if (!pos.equals(mining)) {
                mining = pos.toImmutable();
                mineTime = 0;
            }
            Vec3d c = Vec3d.ofCenter(pos);
            getLookControl().lookAt(c.x, c.y, c.z);
            if (++mineTime % 5 == 0) swingHand(Hand.MAIN_HAND);
            if (mineTime < 30) return false;
            getEntityWorld().breakBlock(pos, false, AiPlayerEntity.this);
            mining = null;
            return true;
        }
    }

    private class FollowGoal extends Goal {
        private PlayerEntity target;

        FollowGoal() {
            setControls(EnumSet.of(Control.MOVE, Control.LOOK));
        }

        @Override
        public boolean canStart() {
            target = getEntityWorld().getClosestPlayer(AiPlayerEntity.this, 48);
            return !hunted && target != null && squaredDistanceTo(target) > 16;
        }

        @Override
        public boolean shouldContinue() {
            return !hunted && target != null && target.isAlive() && squaredDistanceTo(target) > 9;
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
