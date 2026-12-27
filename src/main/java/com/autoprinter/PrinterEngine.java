package com.autoprinter;

import net.minecraft.block.AbstractFurnaceBlock;
import net.minecraft.block.AbstractRedstoneGateBlock;
import net.minecraft.block.BarrelBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.DispenserBlock;
import net.minecraft.block.ObserverBlock;
import net.minecraft.block.PistonBlock;
import net.minecraft.block.StairsBlock;
import net.minecraft.block.TrapdoorBlock;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.block.enums.SlabType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.state.property.Properties;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class PrinterEngine {
    public static double REACH = 3.8;
    public static int BLOCKS_PER_TICK = 1;
    public static int TICK_DELAY = 2;
    public static boolean SEND_ROTATION = true;
    public static boolean ALLOW_AIR_PLACE = false;
    public static boolean SHOW_VISUALS = true;

    private static boolean enabled = false;
    private static int delayCounter = 0;
    private static SchematicData currentSchematic = null;
    private static BlockPos origin = null;

    private static BlockPos pendingPos = null;
    private static BlockHitResult pendingHit = null;

    private enum ItemStatus {
        READY,
        REFILLED,
        MISSING
    }

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
        if (!value) {
            clearPending();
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
        pendingPos = null;
        pendingHit = null;
    }

    public static void tick(MinecraftClient client) {
        if (!enabled || currentSchematic == null || origin == null) {
            clearPending();
            return;
        }
        if (client.player == null || client.world == null || client.interactionManager == null) return;
        if (client.currentScreen != null) return;

        if (delayCounter > 0) {
            delayCounter--;
            return;
        }

        ClientPlayerEntity player = client.player;
        World world = client.world;

        // BƯỚC 1: Đặt block đã xoay sẵn góc nhìn từ tick trước
        if (pendingPos != null && pendingHit != null) {
            BlockPos pos = pendingPos;
            BlockHitResult hit = pendingHit;
            clearPending();

            if (isValidCandidate(world, player, pos)) {
                BlockState expected = currentSchematic.getBlockStateAt(pos.subtract(origin));
                if (expected != null) {
                    Direction reqLook = getRequiredLookDirection(expected);
                    BlockHitResult verifiedHit = findVisiblePlaceTarget(world, player, pos, expected, reqLook);
                    if (verifiedHit != null) {
                        hit = verifiedHit;
                        ItemStatus status = prepareHotbarItem(client, player, expected.getBlock().asItem());
                        if (status == ItemStatus.READY) {
                            ActionResult result = client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit);
                            if (result.isAccepted()) {
                                player.swingHand(Hand.MAIN_HAND);
                                delayCounter = TICK_DELAY;
                            }
                        } else if (status == ItemStatus.REFILLED) {
                            delayCounter = Math.max(1, TICK_DELAY);
                        }
                    }
                }
            }
            return;
        }

        // BƯỚC 2: Quét các block cần đặt trong tầm với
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

        if (SEND_ROTATION) {
            for (BlockPos pos : candidates) {
                BlockState expected = currentSchematic.getBlockStateAt(pos.subtract(origin));
                if (expected == null) continue;

                Direction reqLook = getRequiredLookDirection(expected);
                BlockHitResult hitResult = findVisiblePlaceTarget(world, player, pos, expected, reqLook);
                if (hitResult == null) continue;

                applyLegitLook(client, player, hitResult.getPos(), reqLook);
                pendingPos = pos;
                pendingHit = hitResult;
                return;
            }
            return;
        }

        int placed = 0;
        for (BlockPos pos : candidates) {
            if (placed >= BLOCKS_PER_TICK) break;

            BlockState expected = currentSchematic.getBlockStateAt(pos.subtract(origin));
            if (expected == null) continue;

            Direction reqLook = getRequiredLookDirection(expected);
            if (reqLook != null && !matchesLookDirection(player.getYaw(), player.getPitch(), reqLook)) {
                continue;
            }

            BlockHitResult hitResult = findVisiblePlaceTarget(world, player, pos, expected, reqLook);
            if (hitResult == null) continue;

            ItemStatus status = prepareHotbarItem(client, player, expected.getBlock().asItem());
            if (status == ItemStatus.REFILLED) {
                delayCounter = Math.max(1, TICK_DELAY);
                return;
            }
            if (status != ItemStatus.READY) continue;

            ActionResult result = client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hitResult);
            if (result.isAccepted()) {
                player.swingHand(Hand.MAIN_HAND);
                placed++;
            }
        }

        if (placed > 0) {
            delayCounter = TICK_DELAY;
        }
    }

    private static boolean isValidCandidate(World world, ClientPlayerEntity player, BlockPos worldPos) {
        BlockState expectedState = currentSchematic.getBlockStateAt(worldPos.subtract(origin));
        if (expectedState == null || expectedState.getBlock().asItem() == Items.AIR) return false;

        if (player.getEyePos().squaredDistanceTo(Vec3d.ofCenter(worldPos)) > (REACH + 0.5) * (REACH + 0.5)) {
            return false;
        }

        BlockState currentState = world.getBlockState(worldPos);
        if (currentState.isOf(expectedState.getBlock()) || !currentState.isReplaceable()) return false;

        return !player.getBoundingBox().intersects(new Box(worldPos));
    }

    private static boolean isStandingStill(ClientPlayerEntity player) {
        Vec3d v = player.getVelocity();
        return (v.x * v.x + v.z * v.z) < 0.0005 && !player.isSprinting();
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
     * Xác định hướng mắt người chơi cần nhìn để Minecraft đặt block ra đúng chiều.
     */
    private static Direction getRequiredLookDirection(BlockState state) {
        Block block = state.getBlock();

        if (state.contains(Properties.FACING)) {
            Direction facing = state.get(Properties.FACING);
            if (block instanceof ObserverBlock) {
                return facing;
            }
            if (block instanceof PistonBlock
                    || block instanceof DispenserBlock
                    || block instanceof BarrelBlock) {
                return facing.getOpposite();
            }
        }

        if (state.contains(Properties.HORIZONTAL_FACING)) {
            Direction facing = state.get(Properties.HORIZONTAL_FACING);
            if (block instanceof StairsBlock) {
                return facing;
            }
            if (block instanceof AbstractRedstoneGateBlock
                    || block instanceof AbstractFurnaceBlock
                    || block instanceof ChestBlock
                    || block instanceof TrapdoorBlock) {
                return facing.getOpposite();
            }
        }

        return null;
    }

    /**
     * Kiểm tra block có cần đặt nửa trên (TOP) hay nửa dưới (BOTTOM) cho Slab/Stairs/Trapdoor.
     */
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

    private static BlockHitResult findVisiblePlaceTarget(World world, ClientPlayerEntity player, BlockPos pos,
                                                         BlockState expectedState, Direction reqLook) {
        Vec3d eyePos = player.getEyePos();
        double maxReachSq = REACH * REACH;

        Direction hopperFacing = expectedState.contains(Properties.HOPPER_FACING)
                ? expectedState.get(Properties.HOPPER_FACING)
                : null;
        Boolean wantTopHalf = getWantTopHalf(expectedState);

        BlockHitResult fallbackHit = null;

        for (Direction dir : Direction.values()) {
            BlockPos neighbor = pos.offset(dir);
            BlockState neighborState = world.getBlockState(neighbor);
            if (neighborState.isAir() || neighborState.isReplaceable()) continue;

            Direction clickFace = dir.getOpposite();

            // Hopper phụ thuộc trực tiếp vào mặt block được click
            if (hopperFacing != null) {
                if (hopperFacing == Direction.DOWN) {
                    if (clickFace.getAxis() != Direction.Axis.Y) continue;
                } else if (clickFace != hopperFacing.getOpposite()) {
                    continue;
                }
            }

            // Slab / Stairs / Trapdoor: tránh click mặt dọc sai nửa
            if (wantTopHalf != null) {
                if (wantTopHalf && clickFace == Direction.UP) continue;
                if (!wantTopHalf && clickFace == Direction.DOWN) continue;
            }

            Vec3d normal = Vec3d.of(clickFace.getVector());
            Vec3d hitPos = Vec3d.ofCenter(neighbor).add(normal.multiply(0.5));

            // Điều chỉnh điểm click lên nửa trên hoặc nửa dưới khi click vào mặt bên
            if (wantTopHalf != null && clickFace.getAxis().isHorizontal()) {
                double yOffset = wantTopHalf ? 0.8 : 0.2;
                hitPos = new Vec3d(hitPos.x, neighbor.getY() + yOffset, hitPos.z);
            }

            if (eyePos.squaredDistanceTo(hitPos) > maxReachSq) continue;
            if (eyePos.subtract(hitPos).dotProduct(normal) <= 0.05) continue;

            Vec3d rayTarget = hitPos.subtract(normal.multiply(0.02));
            BlockHitResult rayHit = world.raycast(new RaycastContext(
                    eyePos,
                    rayTarget,
                    RaycastContext.ShapeType.OUTLINE,
                    RaycastContext.FluidHandling.NONE,
                    player
            ));
            if (rayHit.getType() == HitResult.Type.BLOCK && !rayHit.getBlockPos().equals(neighbor)) {
                continue;
            }

            BlockHitResult candidate = new BlockHitResult(hitPos, clickFace, neighbor, false);

            // Ưu tiên mặt có góc nhìn tự nhiên đã khớp sẵn hướng cần đặt (chống flag tối đa)
            if (reqLook == null) {
                return candidate;
            }
            float[] natRot = computeYawPitch(eyePos, hitPos);
            if (matchesLookDirection(natRot[0], natRot[1], reqLook)) {
                return candidate;
            }
            if (fallbackHit == null) {
                fallbackHit = candidate;
            }
        }

        if (fallbackHit != null) {
            return fallbackHit;
        }

        if (ALLOW_AIR_PLACE) {
            Vec3d center = Vec3d.ofCenter(pos);
            if (eyePos.squaredDistanceTo(center) <= maxReachSq) {
                return new BlockHitResult(center, Direction.UP, pos, false);
            }
        }
        return null;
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

    private static float dirToYaw(Direction dir) {
        return switch (dir) {
            case SOUTH -> 0.0f;
            case WEST -> 90.0f;
            case NORTH -> 180.0f;
            case EAST -> -90.0f;
            default -> 0.0f;
        };
    }

    private static boolean matchesLookDirection(float yaw, float pitch, Direction required) {
        if (required == Direction.UP) return pitch <= -50.0f;
        if (required == Direction.DOWN) return pitch >= 50.0f;
        if (Math.abs(pitch) > 35.0f) return false;
        return Math.abs(MathHelper.wrapDegrees(yaw - dirToYaw(required))) <= 38.0f;
    }

    private static void applyLegitLook(MinecraftClient client, ClientPlayerEntity player, Vec3d target, Direction reqLook) {
        float[] rot = computeYawPitch(player.getEyePos(), target);
        float targetYaw = rot[0];
        float targetPitch = rot[1];

        if (reqLook != null && !matchesLookDirection(targetYaw, targetPitch, reqLook)) {
            if (reqLook == Direction.UP) {
                targetPitch = -85.0f;
            } else if (reqLook == Direction.DOWN) {
                targetPitch = 85.0f;
            } else {
                targetYaw = dirToYaw(reqLook);
                targetPitch = MathHelper.clamp(targetPitch, -20.0f, 20.0f);
            }
        }

        double sens = client.options.getMouseSensitivity().getValue() * 0.6 + 0.2;
        double gcd = sens * sens * sens * 1.2;

        float deltaYaw = MathHelper.wrapDegrees(targetYaw - player.getYaw());
        float deltaPitch = targetPitch - player.getPitch();

        if (gcd > 0.0001) {
            deltaYaw = (float) (Math.round(deltaYaw / gcd) * gcd);
            deltaPitch = (float) (Math.round(deltaPitch / gcd) * gcd);
        }

        player.setYaw(player.getYaw() + deltaYaw);
        player.setPitch(MathHelper.clamp(player.getPitch() + deltaPitch, -90.0f, 90.0f));
    }
}
