package com.autoprinter;

import net.minecraft.block.AbstractRedstoneGateBlock;
import net.minecraft.block.AnvilBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.ButtonBlock;
import net.minecraft.block.CraftingTableBlock;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.EndRodBlock;
import net.minecraft.block.FenceGateBlock;
import net.minecraft.block.LadderBlock;
import net.minecraft.block.LeverBlock;
import net.minecraft.block.LightningRodBlock;
import net.minecraft.block.NoteBlock;
import net.minecraft.block.ObserverBlock;
import net.minecraft.block.ShulkerBoxBlock;
import net.minecraft.block.StairsBlock;
import net.minecraft.block.TrapdoorBlock;
import net.minecraft.block.TripwireHookBlock;
import net.minecraft.block.WallMountedBlock;
import net.minecraft.block.WallTorchBlock;
import net.minecraft.block.enums.BlockFace;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.block.enums.SlabType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.state.property.Properties;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class PrinterEngine {
    public static double REACH = 4.2;
    public static int BLOCKS_PER_TICK = 1;
    public static int TICK_DELAY = 2;
    public static boolean EASY_PLACE = true;        // BẬT = Easy Place (giữ nút đặt), TẮT = Auto Printer
    public static boolean FORCE_ORIENTATION = true; // BẬT = Tự xoay ngầm đặt đúng hướng mọi block
    public static boolean SEND_ROTATION = true;
    public static boolean ALLOW_AIR_PLACE = false;
    public static boolean SHOW_VISUALS = true;

    private static boolean enabled = false;
    private static int delayCounter = 0;
    private static SchematicData currentSchematic = null;
    private static BlockPos origin = null;

    private static BlockPos queuedEasyPos = null;
    private static PlacePlan queuedEasyPlan = null;

    private static BlockPos pendingPos = null;
    private static BlockHitResult pendingHit = null;
    private static float silentYaw = 0.0f;
    private static float silentPitch = 0.0f;

    private static BlockPos easyPlacePreviewPos = null;
    private static boolean easyPlacePreviewReady = false;

    private enum ItemStatus {
        READY,
        REFILLED,
        MISSING
    }

    private record PlacePlan(BlockHitResult hit, float yaw, float pitch) {}

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
        if (!value) {
            clearPending();
            easyPlacePreviewPos = null;
            easyPlacePreviewReady = false;
        }
    }

    public static SchematicData getCurrentSchematic() {
        return currentSchematic;
    }

    public static BlockPos getOrigin() {
        return origin;
    }

    public static void setOrigin(BlockPos pos) {
        origin = pos;
        clearPending();
    }

    public static float getSilentYaw() {
        return silentYaw;
    }

    public static float getSilentPitch() {
        return silentPitch;
    }

    public static BlockPos getEasyPlacePreviewPos() {
        return easyPlacePreviewPos;
    }

    public static boolean isEasyPlacePreviewReady() {
        return easyPlacePreviewReady;
    }

    public static boolean loadSchematic(MinecraftClient client, Path file) {
        try {
            currentSchematic = LitematicReader.load(file);
            clearPending();
            if (origin == null && client.player != null) {
                origin = client.player.getBlockPos();
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void clearPending() {
        queuedEasyPos = null;
        queuedEasyPlan = null;
        pendingPos = null;
        pendingHit = null;
    }

    public static boolean onEasyPlaceUse(MinecraftClient client) {
        if (!enabled || !EASY_PLACE || currentSchematic == null || origin == null) {
            return false;
        }
        if (client.player == null || client.world == null || client.interactionManager == null) {
            return false;
        }
        if (client.currentScreen != null) {
            return false;
        }

        ClientPlayerEntity player = client.player;
        World world = client.world;

        BlockPos target = findAimedSchematicPos(world, player);
        if (target == null) {
            return false;
        }

        if (pendingPos != null || queuedEasyPos != null || delayCounter > 0) {
            return true;
        }

        BlockState expected = currentSchematic.getBlockStateAt(target.subtract(origin));
        if (expected == null) {
            return false;
        }

        String blockName = expected.getBlock().getName().getString();
        boolean standingStill = isStandingStill(player);
        if (!hasUsableItem(player, expected.getBlock().asItem(), standingStill)) {
            if (hasUsableItem(player, expected.getBlock().asItem(), true)) {
                player.sendMessage(Text.literal("§e[EasyPlace] Dừng 1 nhịp để rút: §f" + blockName), true);
            } else {
                player.sendMessage(Text.literal("§c[EasyPlace] Thiếu block: §f" + blockName), true);
            }
            return true;
        }

        PlacePlan plan = findPlacePlan(client, world, player, target, expected);
        if (plan == null) {
            player.sendMessage(Text.literal("§e[EasyPlace] Cần có block tựa hoặc đổi góc để đặt: §f" + blockName), true);
            return true;
        }

        if (SEND_ROTATION) {
            queuedEasyPos = target;
            queuedEasyPlan = plan;
            return true;
        }

        ItemStatus status = prepareHotbarItem(client, player, expected.getBlock().asItem());
        if (status == ItemStatus.REFILLED) {
            delayCounter = Math.max(2, TICK_DELAY);
            return true;
        }
        if (status == ItemStatus.READY) {
            if (executeInteractBlock(client, world, player, plan.hit(), player.getYaw(), player.getPitch(), false)) {
                delayCounter = TICK_DELAY;
            }
        }
        return true;
    }

    public static boolean onBeforeSendMovement(ClientPlayerEntity player) {
        if (!enabled || !SEND_ROTATION || currentSchematic == null || origin == null) {
            return false;
        }
        if (pendingPos != null) {
            return false;
        }

        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null || client.interactionManager == null || client.currentScreen != null) {
            return false;
        }

        if (EASY_PLACE) {
            if (queuedEasyPos != null && queuedEasyPlan != null) {
                pendingPos = queuedEasyPos;
                pendingHit = queuedEasyPlan.hit();
                silentYaw = queuedEasyPlan.yaw();
                silentPitch = queuedEasyPlan.pitch();
                queuedEasyPos = null;
                queuedEasyPlan = null;
                return true;
            }
            return false;
        }

        if (delayCounter > 0) {
            return false;
        }

        World world = client.world;
        List<BlockPos> candidates = scanCandidates(world, player);
        for (BlockPos pos : candidates) {
            BlockState expected = currentSchematic.getBlockStateAt(pos.subtract(origin));
            if (expected == null) continue;

            PlacePlan plan = findPlacePlan(client, world, player, pos, expected);
            if (plan == null) continue;

            pendingPos = pos;
            pendingHit = plan.hit();
            silentYaw = plan.yaw();
            silentPitch = plan.pitch();
            return true;
        }
        return false;
    }

    public static void onStartTick(MinecraftClient client) {
        if (!enabled || currentSchematic == null || origin == null) {
            clearPending();
            easyPlacePreviewPos = null;
            easyPlacePreviewReady = false;
            return;
        }
        if (client.player == null || client.world == null || client.interactionManager == null) {
            clearPending();
            return;
        }
        if (client.currentScreen != null) {
            clearPending();
            return;
        }

        ClientPlayerEntity player = client.player;
        World world = client.world;

        if (EASY_PLACE) {
            updateEasyPlacePreview(client, world, player);
        } else {
            easyPlacePreviewPos = null;
            easyPlacePreviewReady = false;
        }

        if (pendingPos != null && pendingHit != null) {
            BlockPos pos = pendingPos;
            BlockHitResult hit = pendingHit;
            float yaw = silentYaw;
            float pitch = silentPitch;
            clearPending();

            if (isValidCandidate(world, player, pos)) {
                BlockState expected = currentSchematic.getBlockStateAt(pos.subtract(origin));
                if (expected != null) {
                    ItemStatus status = prepareHotbarItem(client, player, expected.getBlock().asItem());
                    if (status == ItemStatus.READY) {
                        if (executeInteractBlock(client, world, player, hit, yaw, pitch, true)) {
                            delayCounter = TICK_DELAY;
                        }
                    } else if (status == ItemStatus.REFILLED) {
                        delayCounter = Math.max(2, TICK_DELAY);
                    }
                }
            }
            return;
        }

        if (delayCounter > 0) {
            delayCounter--;
            return;
        }

        if (!EASY_PLACE && !SEND_ROTATION) {
            List<BlockPos> candidates = scanCandidates(world, player);
            int placed = 0;
            for (BlockPos pos : candidates) {
                if (placed >= BLOCKS_PER_TICK) break;

                BlockState expected = currentSchematic.getBlockStateAt(pos.subtract(origin));
                if (expected == null) continue;

                PlacePlan plan = findPlacePlan(client, world, player, pos, expected);
                if (plan == null) continue;

                ItemStatus status = prepareHotbarItem(client, player, expected.getBlock().asItem());
                if (status == ItemStatus.REFILLED) {
                    delayCounter = Math.max(2, TICK_DELAY);
                    return;
                }
                if (status != ItemStatus.READY) continue;

                if (executeInteractBlock(client, world, player, plan.hit(), player.getYaw(), player.getPitch(), false)) {
                    placed++;
                }
            }
            if (placed > 0) {
                delayCounter = TICK_DELAY;
            }
        }
    }

    /**
     * Thực hiện đặt block kèm tự động gửi ngồi ngầm (Shift) khi đặt lên Rương/Phễu/Dispenser/Repeater/Trapdoor.
     */
    private static boolean executeInteractBlock(MinecraftClient client, World world, ClientPlayerEntity player,
                                                BlockHitResult hit, float yaw, float pitch, boolean applyRotation) {
        float savedYaw = player.getYaw();
        float savedPitch = player.getPitch();
        boolean savedSneaking = player.isSneaking();
        boolean needSneak = !savedSneaking && isInteractiveBlock(world.getBlockState(hit.getBlockPos()));

        if (needSneak) {
            player.setSneaking(true);
            if (client.getNetworkHandler() != null) {
                client.getNetworkHandler().sendPacket(
                        new ClientCommandC2SPacket(player, ClientCommandC2SPacket.Mode.PRESS_SHIFT_KEY)
                );
            }
        }

        try {
            if (applyRotation) {
                player.setYaw(yaw);
                player.setPitch(pitch);
            }
            ActionResult result = client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit);
            if (result.isAccepted()) {
                player.swingHand(Hand.MAIN_HAND);
                return true;
            }
            return false;
        } finally {
            if (applyRotation) {
                player.setYaw(savedYaw);
                player.setPitch(savedPitch);
            }
            if (needSneak) {
                player.setSneaking(savedSneaking);
                if (client.getNetworkHandler() != null) {
                    client.getNetworkHandler().sendPacket(
                            new ClientCommandC2SPacket(player, ClientCommandC2SPacket.Mode.RELEASE_SHIFT_KEY)
                    );
                }
            }
        }
    }

    private static void updateEasyPlacePreview(MinecraftClient client, World world, ClientPlayerEntity player) {
        BlockPos aimed = findAimedSchematicPos(world, player);
        easyPlacePreviewPos = aimed;
        if (aimed == null) {
            easyPlacePreviewReady = false;
            return;
        }
        BlockState expected = currentSchematic.getBlockStateAt(aimed.subtract(origin));
        if (expected == null) {
            easyPlacePreviewReady = false;
            return;
        }
        boolean hasItem = hasUsableItem(player, expected.getBlock().asItem(), isStandingStill(player));
        boolean canPlace = findPlacePlan(client, world, player, aimed, expected) != null;
        easyPlacePreviewReady = hasItem && canPlace;
    }

    private static BlockPos findAimedSchematicPos(World world, ClientPlayerEntity player) {
        Vec3d eyePos = player.getEyePos();
        Vec3d lookVec = player.getRotationVec(1.0F);
        Vec3d rayEnd = eyePos.add(lookVec.multiply(REACH));

        BlockHitResult solidHit = world.raycast(new RaycastContext(
                eyePos,
                rayEnd,
                RaycastContext.ShapeType.OUTLINE,
                RaycastContext.FluidHandling.NONE,
                player
        ));

        double maxDist = (solidHit.getType() == HitResult.Type.BLOCK)
                ? eyePos.distanceTo(solidHit.getPos())
                : REACH;

        BlockPos lastChecked = null;
        BlockPos fallbackCandidate = null;
        for (double d = 0.25; d <= maxDist; d += 0.1) {
            BlockPos pos = BlockPos.ofFloored(eyePos.add(lookVec.multiply(d)));
            if (pos.equals(lastChecked)) continue;
            lastChecked = pos;

            if (!isValidCandidate(world, player, pos)) continue;
            if (hasSupportNeighbor(world, pos) || ALLOW_AIR_PLACE) {
                return pos;
            }
            if (fallbackCandidate == null) {
                fallbackCandidate = pos;
            }
        }

        if (solidHit.getType() == HitResult.Type.BLOCK) {
            // Hỗ trợ đặt thêm nửa thứ 2 cho Double Slab
            if (isValidCandidate(world, player, solidHit.getBlockPos())) {
                return solidHit.getBlockPos();
            }
            BlockPos adjacent = solidHit.getBlockPos().offset(solidHit.getSide());
            if (isValidCandidate(world, player, adjacent)) {
                return adjacent;
            }
        }

        return fallbackCandidate;
    }

    private static boolean hasSupportNeighbor(World world, BlockPos pos) {
        for (Direction dir : Direction.values()) {
            if (isValidSupportBlock(world, pos.offset(dir))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isValidSupportBlock(World world, BlockPos neighbor) {
        BlockState state = world.getBlockState(neighbor);
        if (state.isAir() || state.isReplaceable()) return false;
        return !state.getOutlineShape(world, neighbor).isEmpty();
    }

    private static boolean isInteractiveBlock(BlockState state) {
        if (state.hasBlockEntity()) return true;
        Block b = state.getBlock();
        return b instanceof AbstractRedstoneGateBlock
                || b instanceof TrapdoorBlock
                || b instanceof DoorBlock
                || b instanceof ButtonBlock
                || b instanceof LeverBlock
                || b instanceof FenceGateBlock
                || b instanceof CraftingTableBlock
                || b instanceof NoteBlock
                || b instanceof AnvilBlock;
    }

    private static boolean isCompletingDoubleSlab(BlockState currentState, BlockState expectedState) {
        return expectedState.contains(Properties.SLAB_TYPE)
                && expectedState.get(Properties.SLAB_TYPE) == SlabType.DOUBLE
                && currentState.isOf(expectedState.getBlock())
                && currentState.contains(Properties.SLAB_TYPE)
                && currentState.get(Properties.SLAB_TYPE) != SlabType.DOUBLE;
    }

    private static List<BlockPos> scanCandidates(World world, ClientPlayerEntity player) {
        int range = MathHelper.ceil(REACH);
        int centerX = player.getBlockX();
        int centerY = player.getBlockY();
        int centerZ = player.getBlockZ();
        boolean standingStill = isStandingStill(player);

        List<BlockPos> candidates = new ArrayList<>();
        for (int dy = -range; dy <= range; dy++) {
            for (int dx = -range; dx <= range; dx++) {
                for (int dz = -range; dz <= range; dz++) {
                    BlockPos worldPos = new BlockPos(centerX + dx, centerY + dy, centerZ + dz);
                    if (!isValidCandidate(world, player, worldPos)) continue;

                    BlockState expected = currentSchematic.getBlockStateAt(worldPos.subtract(origin));
                    if (expected == null || !hasUsableItem(player, expected.getBlock().asItem(), standingStill)) {
                        continue;
                    }
                    candidates.add(worldPos);
                }
            }
        }

        candidates.sort(Comparator
                .comparingInt(BlockPos::getY)
                .thenComparingDouble(pos -> pos.getSquaredDistance(player.getPos())));
        return candidates;
    }

    private static boolean isValidCandidate(World world, ClientPlayerEntity player, BlockPos worldPos) {
        BlockState expectedState = currentSchematic.getBlockStateAt(worldPos.subtract(origin));
        if (expectedState == null || expectedState.getBlock().asItem() == Items.AIR) return false;

        if (player.getEyePos().squaredDistanceTo(Vec3d.ofCenter(worldPos)) > (REACH + 0.5) * (REACH + 0.5)) {
            return false;
        }

        BlockState currentState = world.getBlockState(worldPos);
        if (isCompletingDoubleSlab(currentState, expectedState)) {
            return true;
        }

        if (currentState.isOf(expectedState.getBlock()) || !currentState.isReplaceable()) return false;
        if (!expectedState.canPlaceAt(world, worldPos)) return false;

        // Chỉ kiểm tra đụng người chơi theo hitbox thật -> Redstone, Repeater, Đuốc, Thảm, Ray đặt sát chân thoải mái
        VoxelShape collisionShape = expectedState.getCollisionShape(world, worldPos);
        if (!collisionShape.isEmpty()
                && player.getBoundingBox().intersects(collisionShape.getBoundingBox().offset(worldPos))) {
            return false;
        }
        return true;
    }

    private static boolean isStandingStill(ClientPlayerEntity player) {
        Vec3d v = player.getVelocity();
        return (v.x * v.x + v.z * v.z) < 0.0025 && !player.isSprinting();
    }

    private static boolean hasUsableItem(ClientPlayerEntity player, Item item, boolean allowInventory) {
        PlayerInventory inv = player.getInventory();
        for (int slot = 0; slot < 9; slot++) {
            if (inv.getStack(slot).isOf(item)) return true;
        }
        if (!allowInventory) return false;
        for (int slot = 9; slot < 36; slot++) {
            if (inv.getStack(slot).isOf(item)) return true;
        }
        return false;
    }

    /**
     * Xác định mặt bắt buộc phải click nếu block phụ thuộc vào mặt bám (Đuốc tường, Thang, Nút, Cần gạt, End Rod, Shulker, Hopper).
     */
    private static Direction getRequiredClickFace(BlockState state) {
        Block block = state.getBlock();

        if (state.contains(Properties.HOPPER_FACING)) {
            Direction hf = state.get(Properties.HOPPER_FACING);
            return (hf == Direction.DOWN) ? null : hf.getOpposite();
        }

        if (block instanceof EndRodBlock || block instanceof LightningRodBlock || block instanceof ShulkerBoxBlock) {
            if (state.contains(Properties.FACING)) {
                return state.get(Properties.FACING);
            }
        }

        if (block instanceof WallTorchBlock || block instanceof LadderBlock || block instanceof TripwireHookBlock) {
            if (state.contains(Properties.HORIZONTAL_FACING)) {
                return state.get(Properties.HORIZONTAL_FACING);
            }
        }

        if (block instanceof WallMountedBlock && state.contains(Properties.BLOCK_FACE)) {
            BlockFace face = state.get(Properties.BLOCK_FACE);
            if (face == BlockFace.FLOOR) return Direction.UP;
            if (face == BlockFace.CEILING) return Direction.DOWN;
            if (face == BlockFace.WALL && state.contains(Properties.HORIZONTAL_FACING)) {
                return state.get(Properties.HORIZONTAL_FACING);
            }
        }

        return null;
    }

    /**
     * Xác định hướng mắt cần nhìn cho mọi block định hướng trong Minecraft.
     */
    private static Direction getRequiredLookDirection(BlockState state) {
        Block block = state.getBlock();

        // Các block xoay theo mặt click (không cần xoay mắt theo hướng FACING)
        if (block instanceof EndRodBlock
                || block instanceof LightningRodBlock
                || block instanceof ShulkerBoxBlock
                || block instanceof WallTorchBlock
                || block instanceof LadderBlock
                || block instanceof TripwireHookBlock) {
            return null;
        }

        // Nút / Cần gạt chỉ cần xoay hướng mắt khi đặt trên sàn hoặc trần
        if (block instanceof WallMountedBlock && state.contains(Properties.BLOCK_FACE)) {
            if (state.get(Properties.BLOCK_FACE) == BlockFace.WALL) {
                return null;
            }
            if (state.contains(Properties.HORIZONTAL_FACING)) {
                return state.get(Properties.HORIZONTAL_FACING);
            }
        }

        if (state.contains(Properties.FACING)) {
            Direction facing = state.get(Properties.FACING);
            if (block instanceof ObserverBlock) {
                return facing;
            }
            return facing.getOpposite();
        }

        if (state.contains(Properties.HORIZONTAL_FACING)) {
            Direction facing = state.get(Properties.HORIZONTAL_FACING);
            if (block instanceof StairsBlock || block instanceof DoorBlock || block instanceof FenceGateBlock) {
                return facing;
            }
            if (block instanceof AnvilBlock) {
                return facing.rotateYCounterclockwise();
            }
            return facing.getOpposite();
        }

        return null;
    }

    private static boolean isHorizontalOnlyDirectional(BlockState state) {
        return !state.contains(Properties.FACING) && state.contains(Properties.HORIZONTAL_FACING);
    }

    private static Boolean getWantTopHalf(BlockState state) {
        if (state.contains(Properties.BLOCK_HALF)) {
            return state.get(Properties.BLOCK_HALF) == BlockHalf.TOP;
        }
        if (state.contains(Properties.SLAB_TYPE)) {
            SlabType type = state.get(Properties.SLAB_TYPE);
            if (type == SlabType.TOP) return true;
            if (type == SlabType.BOTTOM) return false;
        }
        return null;
    }

    private static Vec3d computeAimPoint(World world, BlockPos neighbor, BlockState neighborState,
                                         Direction clickFace, Boolean wantTopHalf) {
        VoxelShape shape = neighborState.getOutlineShape(world, neighbor);
        Box box = shape.isEmpty() ? new Box(0, 0, 0, 1, 1, 1) : shape.getBoundingBox();

        double x = neighbor.getX() + (box.minX + box.maxX) * 0.5;
        double y = neighbor.getY() + (box.minY + box.maxY) * 0.5;
        double z = neighbor.getZ() + (box.minZ + box.maxZ) * 0.5;

        switch (clickFace) {
            case DOWN  -> y = neighbor.getY() + box.minY;
            case UP    -> y = neighbor.getY() + box.maxY;
            case NORTH -> z = neighbor.getZ() + box.minZ;
            case SOUTH -> z = neighbor.getZ() + box.maxZ;
            case WEST  -> x = neighbor.getX() + box.minX;
            case EAST  -> x = neighbor.getX() + box.maxX;
        }

        if (wantTopHalf != null && clickFace.getAxis().isHorizontal()) {
            double targetY = wantTopHalf ? 0.8 : 0.2;
            double minY = box.minY + 0.05;
            double maxY = box.maxY - 0.05;
            if (maxY > minY) {
                y = neighbor.getY() + MathHelper.clamp(targetY, minY, maxY);
            }
        }
        return new Vec3d(x, y, z);
    }

    private static PlacePlan findPlacePlan(MinecraftClient client, World world, ClientPlayerEntity player,
                                           BlockPos pos, BlockState expectedState) {
        Vec3d eyePos = player.getEyePos();
        BlockState currentState = world.getBlockState(pos);

        // Trường hợp đặc biệt: đặt nửa còn lại để ghép thành Double Slab
        if (isCompletingDoubleSlab(currentState, expectedState)) {
            SlabType curType = currentState.get(Properties.SLAB_TYPE);
            Direction clickFace = (curType == SlabType.BOTTOM) ? Direction.UP : Direction.DOWN;
            Vec3d hitPos = new Vec3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5);
            if (eyePos.squaredDistanceTo(hitPos) <= REACH * REACH) {
                float[] rawRot = computeYawPitch(eyePos, hitPos);
                float[] snapped = snapToGcd(client, player, rawRot[0], rawRot[1]);
                return new PlacePlan(new BlockHitResult(hitPos, clickFace, pos, false), snapped[0], snapped[1]);
            }
            return null;
        }

        Direction reqLook = getRequiredLookDirection(expectedState);
        boolean horizOnly = isHorizontalOnlyDirectional(expectedState);
        Direction reqClickFace = getRequiredClickFace(expectedState);
        Direction.Axis reqAxis = expectedState.contains(Properties.AXIS) ? expectedState.get(Properties.AXIS) : null;
        boolean hopperDown = expectedState.contains(Properties.HOPPER_FACING)
                && expectedState.get(Properties.HOPPER_FACING) == Direction.DOWN;
        boolean isTrapdoor = expectedState.getBlock() instanceof TrapdoorBlock;
        Direction trapdoorFacing = (isTrapdoor && expectedState.contains(Properties.HORIZONTAL_FACING))
                ? expectedState.get(Properties.HORIZONTAL_FACING)
                : null;
        Boolean wantTopHalf = getWantTopHalf(expectedState);

        Direction[] order = {
                Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP
        };

        PlacePlan forcedFallback = null;

        for (Direction dir : order) {
            BlockPos neighbor = pos.offset(dir);
            if (!isValidSupportBlock(world, neighbor)) continue;

            Direction clickFace = dir.getOpposite();

            if (reqClickFace != null && clickFace != reqClickFace) continue;
            if (hopperDown && clickFace.getAxis() != Direction.Axis.Y) continue;
            if (reqAxis != null && clickFace.getAxis() != reqAxis) continue;

            // Trapdoor click vào mặt bên sẽ tự xoay theo clickFace chứ không theo góc nhìn
            if (isTrapdoor && clickFace.getAxis().isHorizontal() && clickFace != trapdoorFacing) {
                continue;
            }

            if (wantTopHalf != null) {
                if (wantTopHalf && clickFace == Direction.UP) continue;
                if (!wantTopHalf && clickFace == Direction.DOWN) continue;
            }

            BlockState neighborState = world.getBlockState(neighbor);
            Vec3d normal = Vec3d.of(clickFace.getVector());
            Vec3d aimPoint = computeAimPoint(world, neighbor, neighborState, clickFace, wantTopHalf);

            // Kiểm tra nửa trên/dưới khớp với hitbox thật của block tựa (tránh click nhầm trên Slab)
            if (wantTopHalf != null && clickFace.getAxis().isHorizontal()) {
                double relY = aimPoint.y - neighbor.getY();
                if (wantTopHalf && relY <= 0.5) continue;
                if (!wantTopHalf && relY >= 0.5) continue;
            }

            if (eyePos.squaredDistanceTo(aimPoint) > REACH * REACH) continue;
            if (eyePos.subtract(aimPoint).dotProduct(normal) <= 0.01) continue;

            Vec3d rayTarget = aimPoint.subtract(normal.multiply(0.02));
            BlockHitResult visHit = world.raycast(new RaycastContext(
                    eyePos,
                    rayTarget,
                    RaycastContext.ShapeType.OUTLINE,
                    RaycastContext.FluidHandling.NONE,
                    player
            ));
            if (visHit.getType() == HitResult.Type.BLOCK && !visHit.getBlockPos().equals(neighbor)) {
                continue;
            }

            BlockHitResult placeHit = new BlockHitResult(aimPoint, clickFace, neighbor, false);
            float[] rawRot = computeYawPitch(eyePos, aimPoint);
            float[] natSnapped = snapToGcd(client, player, rawRot[0], rawRot[1]);

            Direction effectiveLook = (isTrapdoor && clickFace.getAxis().isHorizontal()) ? null : reqLook;

            if (effectiveLook == null || matchesExactDirection(natSnapped[0], natSnapped[1], effectiveLook, horizOnly)) {
                return new PlacePlan(placeHit, natSnapped[0], natSnapped[1]);
            }

            if (FORCE_ORIENTATION && SEND_ROTATION && forcedFallback == null) {
                float[] forcedRot = computeForcedRotation(client, player, natSnapped[0], natSnapped[1], effectiveLook);
                forcedFallback = new PlacePlan(placeHit, forcedRot[0], forcedRot[1]);
            }
        }

        if (forcedFallback != null) {
            return forcedFallback;
        }

        if (ALLOW_AIR_PLACE) {
            Vec3d center = Vec3d.ofCenter(pos);
            if (eyePos.squaredDistanceTo(center) <= REACH * REACH) {
                float[] rawRot = computeYawPitch(eyePos, center);
                float[] rot = (reqLook != null && FORCE_ORIENTATION)
                        ? computeForcedRotation(client, player, rawRot[0], rawRot[1], reqLook)
                        : snapToGcd(client, player, rawRot[0], rawRot[1]);
                return new PlacePlan(new BlockHitResult(center, Direction.UP, pos, false), rot[0], rot[1]);
            }
        }

        return null;
    }

    private static float[] computeForcedRotation(MinecraftClient client, ClientPlayerEntity player,
                                                 float baseYaw, float basePitch, Direction reqLook) {
        float targetYaw = baseYaw;
        float targetPitch = basePitch;

        if (reqLook == Direction.UP) {
            targetPitch = -85.0f;
        } else if (reqLook == Direction.DOWN) {
            targetPitch = 85.0f;
        } else {
            targetYaw = dirToYaw(reqLook);
            targetPitch = MathHelper.clamp(basePitch, -15.0f, 15.0f);
        }

        return snapToGcd(client, player, targetYaw, targetPitch);
    }

    private static float dirToYaw(Direction dir) {
        return switch (dir) {
            case SOUTH -> 0.0f;
            case WEST -> 90.0f;
            case NORTH -> 180.0f;
            case EAST -> -90.0f;
            default -> 0.0f;
        };
    }

    private static ItemStatus prepareHotbarItem(MinecraftClient client, ClientPlayerEntity player, Item item) {
        PlayerInventory inv = player.getInventory();

        for (int slot = 0; slot < 9; slot++) {
            if (inv.getStack(slot).isOf(item)) {
                inv.selectedSlot = slot;
                return ItemStatus.READY;
            }
        }

        if (client.interactionManager == null || !isStandingStill(player)) {
            return ItemStatus.MISSING;
        }

        for (int invSlot = 9; invSlot < 36; invSlot++) {
            if (inv.getStack(invSlot).isOf(item)) {
                client.interactionManager.clickSlot(
                        player.playerScreenHandler.syncId,
                        invSlot,
                        inv.selectedSlot,
                        SlotActionType.SWAP,
                        player
                );
                return ItemStatus.REFILLED;
            }
        }

        return ItemStatus.MISSING;
    }

    private static float[] computeYawPitch(Vec3d from, Vec3d to) {
        Vec3d diff = to.subtract(from);
        double horizDist = Math.sqrt(diff.x * diff.x + diff.z * diff.z);
        float yaw = (float) (Math.toDegrees(Math.atan2(diff.z, diff.x)) - 90.0);
        float pitch = MathHelper.clamp((float) -Math.toDegrees(Math.atan2(diff.y, horizDist)), -90.0f, 90.0f);
        return new float[]{yaw, pitch};
    }

    private static float[] snapToGcd(MinecraftClient client, ClientPlayerEntity player, float targetYaw, float targetPitch) {
        double sens = client.options.getMouseSensitivity().getValue() * 0.6 + 0.2;
        double gcd = sens * sens * sens * 1.2;

        float deltaYaw = MathHelper.wrapDegrees(targetYaw - player.getYaw());
        float deltaPitch = targetPitch - player.getPitch();

        if (gcd > 0.0001) {
            deltaYaw = (float) (Math.round(deltaYaw / gcd) * gcd);
            deltaPitch = (float) (Math.round(deltaPitch / gcd) * gcd);
        }

        return new float[]{
                player.getYaw() + deltaYaw,
                MathHelper.clamp(player.getPitch() + deltaPitch, -90.0f, 90.0f)
        };
    }

    private static Vec3d lookVectorFromYawPitch(float yaw, float pitch) {
        float f = pitch * ((float) Math.PI / 180.0f);
        float g = -yaw * ((float) Math.PI / 180.0f);
        float h = MathHelper.cos(g);
        float i = MathHelper.sin(g);
        float j = MathHelper.cos(f);
        float k = MathHelper.sin(f);
        return new Vec3d(i * j, -k, h * j);
    }

    private static boolean matchesExactDirection(float yaw, float pitch, Direction required, boolean horizOnly) {
        if (horizOnly) {
            int idx = MathHelper.floor(yaw * 4.0 / 360.0 + 0.5) & 3;
            Direction horiz = switch (idx) {
                case 0 -> Direction.SOUTH;
                case 1 -> Direction.WEST;
                case 2 -> Direction.NORTH;
                default -> Direction.EAST;
            };
            return horiz == required;
        }

        Vec3d v = lookVectorFromYawPitch(yaw, pitch);
        double ax = Math.abs(v.x);
        double ay = Math.abs(v.y);
        double az = Math.abs(v.z);
        Direction dominant;
        if (ay >= ax && ay >= az) {
            dominant = v.y >= 0 ? Direction.UP : Direction.DOWN;
        } else if (ax >= az) {
            dominant = v.x >= 0 ? Direction.EAST : Direction.WEST;
        } else {
            dominant = v.z >= 0 ? Direction.SOUTH : Direction.NORTH;
        }
        return dominant == required;
    }
}
