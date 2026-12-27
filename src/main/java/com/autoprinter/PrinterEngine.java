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

    // Dữ liệu chờ đặt ở đầu tick kế tiếp (khớp 100% gói di chuyển vừa gửi)
    private static BlockPos pendingPos = null;
    private static BlockHitResult pendingHit = null;
    private static float silentYaw = 0.0f;
    private static float silentPitch = 0.0f;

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

    /**
     * Gọi bởi Mixin ngay trước khi game gửi 1 gói di chuyển duy nhất của tick.
     * Tính toán góc xoay chuẩn GCD tại đúng tọa độ vừa cập nhật của nhân vật.
     */
    public static boolean onBeforeSendMovement(ClientPlayerEntity player) {
        if (!enabled || !SEND_ROTATION || currentSchematic == null || origin == null) {
            return false;
        }
        if (delayCounter > 0 || pendingPos != null) {
            return false;
        }

        MinecraftClient client = MinecraftClient.getInstance();
        if (client.world == null || client.interactionManager == null || client.currentScreen != null) {
            return false;
        }

        World world = client.world;
        List<BlockPos> candidates = scanCandidates(world, player);

        for (BlockPos pos : candidates) {
            BlockState expected = currentSchematic.getBlockStateAt(pos.subtract(origin));
            if (expected == null) continue;

            PlacePlan plan = findStrictPlacePlan(client, world, player, pos, expected);
            if (plan == null) continue;

            pendingPos = pos;
            pendingHit = plan.hit();
            silentYaw = plan.yaw();
            silentPitch = plan.pitch();
            return true;
        }
        return false;
    }

    /**
     * Chạy ở ĐẦU tick kế tiếp (trước gói di chuyển mới, giống hệt thao tác click chuột gốc).
     */
    public static void onStartTick(MinecraftClient client) {
        if (!enabled || currentSchematic == null || origin == null) {
            clearPending();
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

        // 1. Đặt block đã được Mixin gửi góc nhìn chuẩn ở cuối tick trước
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
                        float savedYaw = player.getYaw();
                        float savedPitch = player.getPitch();
                        try {
                            // Đồng bộ hướng hiển thị phía client, không gửi thêm packet
                            player.setYaw(yaw);
                            player.setPitch(pitch);
                            ActionResult result = client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit);
                            if (result.isAccepted()) {
                                player.swingHand(Hand.MAIN_HAND);
                                delayCounter = TICK_DELAY;
                            }
                        } finally {
                            player.setYaw(savedYaw);
                            player.setPitch(savedPitch);
                        }
                    } else if (status == ItemStatus.REFILLED) {
                        delayCounter = Math.max(3, TICK_DELAY);
                    }
                }
            }
            return;
        }

        if (delayCounter > 0) {
            delayCounter--;
            return;
        }

        // 2. Chế độ không xoay (chỉ nên dùng khi chơi đơn / server không anti-cheat)
        if (!SEND_ROTATION) {
            List<BlockPos> candidates = scanCandidates(world, player);
            int placed = 0;
            for (BlockPos pos : candidates) {
                if (placed >= BLOCKS_PER_TICK) break;

                BlockState expected = currentSchematic.getBlockStateAt(pos.subtract(origin));
                if (expected == null) continue;

                PlacePlan plan = findStrictPlacePlan(client, world, player, pos, expected);
                if (plan == null) continue;

                ItemStatus status = prepareHotbarItem(client, player, expected.getBlock().asItem());
                if (status == ItemStatus.REFILLED) {
                    delayCounter = Math.max(3, TICK_DELAY);
                    return;
                }
                if (status != ItemStatus.READY) continue;

                ActionResult result = client.interactionManager.interactBlock(player, Hand.MAIN_HAND, plan.hit());
                if (result.isAccepted()) {
                    player.swingHand(Hand.MAIN_HAND);
                    placed++;
                }
            }
            if (placed > 0) {
                delayCounter = TICK_DELAY;
            }
        }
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
        if (currentState.isOf(expectedState.getBlock()) || !currentState.isReplaceable()) return false;

        // Không cố đặt Redstone / Đuốc / Bộ lặp khi chưa có block đỡ hợp lệ
        if (!expectedState.canPlaceAt(world, worldPos)) return false;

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

    /**
     * Tìm mặt block đặc gần nhất sao cho tia nhìn sau khi làm tròn GCD bắn TRÚNG CHÍNH XÁC mặt đó.
     */
    private static PlacePlan findStrictPlacePlan(MinecraftClient client, World world, ClientPlayerEntity player,
                                                 BlockPos pos, BlockState expectedState) {
        Vec3d eyePos = player.getEyePos();
        Direction reqLook = getRequiredLookDirection(expectedState);
        boolean horizOnly = isHorizontalOnlyDirectional(expectedState);
        Direction hopperFacing = expectedState.contains(Properties.HOPPER_FACING)
                ? expectedState.get(Properties.HOPPER_FACING)
                : null;
        Boolean wantTopHalf = getWantTopHalf(expectedState);

        // Ưu tiên kiểm tra mặt đỡ bên dưới trước (tốt cho Redstone, Repeater, tường tầng)
        Direction[] order = {
                Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP
        };

        for (Direction dir : order) {
            BlockPos neighbor = pos.offset(dir);
            BlockState neighborState = world.getBlockState(neighbor);

            // Bỏ qua không khí, block thay thế được, bụi Redstone/đuốc (rỗng hitbox) và rương/phễu khi không ngồi
            if (neighborState.isAir() || neighborState.isReplaceable()) continue;
            if (neighborState.getCollisionShape(world, neighbor).isEmpty()) continue;
            if (neighborState.hasBlockEntity() && !player.isSneaking()) continue;

            Direction clickFace = dir.getOpposite();

            if (hopperFacing != null) {
                if (hopperFacing == Direction.DOWN) {
                    if (clickFace.getAxis() != Direction.Axis.Y) continue;
                } else if (clickFace != hopperFacing.getOpposite()) {
                    continue;
                }
            }

            if (wantTopHalf != null) {
                if (wantTopHalf && clickFace == Direction.UP) continue;
                if (!wantTopHalf && clickFace == Direction.DOWN) continue;
            }

            Vec3d normal = Vec3d.of(clickFace.getVector());
            Vec3d aimPoint = Vec3d.ofCenter(neighbor).add(normal.multiply(0.5));
            if (wantTopHalf != null && clickFace.getAxis().isHorizontal()) {
                aimPoint = new Vec3d(aimPoint.x, neighbor.getY() + (wantTopHalf ? 0.8 : 0.2), aimPoint.z);
            }

            // Mặt block phải quay về mắt người chơi
            if (eyePos.subtract(aimPoint).dotProduct(normal) <= 0.02) continue;

            float[] rawRot = computeYawPitch(eyePos, aimPoint);
            float[] snapped = snapToGcd(client, player, rawRot[0], rawRot[1]);
            float yaw = snapped[0];
            float pitch = snapped[1];

            // Kiểm tra hướng đặt (Piston/Observer/Stairs/Repeater...) khớp tự nhiên với tia nhìn
            if (reqLook != null && !matchesExactDirection(yaw, pitch, reqLook, horizOnly)) {
                continue;
            }

            // Bắn tia thật từ mắt theo đúng (yaw, pitch) đã làm tròn để xác nhận server chắc chắn trúng mặt này
            Vec3d lookVec = lookVectorFromYawPitch(yaw, pitch);
            Vec3d rayEnd = eyePos.add(lookVec.multiply(REACH));
            BlockHitResult rayHit = world.raycast(new RaycastContext(
                    eyePos,
                    rayEnd,
                    RaycastContext.ShapeType.OUTLINE,
                    RaycastContext.FluidHandling.NONE,
                    player
            ));

            if (rayHit.getType() != HitResult.Type.BLOCK) continue;
            if (!rayHit.getBlockPos().equals(neighbor) || rayHit.getSide() != clickFace) continue;

            if (wantTopHalf != null && clickFace.getAxis().isHorizontal()) {
                double relY = rayHit.getPos().y - neighbor.getY();
                if (wantTopHalf && relY <= 0.5) continue;
                if (!wantTopHalf && relY >= 0.5) continue;
            }

            return new PlacePlan(rayHit, yaw, pitch);
        }

        if (ALLOW_AIR_PLACE) {
            Vec3d center = Vec3d.ofCenter(pos);
            if (eyePos.squaredDistanceTo(center) <= REACH * REACH) {
                float[] rawRot = computeYawPitch(eyePos, center);
                float[] snapped = snapToGcd(client, player, rawRot[0], rawRot[1]);
                return new PlacePlan(new BlockHitResult(center, Direction.UP, pos, false), snapped[0], snapped[1]);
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
