package com.autoprinter;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class PrinterEngine {
    public static double REACH = 4.5;
    public static int BLOCKS_PER_TICK = 4;
    public static int TICK_DELAY = 0;
    public static boolean SEND_ROTATION = true;
    public static boolean ALLOW_AIR_PLACE = false;
    public static boolean SHOW_VISUALS = true;

    private static boolean enabled = false;
    private static int delayCounter = 0;
    private static SchematicData currentSchematic = null;
    private static BlockPos origin = null;

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static SchematicData getCurrentSchematic() {
        return currentSchematic;
    }

    public static BlockPos getOrigin() {
        return origin;
    }

    public static void setOrigin(BlockPos pos) {
        origin = pos;
    }

    public static boolean loadSchematic(MinecraftClient client, Path file) {
        try {
            currentSchematic = LitematicReader.load(file);
            if (origin == null && client.player != null) {
                origin = client.player.getBlockPos();
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static void tick(MinecraftClient client) {
        if (!enabled || currentSchematic == null || origin == null) return;
        if (client.player == null || client.world == null || client.interactionManager == null) return;

        if (delayCounter > 0) {
            delayCounter--;
            return;
        }

        ClientPlayerEntity player = client.player;
        World world = client.world;
        Vec3d eyePos = player.getEyePos();
        int range = MathHelper.ceil(REACH);
        int centerX = player.getBlockX();
        int centerY = player.getBlockY();
        int centerZ = player.getBlockZ();

        List<BlockPos> candidates = new ArrayList<>();

        for (int dy = -range; dy <= range; dy++) {
            for (int dx = -range; dx <= range; dx++) {
                for (int dz = -range; dz <= range; dz++) {
                    BlockPos worldPos = new BlockPos(centerX + dx, centerY + dy, centerZ + dz);
                    Block expectedBlock = currentSchematic.getBlockAt(worldPos.subtract(origin));
                    if (expectedBlock == null) continue;

                    Item requiredItem = expectedBlock.asItem();
                    if (requiredItem == Items.AIR) continue;

                    if (eyePos.squaredDistanceTo(Vec3d.ofCenter(worldPos)) > REACH * REACH) continue;

                    BlockState currentState = world.getBlockState(worldPos);
                    if (currentState.isOf(expectedBlock) || !currentState.isReplaceable()) continue;

                    if (player.getBoundingBox().intersects(new Box(worldPos))) continue;

                    candidates.add(worldPos);
                }
            }
        }

        candidates.sort(Comparator
                .comparingInt(BlockPos::getY)
                .thenComparingDouble(pos -> pos.getSquaredDistance(player.getPos())));

        int placed = 0;
        for (BlockPos pos : candidates) {
            if (placed >= BLOCKS_PER_TICK) break;

            BlockHitResult hitResult = findPlaceTarget(world, pos);
            if (hitResult == null) continue;

            Block expectedBlock = currentSchematic.getBlockAt(pos.subtract(origin));
            if (expectedBlock == null) continue;

            if (!selectOrRefillItem(client, player, expectedBlock.asItem())) continue;

            if (SEND_ROTATION && client.getNetworkHandler() != null) {
                sendRotationPacket(client, player, hitResult.getPos());
            }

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

    private static BlockHitResult findPlaceTarget(World world, BlockPos pos) {
        for (Direction dir : Direction.values()) {
            BlockPos neighbor = pos.offset(dir);
            BlockState neighborState = world.getBlockState(neighbor);
            if (!neighborState.isAir() && !neighborState.isReplaceable()) {
                Direction clickFace = dir.getOpposite();
                Vec3d hitPos = Vec3d.ofCenter(neighbor)
                        .add(Vec3d.of(clickFace.getVector()).multiply(0.5));
                return new BlockHitResult(hitPos, clickFace, neighbor, false);
            }
        }

        if (ALLOW_AIR_PLACE) {
            return new BlockHitResult(Vec3d.ofCenter(pos), Direction.UP, pos, false);
        }
        return null;
    }

    private static boolean selectOrRefillItem(MinecraftClient client, ClientPlayerEntity player, Item item) {
        PlayerInventory inv = player.getInventory();

        for (int slot = 0; slot < 9; slot++) {
            if (inv.getStack(slot).isOf(item)) {
                if (inv.selectedSlot != slot) {
                    inv.selectedSlot = slot;
                    if (client.getNetworkHandler() != null) {
                        client.getNetworkHandler().sendPacket(new UpdateSelectedSlotC2SPacket(slot));
                    }
                }
                return true;
            }
        }

        if (client.interactionManager == null) return false;
        for (int invSlot = 9; invSlot < 36; invSlot++) {
            if (inv.getStack(invSlot).isOf(item)) {
                client.interactionManager.clickSlot(
                        player.playerScreenHandler.syncId,
                        invSlot,
                        inv.selectedSlot,
                        SlotActionType.SWAP,
                        player
                );
                return true;
            }
        }

        return false;
    }

    private static void sendRotationPacket(MinecraftClient client, ClientPlayerEntity player, Vec3d target) {
        Vec3d diff = target.subtract(player.getEyePos());
        double horizDist = Math.sqrt(diff.x * diff.x + diff.z * diff.z);
        float yaw = (float) (Math.toDegrees(Math.atan2(diff.z, diff.x)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(diff.y, horizDist));

        client.getNetworkHandler().sendPacket(new PlayerMoveC2SPacket.LookAndOnGround(
                yaw,
                MathHelper.clamp(pitch, -90.0f, 90.0f),
                player.isOnGround(),
                player.horizontalCollision
        ));
    }
}
