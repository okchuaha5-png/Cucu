package com.autoprinter;

import net.minecraft.block.AbstractFurnaceBlock;
import net.minecraft.block.AbstractRedstoneGateBlock;
import net.minecraft.block.AbstractTorchBlock;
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
import net.minecraft.block.WallRedstoneTorchBlock;
import net.minecraft.block.WallTorchBlock;
import net.minecraft.block.enums.BlockFace;
import net.minecraft.block.enums.BlockHalf;
import net.minecraft.block.enums.SlabType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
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
    public static boolean EASY_PLACE = true;        // BẬT = Easy Place chuẩn DonutSMP / GrimAC (0% flag)
    public static boolean FORCE_ORIENTATION = true; // BẬT = Khóa đúng hướng Piston, Observer, Stairs, Slab, Hopper...
    public static boolean SEND_ROTATION = true;     // Dùng khi TẮT Easy Place (Auto Printer chơi đơn)
    public static boolean ALLOW_AIR_PLACE = false;
    public static boolean SHOW_VISUALS = true;

    private static boolean enabled = false;
    private static int delayCounter = 0;
    private static SchematicData currentSchematic = null;
    private static BlockPos origin = null;

    // Góc xoay thực tế server đang giữ (cập nhật đúng lúc sendMovementPackets)
    private static float serverYaw = 0.0f;
    private static float serverPitch = 0.0f;
    private static boolean hasServerRotation = false;

    // Dùng riêng cho Auto Printer (khi EASY_PLACE = false)
    private static BlockPos pendingPos = null;
    private static BlockHitResult pendingHit = null;
    private static float silentYaw = 0.0f;
    private static float silentPitch = 0.0f;

    // Preview ô đang ngắm trong Easy Place
    private static BlockPos easyPlacePreviewPos = null;
    private static boolean easyPlacePreviewReady = false;
    private static String lastActionBarHint = "";
    private static int hintRefreshTicks = 0;

    private record PlacePlan(BlockHitResult hit, float yaw, float pitch) {}
    private record EasyCheck(boolean ready, int hotbarSlot, String hint) {}

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
        if (!value) {
            clearPending();
            easyPlacePreviewPos = null;
            easyPlacePreviewReady = false;
            lastActionBarHint = "";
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

    public static void recordServerRotation(float yaw, float pitch) {
        serverYaw = yaw;
        serverPitch = pitch;
        hasServerRotation = true;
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
        pendingPos = null;
        pendingHit = null;
    }

    /**
     * EASY PLACE CHUẨN DONUTSMP / GRIMAC:
     * Đối chiếu cả góc hiện tại lẫn góc server vừa nhận để tránh đặt ngược khi vẩy camera nhanh.
     */
    public static boolean onEasyPlaceUse(MinecraftClient client) {
        if (!enabled || !EASY_PLACE || currentSchematic == null || origin == null) {
            return false;
        }
        if (client.player == null || client.world == null || client.interactionManager == null) {
            return false;
        }
        if (client.currentScreen != null || client.interactionManager.isBreakingBlock()) {
            return false;
        }

        if (!(client.crosshairTarget instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            return false;
        }

        ClientPlayerEntity player = client.player;
        World world = client.world;

        BlockPos targetPos = resolveCrosshairTargetPos(world, hit);
        BlockState expected = currentSchematic.getBlockStateAt(targetPos.subtract(origin));
        if (expected == null || expected.getBlock().asItem() == Items.AIR) {
            return false;
        }

        BlockState currentState = world.getBlockState(targetPos);
        if (currentState.isOf(expected.getBlock()) && !isCompletingDoubleSlab(currentState, expected)) {
            return false;
        }

        EasyCheck check = evaluateEasyPlace(world, player, hit, targetPos, expected);
        if (!check.ready()) {
            if (check.hint() != null && !check.hint().isEmpty()) {
                player.sendMessage(Text.literal(check.hint()), true);
                lastActionBarHint = check.hint();
            }
            return true;
        }

        player.getInventory().selectedSlot = check.hotbarSlot();
        return false;
    }

    public static boolean onBeforeSendMovement(ClientPlayerEntity player) {
        if (!enabled || EASY_PLACE || !SEND_ROTATION || currentSchematic == null || origin == null) {
            return false;
        }
        if (pendingPos != null || delayCounter > 0) {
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

            PlacePlan plan = findAutoPlacePlan(client, world, player, pos, expected);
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
            clearPending();
            updateEasyPlacePreview(client, world, player);
            return;
        }

        easyPlacePreviewPos = null;
        easyPlacePreviewReady = false;

        if (pendingPos != null && pendingHit != null) {
            BlockPos pos = pendingPos;
            BlockHitResult hit = pendingHit;
            float yaw = silentYaw;
            float pitch = silentPitch;
            clearPending();

            if (isValidAutoCandidate(world, player, pos)) {
                BlockState expected = currentSchematic.getBlockStateAt(pos.subtract(origin));
                if (expected != null) {
                    int slot = findHotbarSlot(player, expected.getBlock().asItem());
                    if (slot != -1) {
                        player.getInventory().selectedSlot = slot;
                        float savedYaw = player.getYaw();
                        float savedPitch = player.getPitch();
                        try {
                            player.setYaw(yaw);
                            player.setPitch(pitch);
                            ActionResult res = client.interactionManager.interactBlock(player, Hand.MAIN_HAND, hit);
                            if (res.isAccepted()) {
                                player.swingHand(Hand.MAIN_HAND);
                                delayCounter = TICK_DELAY;
                            }
                        } finally {
                            player.setYaw(savedYaw);
                            player.setPitch(savedPitch);
                        }
                    }
                }
            }
            return;
        }

        if (delayCounter > 0) {
            delayCounter--;
            return;
        }

        if (!SEND_ROTATION) {
            List<BlockPos> candidates = scanCandidates(world, player);
            int placed = 0;
            for (BlockPos pos : candidates) {
                if (placed >= BLOCKS_PER_TICK) break;

                BlockState expected = currentSchematic.getBlockStateAt(pos.subtract(origin));
                if (expected == null) continue;

                PlacePlan plan = findAutoPlacePlan(client, world, player, pos, expected);
                if (plan == null) continue;

                int slot = findHotbarSlot(player, expected.getBlock().asItem());
                if (slot == -1) continue;

                player.getInventory().selectedSlot = slot;
                ActionResult res = client.interactionManager.interactBlock(player, Hand.MAIN_HAND, plan.hit());
                if (res.isAccepted()) {
                    player.swingHand(Hand.MAIN_HAND);
                    placed++;
                }
            }
            if (placed > 0) {
                delayCounter = TICK_DELAY;
            }
        }
    }

    private static void updateEasyPlacePreview(MinecraftClient client, World world, ClientPlayerEntity player) {
        if (!(client.crosshairTarget instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            easyPlacePreviewPos = null;
            easyPlacePreviewReady = false;
            lastActionBarHint = "";
            return;
        }

        BlockPos targetPos = resolveCrosshairTargetPos(world, hit);
        BlockState expected = currentSchematic.getBlockStateAt(targetPos.subtract(origin));
        if (expected == null || expected.getBlock().asItem() == Items.AIR) {
            easyPlacePreviewPos = null;
            easyPlacePreviewReady = false;
            lastActionBarHint = "";
            return;
        }

        BlockState currentState = world.getBlockState(targetPos);
        if (currentState.isOf(expected.getBlock()) && !isCompletingDoubleSlab(currentState, expected)) {
            easyPlacePreviewPos = null;
            easyPlacePreviewReady = false;
            lastActionBarHint = "";
            return;
        }

        EasyCheck check = evaluateEasyPlace(world, player, hit, targetPos, expected);
        easyPlacePreviewPos = targetPos;
        easyPlacePreviewReady = check.ready();

        String blockName = expected.getBlock().getName().getString();
        String dirTag = "";
        if (expected.contains(Properties.FACING)) {
            dirTag = " §7(" + dirToVietnamese(expected.get(Properties.FACING)) + ")";
        } else if (expected.contains(Properties.HORIZONTAL_FACING)) {
            dirTag = " §7(" + dirToVietnamese(expected.get(Properties.HORIZONTAL_FACING)) + ")";
        }
        String msg = check.ready() ? ("§a[EasyPlace] Đặt: §f" + blockName + dirTag) : check.hint();

        hintRefreshTicks++;
        if (msg != null && (!msg.equals(lastActionBarHint) || hintRefreshTicks >= 15)) {
            player.sendMessage(Text.literal(msg), true);
            lastActionBarHint = msg;
            hintRefreshTicks = 0;
        }
    }

    private static BlockPos resolveCrosshairTargetPos(World world, BlockHitResult hit) {
        BlockPos clickedPos = hit.getBlockPos();
        BlockState clickedState = world.getBlockState(clickedPos);

        BlockState expectedAtClicked = currentSchematic.getBlockStateAt(clickedPos.subtract(origin));
        if (expectedAtClicked != null && isCompletingDoubleSlab(clickedState, expectedAtClicked)) {
            SlabType curType = clickedState.get(Properties.SLAB_TYPE);
            if ((curType == SlabType.BOTTOM && hit.getSide() == Direction.UP)
                    || (curType == SlabType.TOP && hit.getSide() == Direction.DOWN)) {
                return clickedPos;
            }
        }

        if (clickedState.isReplaceable()) {
            return clickedPos;
        }

        return clickedPos.offset(hit.getSide());
    }

    private static BlockState simulatePlacement(ClientPlayerEntity player, BlockHitResult hit,
                                                ItemStack stack, Block expectedBlock, float yaw, float pitch) {
        float savedYaw = player.getYaw();
        float savedPitch = player.getPitch();
        try {
            player.setYaw(yaw);
            player.setPitch(pitch);
            ItemPlacementContext ctx = new ItemPlacementContext(player, Hand.MAIN_HAND, stack, hit);
            return expectedBlock.getPlacementState(ctx);
        } finally {
            player.setYaw(savedYaw);
            player.setPitch(savedPitch);
        }
    }

    private static EasyCheck evaluateEasyPlace(World world, ClientPlayerEntity player,
                                               BlockHitResult hit, BlockPos targetPos, BlockState expected) {
        String blockName = expected.getBlock().getName().getString();

        BlockState clickedState = world.getBlockState(hit.getBlockPos());
        if (!player.isSneaking() && isInteractiveBlock(clickedState)) {
            String supportName = clickedState.getBlock().getName().getString();
            return new EasyCheck(false, -1, "§e[EasyPlace] Giữ Shift (ngồi) để đặt lên §f" + supportName);
        }

        Item requiredItem = expected.getBlock().asItem();
        int hotbarSlot = findHotbarSlot(player, requiredItem);
        if (hotbarSlot == -1) {
            if (hasItemInMainInventory(player, requiredItem)) {
                return new EasyCheck(false, -1, "§e[EasyPlace] Kéo xuống Hotbar: §f" + blockName);
            }
            return new EasyCheck(false, -1, "§c[EasyPlace] Thiếu block: §f" + blockName);
        }

        BlockState currentState = world.getBlockState(targetPos);
        boolean completingDoubleSlab = isCompletingDoubleSlab(currentState, expected);
        if (!completingDoubleSlab && !currentState.isReplaceable()) {
            return new EasyCheck(false, -1, "§c[EasyPlace] Ô đang bị vướng block khác");
        }

        ItemStack stack = player.getInventory().getStack(hotbarSlot);

        if (FORCE_ORIENTATION && expected.getBlock() instanceof AbstractTorchBlock) {
            boolean wantWallTorch = (expected.getBlock() instanceof WallTorchBlock)
                    || (expected.getBlock() instanceof WallRedstoneTorchBlock);
            if (wantWallTorch) {
                Direction wantFace = expected.get(Properties.HORIZONTAL_FACING);
                if (hit.getSide() != wantFace) {
                    return new EasyCheck(false, -1,
                            "§e[" + blockName + "] Bấm vào mặt tường hướng " + dirToVietnamese(wantFace));
                }
            } else if (hit.getSide() != Direction.UP && !clickedState.isReplaceable()) {
                return new EasyCheck(false, -1, "§e[" + blockName + "] Bấm vào mặt TRÊN của block dưới");
            }
        }

        // 1. Mô phỏng theo góc nhìn hiện tại ở client
        BlockState predictedClient = simulatePlacement(player, hit, stack, expected.getBlock(),
                player.getYaw(), player.getPitch());
        if (predictedClient == null || !predictedClient.canPlaceAt(world, targetPos)) {
            return new EasyCheck(false, -1, "§e[EasyPlace] Chưa đặt được §f" + blockName + " §elên mặt này");
        }

        VoxelShape colShape = predictedClient.getCollisionShape(world, targetPos);
        if (!colShape.isEmpty() && player.getBoundingBox().intersects(colShape.getBoundingBox().offset(targetPos))) {
            return new EasyCheck(false, -1, "§e[EasyPlace] Lùi nhẹ ra để đặt §f" + blockName);
        }

        if (FORCE_ORIENTATION) {
            if (!matchesPlacementProperties(currentState, predictedClient, expected)) {
                return new EasyCheck(false, -1, buildOrientationHint(expected, predictedClient, blockName));
            }

            // 2. Mô phỏng lại theo đúng góc nhìn SERVER đang giữ (chống đặt ngược khi vừa vẩy camera xong bấm liền)
            if (hasServerRotation) {
                BlockState predictedServer = simulatePlacement(player, hit, stack, expected.getBlock(),
                        serverYaw, serverPitch);
                if (predictedServer == null || !matchesPlacementProperties(currentState, predictedServer, expected)) {
                    return new EasyCheck(false, -1, "§e[" + blockName + "] Đang đồng bộ góc nhìn... giữ im 1 nhịp");
                }
            }
        }

        return new EasyCheck(true, hotbarSlot, "");
    }

    private static boolean matchesPlacementProperties(BlockState currentState, BlockState predicted, BlockState expected) {
        if (!predicted.isOf(expected.getBlock())) {
            return false;
        }
        if (expected.contains(Properties.FACING) && predicted.contains(Properties.FACING)) {
            if (predicted.get(Properties.FACING) != expected.get(Properties.FACING)) return false;
        }
        if (expected.contains(Properties.HORIZONTAL_FACING) && predicted.contains(Properties.HORIZONTAL_FACING)) {
            if (predicted.get(Properties.HORIZONTAL_FACING) != expected.get(Properties.HORIZONTAL_FACING)) return false;
        }
        if (expected.contains(Properties.HOPPER_FACING) && predicted.contains(Properties.HOPPER_FACING)) {
            if (predicted.get(Properties.HOPPER_FACING) != expected.get(Properties.HOPPER_FACING)) return false;
        }
        if (expected.contains(Properties.AXIS) && predicted.contains(Properties.AXIS)) {
            if (predicted.get(Properties.AXIS) != expected.get(Properties.AXIS)) return false;
        }
        if (expected.contains(Properties.BLOCK_HALF) && predicted.contains(Properties.BLOCK_HALF)) {
            if (predicted.get(Properties.BLOCK_HALF) != expected.get(Properties.BLOCK_HALF)) return false;
        }
        if (expected.contains(Properties.BLOCK_FACE) && predicted.contains(Properties.BLOCK_FACE)) {
            if (predicted.get(Properties.BLOCK_FACE) != expected.get(Properties.BLOCK_FACE)) return false;
        }
        if (expected.contains(Properties.SLAB_TYPE) && predicted.contains(Properties.SLAB_TYPE)) {
            SlabType expType = expected.get(Properties.SLAB_TYPE);
            SlabType predType = predicted.get(Properties.SLAB_TYPE);
            if (expType == SlabType.DOUBLE) {
                if (currentState.isOf(expected.getBlock()) && predType != SlabType.DOUBLE) {
                    return false;
                }
            } else if (predType != expType) {
                return false;
            }
        }
        return true;
    }

    private static String buildOrientationHint(BlockState expected, BlockState predicted, String blockName) {
        Block block = expected.getBlock();

        if (expected.contains(Properties.HOPPER_FACING)
                && predicted.get(Properties.HOPPER_FACING) != expected.get(Properties.HOPPER_FACING)) {
            Direction hf = expected.get(Properties.HOPPER_FACING);
            if (hf == Direction.DOWN) {
                return "§e[" + blockName + "] Bấm mặt TRÊN/DƯỚI để phễu chĩa xuống";
            }
            return "§e[" + blockName + "] Bấm block ở phía " + dirToVietnamese(hf) + " để gắn vòi phễu";
        }

        if (expected.contains(Properties.SLAB_TYPE)
                && expected.get(Properties.SLAB_TYPE) != SlabType.DOUBLE
                && predicted.get(Properties.SLAB_TYPE) != expected.get(Properties.SLAB_TYPE)) {
            boolean top = expected.get(Properties.SLAB_TYPE) == SlabType.TOP;
            return "§e[" + blockName + "] Chĩa tâm vào " + (top ? "NỬA TRÊN" : "NỬA DƯỚI") + " của mặt block";
        }

        if (expected.contains(Properties.BLOCK_HALF)
                && predicted.get(Properties.BLOCK_HALF) != expected.get(Properties.BLOCK_HALF)) {
            boolean top = expected.get(Properties.BLOCK_HALF) == BlockHalf.TOP;
            return "§e[" + blockName + "] Chĩa tâm vào " + (top ? "NỬA TRÊN" : "NỬA DƯỚI") + " của mặt block";
        }

        if (expected.contains(Properties.AXIS)
                && predicted.get(Properties.AXIS) != expected.get(Properties.AXIS)) {
            Direction.Axis axis = expected.get(Properties.AXIS);
            String axisHint = switch (axis) {
                case Y -> "mặt TRÊN/DƯỚI (đứng)";
                case X -> "mặt ĐÔNG/TÂY (ngang X)";
                case Z -> "mặt BẮC/NAM (ngang Z)";
            };
            return "§e[" + blockName + "] Bấm vào " + axisHint;
        }

        if (expected.contains(Properties.BLOCK_FACE)
                && predicted.get(Properties.BLOCK_FACE) != expected.get(Properties.BLOCK_FACE)) {
            BlockFace face = expected.get(Properties.BLOCK_FACE);
            String faceHint = switch (face) {
                case FLOOR -> "mặt SÀN";
                case CEILING -> "mặt TRẦN";
                case WALL -> "mặt TƯỜNG";
            };
            return "§e[" + blockName + "] Cần gắn lên " + faceHint;
        }

        if (expected.contains(Properties.FACING)
                && predicted.get(Properties.FACING) != expected.get(Properties.FACING)) {
            Direction expFacing = expected.get(Properties.FACING);
            Direction curFacing = predicted.get(Properties.FACING);
            if (block instanceof EndRodBlock || block instanceof LightningRodBlock || block instanceof ShulkerBoxBlock) {
                return "§e[" + blockName + "] Cần: " + dirToVietnamese(expFacing)
                        + " (đang: " + dirToVietnamese(curFacing) + ") -> Bấm mặt " + dirToVietnamese(expFacing);
            }
            Direction needLook = (block instanceof ObserverBlock) ? expFacing : expFacing.getOpposite();
            return "§e[" + blockName + "] Cần: " + dirToVietnamese(expFacing)
                    + " (đang: " + dirToVietnamese(curFacing) + ") -> " + lookHintToVietnamese(needLook);
        }

        if (expected.contains(Properties.HORIZONTAL_FACING)
                && predicted.get(Properties.HORIZONTAL_FACING) != expected.get(Properties.HORIZONTAL_FACING)) {
            Direction expFacing = expected.get(Properties.HORIZONTAL_FACING);
            Direction curFacing = predicted.get(Properties.HORIZONTAL_FACING);
            if (block instanceof LadderBlock || block instanceof TripwireHookBlock) {
                return "§e[" + blockName + "] Cần: " + dirToVietnamese(expFacing) + " -> Bấm mặt tường hướng đó";
            }
            Direction needLook;
            if (block instanceof StairsBlock || block instanceof DoorBlock || block instanceof FenceGateBlock) {
                needLook = expFacing;
            } else if (block instanceof AnvilBlock) {
                needLook = expFacing.rotateYCounterclockwise();
            } else {
                needLook = expFacing.getOpposite();
            }
            return "§e[" + blockName + "] Cần: " + dirToVietnamese(expFacing)
                    + " (đang: " + dirToVietnamese(curFacing) + ") -> " + lookHintToVietnamese(needLook);
        }

        return "§e[" + blockName + "] Đổi góc nhìn hoặc mặt bấm để đặt đúng hướng";
    }

    private static String lookHintToVietnamese(Direction lookDir) {
        return switch (lookDir) {
            case UP    -> "Đứng thấp hơn & nhìn LÊN";
            case DOWN  -> "Đứng cao hơn & nhìn XUỐNG";
            case NORTH -> "Nhìn hướng BẮC (-Z)";
            case SOUTH -> "Nhìn hướng NAM (+Z)";
            case EAST  -> "Nhìn hướng ĐÔNG (+X)";
            case WEST  -> "Nhìn hướng TÂY (-X)";
        };
    }

    private static String dirToVietnamese(Direction dir) {
        return switch (dir) {
            case UP    -> "TRÊN";
            case DOWN  -> "DƯỚI";
            case NORTH -> "BẮC";
            case SOUTH -> "NAM";
            case EAST  -> "ĐÔNG";
            case WEST  -> "TÂY";
        };
    }

    private static int findHotbarSlot(ClientPlayerEntity player, Item item) {
        PlayerInventory inv = player.getInventory();
        for (int slot = 0; slot < 9; slot++) {
            if (inv.getStack(slot).isOf(item)) {
                return slot;
            }
        }
        return -1;
    }

    private static boolean hasItemInMainInventory(ClientPlayerEntity player, Item item) {
        PlayerInventory inv = player.getInventory();
        for (int slot = 9; slot < 36; slot++) {
            if (inv.getStack(slot).isOf(item)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isInteractiveBlock(BlockState state) {
        if (state.hasBlockEntity()) return true;
        Block b = state.getBlock();
        return b instanceof AbstractRedstoneGateBlock
                || b instanceof AbstractFurnaceBlock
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

    // ==================== AUTO PRINTER (CHỈ CHẠY KHI TẮT EASY PLACE) ====================

    private static List<BlockPos> scanCandidates(World world, ClientPlayerEntity player) {
        int range = MathHelper.ceil(REACH);
        int centerX = player.getBlockX();
        int centerY = player.getBlockY();
        int centerZ = player.getBlockZ();

        List<BlockPos> candidates = new ArrayList<>();
        for (int dy = -range; dy <= range; dy++) {
            for (int dx = -range; dx <= range; dx++) {
                for (int dz = -range; dz <= range; dz++) {
                    BlockPos worldPos = new BlockPos(centerX + dx, centerY + dy, centerZ + dz);
                    if (!isValidAutoCandidate(world, player, worldPos)) continue;

                    BlockState expected = currentSchematic.getBlockStateAt(worldPos.subtract(origin));
                    if (expected == null || findHotbarSlot(player, expected.getBlock().asItem()) == -1) continue;
                    candidates.add(worldPos);
                }
            }
        }

        candidates.sort(Comparator
                .comparingInt(BlockPos::getY)
                .thenComparingDouble(pos -> pos.getSquaredDistance(player.getPos())));
        return candidates;
    }

    private static boolean isValidAutoCandidate(World world, ClientPlayerEntity player, BlockPos worldPos) {
        BlockState expectedState = currentSchematic.getBlockStateAt(worldPos.subtract(origin));
        if (expectedState == null || expectedState.getBlock().asItem() == Items.AIR) return false;

        if (player.getEyePos().squaredDistanceTo(Vec3d.ofCenter(worldPos)) > (REACH + 0.5) * (REACH + 0.5)) {
            return false;
        }

        BlockState currentState = world.getBlockState(worldPos);
        if (currentState.isOf(expectedState.getBlock()) || !currentState.isReplaceable()) return false;
        if (!expectedState.canPlaceAt(world, worldPos)) return false;

        VoxelShape colShape = expectedState.getCollisionShape(world, worldPos);
        return colShape.isEmpty() || !player.getBoundingBox().intersects(colShape.getBoundingBox().offset(worldPos));
    }

    private static Direction getRequiredLookDirection(BlockState state) {
        Block block = state.getBlock();
        if (block instanceof EndRodBlock || block instanceof LightningRodBlock
                || block instanceof ShulkerBoxBlock || block instanceof WallTorchBlock
                || block instanceof LadderBlock || block instanceof TripwireHookBlock) {
            return null;
        }
        if (block instanceof WallMountedBlock && state.contains(Properties.BLOCK_FACE)) {
            if (state.get(Properties.BLOCK_FACE) == BlockFace.WALL) return null;
            if (state.contains(Properties.HORIZONTAL_FACING)) return state.get(Properties.HORIZONTAL_FACING);
        }
        if (state.contains(Properties.FACING)) {
            Direction facing = state.get(Properties.FACING);
            return (block instanceof ObserverBlock) ? facing : facing.getOpposite();
        }
        if (state.contains(Properties.HORIZONTAL_FACING)) {
            Direction facing = state.get(Properties.HORIZONTAL_FACING);
            if (block instanceof StairsBlock || block instanceof DoorBlock || block instanceof FenceGateBlock) {
                return facing;
            }
            if (block instanceof AnvilBlock) return facing.rotateYCounterclockwise();
            return facing.getOpposite();
        }
        return null;
    }

    private static PlacePlan findAutoPlacePlan(MinecraftClient client, World world, ClientPlayerEntity player,
                                               BlockPos pos, BlockState expectedState) {
        Vec3d eyePos = player.getEyePos();
        BlockState currentState = world.getBlockState(pos);
        int slot = findHotbarSlot(player, expectedState.getBlock().asItem());
        if (slot == -1) return null;
        ItemStack stack = player.getInventory().getStack(slot);
        Direction reqLook = getRequiredLookDirection(expectedState);

        Direction[] order = {
                Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP
        };

        PlacePlan forcedFallback = null;

        for (Direction dir : order) {
            BlockPos neighbor = pos.offset(dir);
            BlockState neighborState = world.getBlockState(neighbor);
            if (neighborState.isAir() || neighborState.isReplaceable()) continue;
            if (neighborState.getOutlineShape(world, neighbor).isEmpty()) continue;
            if (!player.isSneaking() && isInteractiveBlock(neighborState)) continue;

            Direction clickFace = dir.getOpposite();
            Vec3d normal = Vec3d.of(clickFace.getVector());
            Vec3d aimPoint = Vec3d.ofCenter(neighbor).add(normal.multiply(0.5));
            if (eyePos.squaredDistanceTo(aimPoint) > REACH * REACH) continue;
            if (eyePos.subtract(aimPoint).dotProduct(normal) <= 0.02) continue;

            BlockHitResult visHit = world.raycast(new RaycastContext(
                    eyePos,
                    aimPoint.subtract(normal.multiply(0.02)),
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

            float testYaw = SEND_ROTATION ? natSnapped[0] : player.getYaw();
            float testPitch = SEND_ROTATION ? natSnapped[1] : player.getPitch();

            BlockState predNat = simulatePlacement(player, placeHit, stack, expectedState.getBlock(), testYaw, testPitch);
            if (predNat != null && (!FORCE_ORIENTATION || matchesPlacementProperties(currentState, predNat, expectedState))) {
                return new PlacePlan(placeHit, testYaw, testPitch);
            }

            if (FORCE_ORIENTATION && SEND_ROTATION && reqLook != null && forcedFallback == null) {
                float[] forcedRot = computeForcedRotation(client, player, natSnapped[0], natSnapped[1], reqLook);
                BlockState predForced = simulatePlacement(player, placeHit, stack, expectedState.getBlock(),
                        forcedRot[0], forcedRot[1]);
                if (predForced != null && matchesPlacementProperties(currentState, predForced, expectedState)) {
                    forcedFallback = new PlacePlan(placeHit, forcedRot[0], forcedRot[1]);
                }
            }
        }

        if (forcedFallback != null) {
            return forcedFallback;
        }

        if (ALLOW_AIR_PLACE) {
            Vec3d center = Vec3d.ofCenter(pos);
            if (eyePos.squaredDistanceTo(center) <= REACH * REACH) {
                BlockHitResult airHit = new BlockHitResult(center, Direction.UP, pos, false);
                float[] rawRot = computeYawPitch(eyePos, center);
                float[] rot = (reqLook != null && FORCE_ORIENTATION && SEND_ROTATION)
                        ? computeForcedRotation(client, player, rawRot[0], rawRot[1], reqLook)
                        : snapToGcd(client, player, rawRot[0], rawRot[1]);
                BlockState predAir = simulatePlacement(player, airHit, stack, expectedState.getBlock(), rot[0], rot[1]);
                if (predAir != null && (!FORCE_ORIENTATION || matchesPlacementProperties(currentState, predAir, expectedState))) {
                    return new PlacePlan(airHit, rot[0], rot[1]);
                }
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
}
