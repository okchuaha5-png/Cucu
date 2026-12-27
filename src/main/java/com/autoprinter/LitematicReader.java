package com.autoprinter;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtSizeTracker;
import net.minecraft.registry.Registries;
import net.minecraft.state.StateManager;
import net.minecraft.state.property.Property;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

public class LitematicReader {

    public static List<Path> listSchematicFiles(Path schematicsDir) throws IOException {
        if (!Files.exists(schematicsDir)) {
            Files.createDirectories(schematicsDir);
            return List.of();
        }
        try (Stream<Path> stream = Files.list(schematicsDir)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".litematic"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase()))
                    .toList();
        }
    }

    public static SchematicData load(Path file) throws IOException {
        NbtCompound root = NbtIo.readCompressed(file, NbtSizeTracker.ofUnlimitedBytes());
        NbtCompound regions = root.getCompound("Regions");

        Map<BlockPos, BlockState> rawBlocks = new HashMap<>();
        int globalMinX = Integer.MAX_VALUE;
        int globalMinY = Integer.MAX_VALUE;
        int globalMinZ = Integer.MAX_VALUE;
        int globalMaxX = Integer.MIN_VALUE;
        int globalMaxY = Integer.MIN_VALUE;
        int globalMaxZ = Integer.MIN_VALUE;

        for (String regionName : regions.getKeys()) {
            NbtCompound region = regions.getCompound(regionName);

            NbtCompound posTag = region.getCompound("Position");
            NbtCompound sizeTag = region.getCompound("Size");
            int posX = posTag.getInt("x");
            int posY = posTag.getInt("y");
            int posZ = posTag.getInt("z");
            int sizeX = sizeTag.getInt("x");
            int sizeY = sizeTag.getInt("y");
            int sizeZ = sizeTag.getInt("z");

            int minX = sizeX >= 0 ? posX : posX + sizeX + 1;
            int minY = sizeY >= 0 ? posY : posY + sizeY + 1;
            int minZ = sizeZ >= 0 ? posZ : posZ + sizeZ + 1;
            int absX = Math.abs(sizeX);
            int absY = Math.abs(sizeY);
            int absZ = Math.abs(sizeZ);

            NbtList paletteList = region.getList("BlockStatePalette", NbtElement.COMPOUND_TYPE);
            int paletteSize = paletteList.size();
            if (paletteSize == 0 || absX == 0 || absY == 0 || absZ == 0) {
                continue;
            }

            BlockState[] palette = new BlockState[paletteSize];
            for (int i = 0; i < paletteSize; i++) {
                NbtCompound entry = paletteList.getCompound(i);
                String blockName = entry.getString("Name");
                Identifier id = Identifier.tryParse(blockName);
                Block block = (id != null) ? Registries.BLOCK.get(id) : Blocks.AIR;
                BlockState state = block.getDefaultState();

                if (entry.contains("Properties", NbtElement.COMPOUND_TYPE)) {
                    NbtCompound props = entry.getCompound("Properties");
                    StateManager<Block, BlockState> stateManager = block.getStateManager();
                    for (String key : props.getKeys()) {
                        Property<?> prop = stateManager.getProperty(key);
                        if (prop != null) {
                            state = applyProperty(state, prop, props.getString(key));
                        }
                    }
                }
                palette[i] = state;
            }

            long[] blockStates = region.getLongArray("BlockStates");
            int bitsPerEntry = Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, paletteSize - 1)));
            long mask = (1L << bitsPerEntry) - 1L;

            for (int ly = 0; ly < absY; ly++) {
                for (int lz = 0; lz < absZ; lz++) {
                    for (int lx = 0; lx < absX; lx++) {
                        long index = ((long) ly * absZ + lz) * absX + lx;
                        long startBit = index * bitsPerEntry;
                        int startLong = (int) (startBit >>> 6);
                        int endLong = (int) ((startBit + bitsPerEntry - 1) >>> 6);
                        int bitOffset = (int) (startBit & 63);

                        if (endLong >= blockStates.length) {
                            continue;
                        }

                        int paletteIndex;
                        if (startLong == endLong) {
                            paletteIndex = (int) ((blockStates[startLong] >>> bitOffset) & mask);
                        } else {
                            int bitsInFirst = 64 - bitOffset;
                            paletteIndex = (int) (((blockStates[startLong] >>> bitOffset)
                                    | (blockStates[endLong] << bitsInFirst)) & mask);
                        }

                        if (paletteIndex < 0 || paletteIndex >= paletteSize) {
                            continue;
                        }

                        BlockState state = palette[paletteIndex];
                        if (state.isAir()) {
                            continue;
                        }

                        int wx = minX + lx;
                        int wy = minY + ly;
                        int wz = minZ + lz;
                        rawBlocks.put(new BlockPos(wx, wy, wz), state);

                        if (wx < globalMinX) globalMinX = wx;
                        if (wy < globalMinY) globalMinY = wy;
                        if (wz < globalMinZ) globalMinZ = wz;
                        if (wx > globalMaxX) globalMaxX = wx;
                        if (wy > globalMaxY) globalMaxY = wy;
                        if (wz > globalMaxZ) globalMaxZ = wz;
                    }
                }
            }
        }

        String name = file.getFileName().toString();
        if (rawBlocks.isEmpty()) {
            return new SchematicData(name, Map.of(), 0, 0, 0);
        }

        Map<BlockPos, BlockState> normalized = new HashMap<>(rawBlocks.size());
        for (Map.Entry<BlockPos, BlockState> entry : rawBlocks.entrySet()) {
            BlockPos p = entry.getKey();
            normalized.put(
                    new BlockPos(p.getX() - globalMinX, p.getY() - globalMinY, p.getZ() - globalMinZ),
                    entry.getValue()
            );
        }

        return new SchematicData(
                name,
                normalized,
                globalMaxX - globalMinX + 1,
                globalMaxY - globalMinY + 1,
                globalMaxZ - globalMinZ + 1
        );
    }

    private static <T extends Comparable<T>> BlockState applyProperty(BlockState state, Property<T> property, String value) {
        Optional<T> parsed = property.parse(value);
        return parsed.map(t -> state.with(property, t)).orElse(state);
    }
}
