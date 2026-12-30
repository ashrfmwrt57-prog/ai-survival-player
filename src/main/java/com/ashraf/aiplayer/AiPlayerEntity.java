package com.ashraf.aiplayer;

import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ai.NoPenaltyTargeting;
import net.minecraft.entity.ai.goal.Goal;
import net.minecraft.entity.ai.goal.SwimGoal;
import net.minecraft.entity.ai.pathing.Path;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.PathAwareEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.storage.ReadView;
import net.minecraft.storage.WriteView;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.LightType;
import net.minecraft.world.World;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class AiPlayerEntity extends PathAwareEntity {
    private final SurvivalPlan plan = new SurvivalPlan();
    private static boolean hunted; // وضع المطاردة
    private int panic;
    private boolean recovering, retreating;
    private HostileEntity danger;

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

    public SurvivalPlan plan() {
        return plan;
    }

    public boolean isRetreating() {
        return retreating;
    }

    @Override
    protected void writeCustomData(WriteView view) {
        super.writeCustomData(view);
        plan.save(view);
    }

    @Override
    protected void readCustomData(ReadView view) {
        super.readCustomData(view);
        plan.load(view);
    }

    @Override
    protected void initGoals() {
        goalSelector.add(0, new SwimGoal(this));
        goalSelector.add(1, new RetreatGoal());
        goalSelector.add(2, new HuntPlayerGoal(this));
        goalSelector.add(2, new FleeGoal());
        goalSelector.add(3, new WorkGoal());
        goalSelector.add(4, new FollowGoal());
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
        if (getEntityWorld().isClient() || age % 10 != 0) return;
        checkDanger();
        if (!hunted) return;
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

    // يهرب عند 8 نقاط صحة ولا يعود قبل 16
    private void checkDanger() {
        List<HostileEntity> mobs = getEntityWorld().getEntitiesByClass(HostileEntity.class,
                getBoundingBox().expand(12),
                m -> m.isAlive() && m.getType() != EntityType.ENDERMAN && canSee(m));
        danger = null;
        int close = 0;
        boolean creeper = false;
        for (HostileEntity mob : mobs) {
            if (danger == null || squaredDistanceTo(mob) < squaredDistanceTo(danger)) danger = mob;
            if (squaredDistanceTo(mob) < 64) {
                close++;
                if (mob.getType() == EntityType.CREEPER) creeper = true;
            }
        }
        boolean burning = isInLava() || isOnFire();
        if (getHealth() <= 8 || burning) recovering = true;
        else if (getHealth() >= 16) recovering = false;
        retreating = recovering || creeper || close >= 3;
    }

    private class RetreatGoal extends Goal {
        RetreatGoal() {
            setControls(EnumSet.of(Control.MOVE, Control.LOOK));
        }

        @Override
        public boolean canStart() {
            return retreating;
        }

        @Override
        public boolean shouldRunEveryTick() {
            return true;
        }

        @Override
        public void start() {
            getNavigation().stop();
        }

        @Override
        public void tick() {
            if (age % 10 != 0 && !getNavigation().isIdle()) return;
            Vec3d spot = null;
            if (danger != null) {
                spot = NoPenaltyTargeting.findFrom(AiPlayerEntity.this, 16, 7,
                        new Vec3d(danger.getX(), danger.getY(), danger.getZ()));
            } else if (isInLava() || isOnFire()) {
                spot = NoPenaltyTargeting.find(AiPlayerEntity.this, 10, 5);
            }
            if (spot != null) getNavigation().startMovingTo(spot.x, spot.y, spot.z, 1.35);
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
        private BlockPos log, stair, mining, ore, cave, surface;
        private Direction dir = Direction.NORTH;
        private int mineTime, walkTime, cooldown, caveTime, searchWait;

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
                    + " P:" + plan.planks + " S:" + plan.cobble + " C:" + plan.coal
                    + " Fe:" + plan.rawIron + "/" + plan.ingots));
            setCustomNameVisible(true);

            if (cooldown > 0) {
                cooldown--;
                return;
            }

            switch (step) {
                case CHOP_WOOD -> chop();
                case MINE_STONE -> digDown();
                case PLACE_TABLE -> placeTable();
                case CRAFT_PLANKS, CRAFT_STICKS, CRAFT_TABLE, CRAFT_TORCHES -> craft(step);
                case CRAFT_WOOD_PICKAXE -> craftAtTable(step, Items.WOODEN_PICKAXE);
                case CRAFT_STONE_PICKAXE -> craftAtTable(step, Items.STONE_PICKAXE);
                case CRAFT_STONE_AXE -> craftAtTable(step, Items.STONE_AXE);
                case CRAFT_STONE_SWORD -> craftAtTable(step, Items.STONE_SWORD);
                case MINE_IRON -> mineIron();
                case PLACE_FURNACE -> placeFurnace();
                case SMELT_IRON -> smelt();
                case CRAFT_IRON -> craftIron();
                default -> { }
            }
        }

        private void craft(SurvivalPlan.Step step) {
            plan.apply(step);
            swingHand(Hand.MAIN_HAND);
            cooldown = 20;
        }

        private boolean nearTable() {
            BlockPos table = plan.tableAt;
            if (table == null || !getEntityWorld().getBlockState(table).isOf(Blocks.CRAFTING_TABLE)) {
                plan.tablePlaced = false;
                return false;
            }
            Vec3d center = Vec3d.ofCenter(table);
            if (squaredDistanceTo(center) > 16) {
                // بعيدة ومعه طاولة احتياطية: يضعها هنا
                if (plan.table > 0 && squaredDistanceTo(center) > 144) {
                    plan.tablePlaced = false;
                    return false;
                }
                getNavigation().startMovingTo(center.x, center.y, center.z, 1.1);
                if (++walkTime > 200) {
                    walkTime = 0;
                    plan.tablePlaced = false;
                }
                return false;
            }
            walkTime = 0;
            getNavigation().stop();
            return true;
        }

        private void craftAtTable(SurvivalPlan.Step step, Item result) {
            if (!nearTable()) return;
            craft(step);
            hold(result);
        }

        private void craftIron() {
            if (!nearTable()) return;
            SurvivalPlan.Iron item = plan.nextIron();
            craft(SurvivalPlan.Step.CRAFT_IRON);
            switch (item) {
                case PICKAXE -> hold(Items.IRON_PICKAXE);
                case SWORD -> hold(Items.IRON_SWORD);
                case AXE -> hold(Items.IRON_AXE);
                case SHOVEL -> hold(Items.IRON_SHOVEL);
                case HELMET -> equipStack(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
                case CHESTPLATE -> equipStack(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                case LEGGINGS -> equipStack(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
                case BOOTS -> equipStack(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
            }
        }

        private void hold(Item item) {
            if (!getMainHandStack().isOf(item)) setStackInHand(Hand.MAIN_HAND, new ItemStack(item));
        }

        private BlockPos freeSpot() {
            World world = getEntityWorld();
            for (Direction d : Direction.Type.HORIZONTAL) {
                for (int y = -1; y <= 1; y++) {
                    BlockPos pos = getBlockPos().offset(d).up(y);
                    BlockState state = world.getBlockState(pos);
                    if (state.isReplaceable() && state.getFluidState().isEmpty()
                            && !world.getBlockState(pos.down()).getCollisionShape(world, pos.down()).isEmpty()) {
                        return pos.toImmutable();
                    }
                }
            }
            return null;
        }

        private void placeTable() {
            BlockPos pos = freeSpot();
            if (pos == null) {
                digDown(); // داخل نفق ضيق: يوسع المكان
                return;
            }
            getEntityWorld().setBlockState(pos, Blocks.CRAFTING_TABLE.getDefaultState());
            plan.tableAt = pos;
            craft(SurvivalPlan.Step.PLACE_TABLE);
        }

        private void placeFurnace() {
            BlockPos pos = freeSpot();
            if (pos == null) {
                digDown();
                return;
            }
            getEntityWorld().setBlockState(pos, Blocks.FURNACE.getDefaultState());
            plan.furnaceAt = pos;
            craft(SurvivalPlan.Step.PLACE_FURNACE);
        }

        private void smelt() {
            BlockPos furnace = plan.furnaceAt;
            if (furnace == null || !getEntityWorld().getBlockState(furnace).isOf(Blocks.FURNACE)
                    || squaredDistanceTo(Vec3d.ofCenter(furnace)) > 25) {
                plan.furnacePlaced = false;
                return;
            }
            getNavigation().stop();
            Vec3d c = Vec3d.ofCenter(furnace);
            getLookControl().lookAt(c.x, c.y, c.z);
            craft(SurvivalPlan.Step.SMELT_IRON);
            cooldown = 200; // 10 ثوان لكل سبيكة مثل اللعبة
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
                    // تحت الأرض: يرجع للسطح أولاً
                    if (surface != null && getY() < surface.getY() - 3) {
                        getNavigation().startMovingTo(surface.getX(), surface.getY(), surface.getZ(), 1.1);
                    } else {
                        wander();
                    }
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

        // خام ظاهر فقط (بدون رؤية عبر الجدران) وبعيد عن السوائل
        private boolean isOre(BlockPos pos) {
            World world = getEntityWorld();
            BlockState state = world.getBlockState(pos);
            boolean wanted = state.isIn(BlockTags.IRON_ORES)
                    || (state.isIn(BlockTags.COAL_ORES) && plan.coal < 10);
            if (!wanted || unreachable.contains(pos)) return false;
            boolean exposed = false;
            for (Direction d : Direction.values()) {
                BlockState near = world.getBlockState(pos.offset(d));
                if (!near.getFluidState().isEmpty()) return false;
                if (near.isAir()) exposed = true;
       package com.ashraf.aiplayer;

import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ai.NoPenaltyTargeting;
import net.minecraft.entity.ai.goal.Goal;
import net.minecraft.entity.ai.goal.SwimGoal;
import net.minecraft.entity.ai.pathing.Path;
import net.minecraft.entity.attribute.DefaultAttributeContainer;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.mob.PathAwareEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.storage.ReadView;
import net.minecraft.storage.WriteView;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.LightType;
import net.minecraft.world.World;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class AiPlayerEntity extends PathAwareEntity {
    private final SurvivalPlan plan = new SurvivalPlan();
    private static boolean hunted; // وضع المطاردة
    private int panic;
    private boolean recovering, retreating;
    private HostileEntity danger;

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

    public SurvivalPlan plan() {
        return plan;
    }

    public boolean isRetreating() {
        return retreating;
    }

    @Override
    protected void writeCustomData(WriteView view) {
        super.writeCustomData(view);
        plan.save(view);
    }

    @Override
    protected void readCustomData(ReadView view) {
        super.readCustomData(view);
        plan.load(view);
    }

    @Override
    protected void initGoals() {
        goalSelector.add(0, new SwimGoal(this));
        goalSelector.add(1, new RetreatGoal());
        goalSelector.add(2, new FleeGoal());
        goalSelector.add(3, new WorkGoal());
        goalSelector.add(4, new FollowGoal());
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
        if (getEntityWorld().isClient() || age % 10 != 0) return;
        checkDanger();
        if (!hunted) return;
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

    // يهرب عند 8 نقاط صحة ولا يعود قبل 16
    private void checkDanger() {
        List<HostileEntity> mobs = getEntityWorld().getEntitiesByClass(HostileEntity.class,
                getBoundingBox().expand(12),
                m -> m.isAlive() && m.getType() != EntityType.ENDERMAN && canSee(m));
        danger = null;
        int close = 0;
        boolean creeper = false;
        for (HostileEntity mob : mobs) {
            if (danger == null || squaredDistanceTo(mob) < squaredDistanceTo(danger)) danger = mob;
            if (squaredDistanceTo(mob) < 64) {
                close++;
                if (mob.getType() == EntityType.CREEPER) creeper = true;
            }
        }
        boolean burning = isInLava() || isOnFire();
        if (getHealth() <= 8 || burning) recovering = true;
        else if (getHealth() >= 16) recovering = false;
        retreating = recovering || creeper || close >= 3;
    }

    private class RetreatGoal extends Goal {
        RetreatGoal() {
            setControls(EnumSet.of(Control.MOVE, Control.LOOK));
        }

        @Override
        public boolean canStart() {
            return retreating;
        }

        @Override
        public boolean shouldRunEveryTick() {
            return true;
        }

        @Override
        public void start() {
            getNavigation().stop();
        }

        @Override
        public void tick() {
            if (age % 10 != 0 && !getNavigation().isIdle()) return;
            Vec3d spot = null;
            if (danger != null) {
                spot = NoPenaltyTargeting.findFrom(AiPlayerEntity.this, 16, 7,
                        new Vec3d(danger.getX(), danger.getY(), danger.getZ()));
            } else if (isInLava() || isOnFire()) {
                spot = NoPenaltyTargeting.find(AiPlayerEntity.this, 10, 5);
            }
            if (spot != null) getNavigation().startMovingTo(spot.x, spot.y, spot.z, 1.35);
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
        private BlockPos log, stair, mining, ore, cave, surface;
        private Direction dir = Direction.NORTH;
        private int mineTime, walkTime, cooldown, caveTime, searchWait;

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
                    + " P:" + plan.planks + " S:" + plan.cobble + " C:" + plan.coal
                    + " Fe:" + plan.rawIron + "/" + plan.ingots));
            setCustomNameVisible(true);

            if (cooldown > 0) {
                cooldown--;
                return;
            }

            switch (step) {
                case CHOP_WOOD -> chop();
                case MINE_STONE -> digDown();
                case PLACE_TABLE -> placeTable();
                case CRAFT_PLANKS, CRAFT_STICKS, CRAFT_TABLE, CRAFT_TORCHES -> craft(step);
                case CRAFT_WOOD_PICKAXE -> craftAtTable(step, Items.WOODEN_PICKAXE);
                case CRAFT_STONE_PICKAXE -> craftAtTable(step, Items.STONE_PICKAXE);
                case CRAFT_STONE_AXE -> craftAtTable(step, Items.STONE_AXE);
                case CRAFT_STONE_SWORD -> craftAtTable(step, Items.STONE_SWORD);
                case MINE_IRON -> mineIron();
                case PLACE_FURNACE -> placeFurnace();
                case SMELT_IRON -> smelt();
                case CRAFT_IRON -> craftIron();
                default -> { }
            }
        }

        private void craft(SurvivalPlan.Step step) {
            plan.apply(step);
            swingHand(Hand.MAIN_HAND);
            cooldown = 20;
        }

        private boolean nearTable() {
            BlockPos table = plan.tableAt;
            if (table == null || !getEntityWorld().getBlockState(table).isOf(Blocks.CRAFTING_TABLE)) {
                plan.tablePlaced = false;
                return false;
            }
            Vec3d center = Vec3d.ofCenter(table);
            if (squaredDistanceTo(center) > 16) {
                // بعيدة ومعه طاولة احتياطية: يضعها هنا
                if (plan.table > 0 && squaredDistanceTo(center) > 144) {
                    plan.tablePlaced = false;
                    return false;
                }
                getNavigation().startMovingTo(center.x, center.y, center.z, 1.1);
                if (++walkTime > 200) {
                    walkTime = 0;
                    plan.tablePlaced = false;
                }
                return false;
            }
            walkTime = 0;
            getNavigation().stop();
            return true;
        }

        private void craftAtTable(SurvivalPlan.Step step, Item result) {
            if (!nearTable()) return;
            craft(step);
            hold(result);
        }

        private void craftIron() {
            if (!nearTable()) return;
            SurvivalPlan.Iron item = plan.nextIron();
            craft(SurvivalPlan.Step.CRAFT_IRON);
            switch (item) {
                case PICKAXE -> hold(Items.IRON_PICKAXE);
                case SWORD -> hold(Items.IRON_SWORD);
                case AXE -> hold(Items.IRON_AXE);
                case SHOVEL -> hold(Items.IRON_SHOVEL);
                case HELMET -> equipStack(EquipmentSlot.HEAD, new ItemStack(Items.IRON_HELMET));
                case CHESTPLATE -> equipStack(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
                case LEGGINGS -> equipStack(EquipmentSlot.LEGS, new ItemStack(Items.IRON_LEGGINGS));
                case BOOTS -> equipStack(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
            }
        }

        private void hold(Item item) {
            if (!getMainHandStack().isOf(item)) setStackInHand(Hand.MAIN_HAND, new ItemStack(item));
        }

        private BlockPos freeSpot() {
            World world = getEntityWorld();
            for (Direction d : Direction.Type.HORIZONTAL) {
                for (int y = -1; y <= 1; y++) {
                    BlockPos pos = getBlockPos().offset(d).up(y);
                    BlockState state = world.getBlockState(pos);
                    if (state.isReplaceable() && state.getFluidState().isEmpty()
                            && !world.getBlockState(pos.down()).getCollisionShape(world, pos.down()).isEmpty()) {
                        return pos.toImmutable();
                    }
                }
            }
            return null;
        }

        private void placeTable() {
            BlockPos pos = freeSpot();
            if (pos == null) {
                digDown(); // داخل نفق ضيق: يوسع المكان
                return;
            }
            getEntityWorld().setBlockState(pos, Blocks.CRAFTING_TABLE.getDefaultState());
            plan.tableAt = pos;
            craft(SurvivalPlan.Step.PLACE_TABLE);
        }

        private void placeFurnace() {
            BlockPos pos = freeSpot();
            if (pos == null) {
                digDown();
                return;
            }
            getEntityWorld().setBlockState(pos, Blocks.FURNACE.getDefaultState());
            plan.furnaceAt = pos;
            craft(SurvivalPlan.Step.PLACE_FURNACE);
        }

        private void smelt() {
            BlockPos furnace = plan.furnaceAt;
            if (furnace == null || !getEntityWorld().getBlockState(furnace).isOf(Blocks.FURNACE)
                    || squaredDistanceTo(Vec3d.ofCenter(furnace)) > 25) {
                plan.furnacePlaced = false;
                return;
            }
            getNavigation().stop();
            Vec3d c = Vec3d.ofCenter(furnace);
            getLookControl().lookAt(c.x, c.y, c.z);
            craft(SurvivalPlan.Step.SMELT_IRON);
            cooldown = 200; // 10 ثوان لكل سبيكة مثل اللعبة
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
                    // تحت الأرض: يرجع للسطح أولاً
                    if (surface != null && getY() < surface.getY() - 3) {
                        getNavigation().startMovingTo(surface.getX(), surface.getY(), surface.getZ(), 1.1);
                    } else {
                        wander();
                    }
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

        // خام ظاهر فقط (بدون رؤية عبر الجدران) وبعيد عن السوائل
        private boolean isOre(BlockPos pos) {
            World world = getEntityWorld();
            BlockState state = world.getBlockState(pos);
            boolean wanted = state.isIn(BlockTags.IRON_ORES)
                    || (state.isIn(BlockTags.COAL_ORES) && plan.coal < 10);
            if (!wanted || unreachable.contains(pos)) return false;
            boolean exposed = false;
            for (Direction d : Direction.values()) {
                BlockState near = world.getBlockState(pos.offset(d));
                if (!near.getFluidState().isEmpty()) return false;
                if (near.isAir()) exposed = true;
            }
            return exposed;
        }

        private boolean isCave(BlockPos pos) {
            World world = getEntityWorld();
            return pos.getY() < getBlockY() - 3 && !unreachable.contains(pos)
                    && world.getBlockState(pos).isAir() && world.getBlockState(pos.up()).isAir()
                    && world.getLightLevel(LightType.SKY, pos) == 0
                    && !world.getBlockState(pos.down()).getCollisionShape(world, pos.down()).isEmpty();
        }

        private void mineIron() {
            placeTorch();
            if (ore != null && !isOre(ore)) ore = null;
            if (ore == null && --searchWait <= 0) {
                searchWait = 40;
                walkTime = 0;
                ore = BlockPos.findClosest(getBlockPos(), 10, 6, this::isOre)
                        .map(BlockPos::toImmutable).orElse(null);
                // لا خام ظاهر: يبحث عن كهف
                if (ore == null && cave == null) findCave();
            }
            if (ore != null) {
                Vec3d c = Vec3d.ofCenter(ore);
                if (squaredDistanceTo(c) < 20) {
                    getNavigation().stop();
                    mineAndCollect(ore);
                } else {
                    getNavigation().startMovingTo(c.x, c.y, c.z, 1.0);
                    if (++walkTime > 200) {
                        unreachable.add(ore);
                        ore = null;
                    }
                }
                return;
            }
            if (cave != null) {
                getNavigation().startMovingTo(cave.getX() + 0.5, cave.getY(), cave.getZ() + 0.5, 0.8);
                if (getBlockPos().isWithinDistance(cave, 2) || ++caveTime > 300) {
                    unreachable.add(cave);
                    cave = null;
                }
                return;
            }
            digDown(); // لا كهف: يحفر منطقة تعدين
        }

        private void findCave() {
            BlockPos found = BlockPos.findClosest(getBlockPos(), 16, 12, this::isCave)
                    .map(BlockPos::toImmutable).orElse(null);
            if (found == null) return;
            Path path = getNavigation().findPathTo(found, 1);
            if (path == null || !path.reachesTarget()) {
                unreachable.add(found);
                return;
            }
            if (surface == null) surface = getBlockPos().toImmutable();
            cave = found;
            caveTime = 0;
        }

        private void placeTorch() {
            World world = getEntityWorld();
            BlockPos pos = getBlockPos();
            if (plan.torches > 0 && world.getBlockState(pos).isAir()
                    && world.getLightLevel(LightType.BLOCK, pos) < 5
                    && world.getLightLevel(LightType.SKY, pos) < 8
                    && Blocks.TORCH.getDefaultState().canPlaceAt(world, pos)) {
                world.setBlockState(pos, Blocks.TORCH.getDefaultState());
                plan.torches--;
            }
        }

        private void digDown() {
            if (surface == null) surface = getBlockPos().toImmutable();
            if (stair == null) {
                // ينزل بدرج حتى مستوى 16 ثم يحفر نفقاً مستقيماً
                BlockPos ahead = getBlockPos().offset(dir);
                stair = (getBlockY() > 16 ? ahead.down() : ahead).toImmutable();
                walkTime = 0;
      
