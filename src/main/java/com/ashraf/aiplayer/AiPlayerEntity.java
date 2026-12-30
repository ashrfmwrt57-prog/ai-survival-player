package com.ashraf.aiplayer;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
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
    private final InventorySystem inventory = new InventorySystem();
    private LootGoal lootGoal;
    private BlockPos surfacePos; // آخر مكان قبل النزول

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

        // إذا قتلك يروح يأخذ أغراضك
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayerEntity
                    && source.getAttacker() instanceof AiPlayerEntity ai
                    && ai.lootGoal != null) {
                ai.lootGoal.goTo(entity.getBlockPos().toImmutable());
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

    public InventorySystem inventory() {
        return inventory;
    }

    public static boolean isHunted() {
        return hunted;
    }

    public BlockPos lootSpot() {
        return lootGoal == null ? null : lootGoal.spot();
    }

    public BlockPos surface() {
        return surfacePos;
    }

    // يسقط أغراض الحقيبة إذا مات حتى لا تضيع
    @Override
    public void onDeath(DamageSource source) {
        if (getEntityWorld() instanceof ServerWorld world && !isRemoved()) {
            inventory.dropAll(this, world);
            dropPlanItems(world);
        }
        super.onDeath(source);
    }

    // المواد والأدوات التي جمعها وصنعها
    private void dropPlanItems(ServerWorld world) {
        // يفرغ المعدات أولاً حتى لا تتكرر
        for (EquipmentSlot slot : EquipmentSlot.values()) equipStack(slot, ItemStack.EMPTY);
        dropMany(world, Items.OAK_LOG, plan.logs);
        dropMany(world, Items.OAK_PLANKS, plan.planks);
        dropMany(world, Items.STICK, plan.sticks);
        dropMany(world, Items.COBBLESTONE, plan.cobble);
        dropMany(world, Items.CRAFTING_TABLE, plan.table);
        dropMany(world, Items.COAL, plan.coal);
        dropMany(world, Items.RAW_IRON, plan.rawIron);
        dropMany(world, Items.IRON_INGOT, plan.ingots);
        dropMany(world, Items.TORCH, plan.torches);
        if (plan.woodPick) dropMany(world, Items.WOODEN_PICKAXE, 1);
        if (plan.stonePick) dropMany(world, Items.STONE_PICKAXE, 1);
        if (plan.stoneAxe) dropMany(world, Items.STONE_AXE, 1);
        if (plan.stoneSword) dropMany(world, Items.STONE_SWORD, 1);
        // بنفس ترتيب SurvivalPlan.Iron
        Item[] iron = {Items.IRON_PICKAXE, Items.IRON_SWORD, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS,
                Items.IRON_HELMET, Items.IRON_BOOTS, Items.IRON_AXE, Items.IRON_SHOVEL};
        for (int i = 0; i < plan.ironMade && i < iron.length; i++) dropMany(world, iron[i], 1);
    }

    private void dropMany(ServerWorld world, Item item, int count) {
        while (count > 0) {
            ItemStack stack = new ItemStack(item);
            int n = Math.min(count, stack.getMaxCount());
            stack.setCount(n);
            dropStack(world, stack);
            count -= n;
        }
    }

    public boolean isRetreating() {
        return retreating;
    }

    @Override
    protected void writeCustomData(WriteView view) {
        super.writeCustomData(view);
        plan.save(view);
        inventory.save(view);
    }

    @Override
    protected void readCustomData(ReadView view) {
        super.readCustomData(view);
        plan.load(view);
        inventory.load(view);
    }

    @Override
    protected void initGoals() {
        goalSelector.add(0, new SwimGoal(this));
        goalSelector.add(1, new RetreatGoal());
        goalSelector.add(2, new HuntPlayerGoal(this));
        goalSelector.add(2, new FleeGoal());
        lootGoal = new LootGoal(this);
        goalSelector.add(3, new EscapeHoleGoal(this));
        goalSelector.add(4, lootGoal);
        goalSelector.add(5, new WorkGoal());
        goalSelector.add(6, new CaveExploreGoal(this));
        goalSelector.add(7, new FollowGoal());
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
        if (age % 5 == 0 && isAlive() && getEntityWorld() instanceof ServerWorld serverWorld) {
            inventory.pickUpNearby(this, serverWorld);
        }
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
        private final java.util.ArrayDeque<BlockPos> trail = new java.util.ArrayDeque<>();
        private int steps;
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
                    || (state.isIn(BlockTags.COAL_ORES) && plan.coal < 10)
                    || (plan.ironMade > 0 && CaveExploreGoal.isExtraOre(state));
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
            // داخل الكهف يكمل الاستكشاف على نفس المستوى
            boolean inside = world.getLightLevel(LightType.SKY, getBlockPos()) == 0
                    && !pos.isWithinDistance(getBlockPos(), 5);
            return (pos.getY() < getBlockY() - 3 || inside) && !unreachable.contains(pos)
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
            BlockPos found = BlockPos.findClosest(getBlockPos(), 28, 20, this::isCave)
                    .map(BlockPos::toImmutable).orElse(null);
            if (found == null) return;
            Path path = getNavigation().findPathTo(found, 1);
            if (path == null || !path.reachesTarget()) {
                unreachable.add(found);
                return;
            }
            if (surface == null) surface = surfacePos = getBlockPos().toImmutable();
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
            if (surface == null) surface = surfacePos = getBlockPos().toImmutable();
            if (stair == null) {
                // ينزل بدرج حتى مستوى 16 ثم يحفر نفقاً مستقيماً
                BlockPos ahead = getBlockPos().offset(dir);
                stair = (getBlockY() > 16 ? ahead.down() : ahead).toImmutable();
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
                    mineAndCollect(pos);
                    return;
                }
            }
            Vec3d target = Vec3d.ofBottomCenter(stair);
            getMoveControl().moveTo(target.x, target.y, target.z, 1.0);
            if (getBlockPos().equals(stair)) {
                sealBehind(stair);
                stair = null;
            } else if (++walkTime > 60) turn();
        }

        // كل خطوتين يسد الممر خلفه ببلوكتين
        private void sealBehind(BlockPos now) {
            if (!trail.isEmpty() && !trail.peekLast().isWithinDistance(now, 3)) trail.clear();
            trail.addLast(now);
            if (trail.size() > 3) trail.removeFirst();
            if (++steps % 2 != 0 || trail.size() < 3 || plan.cobble < 2) return;
            BlockPos back = trail.peekFirst();
            for (BlockPos pos : new BlockPos[]{back, back.up()}) {
                if (getEntityWorld().getBlockState(pos).isReplaceable()) {
                    getEntityWorld().setBlockState(pos, Blocks.COBBLESTONE.getDefaultState());
                    plan.cobble--;
                }
            }
        }

        private void mineAndCollect(BlockPos pos) {
            BlockState state = getEntityWorld().getBlockState(pos);
            if (plan.ironMade > 0) hold(Items.IRON_PICKAXE);
            else if (plan.stonePick) hold(Items.STONE_PICKAXE);
            else if (plan.woodPick) hold(Items.WOODEN_PICKAXE);
            if (!mine(pos)) return;
            if (state.isOf(Blocks.STONE) || state.isOf(Blocks.COBBLESTONE)
                    || state.isOf(Blocks.DEEPSLATE) || state.isOf(Blocks.COBBLED_DEEPSLATE)) plan.cobble++;
            // الخشبي لا يستخرج الحديد
            else if (state.isIn(BlockTags.IRON_ORES) && plan.stonePick) plan.rawIron++;
            else if (state.isIn(BlockTags.COAL_ORES) && plan.woodPick) plan.coal++;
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
                        || s.isOf(Blocks.SAND) || s.isOf(Blocks.GRAVEL) || s.isOf(Blocks.COBBLESTONE)
                        || s.isIn(BlockTags.IRON_ORES) || s.isIn(BlockTags.COAL_ORES);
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
            getEntityWorld().setBlockBreakingInfo(getId(), pos, Math.min(9, mineTime / 3));
            if (mineTime < 30) return false;
            getEntityWorld().setBlockBreakingInfo(getId(), pos, -1);
            // الخامات الإضافية تسقط أغراضاً لتُلتقط
            boolean drop = CaveExploreGoal.isExtraOre(getEntityWorld().getBlockState(pos));
            getEntityWorld().breakBlock(pos, drop, AiPlayerEntity.this);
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
