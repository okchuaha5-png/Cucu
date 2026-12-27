package com.autoprinter;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.util.math.BlockPos;

import java.util.Map;

public class SchematicData {
    private final String name;
    private final Map<BlockPos, BlockState> blocks;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;

    public SchematicData(String name, Map<BlockPos, BlockState> blocks, int sizeX, int sizeY, int sizeZ) {
        this.name = name;
        this.blocks = blocks;
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
    }

    public String getName() {
        return name;
    }

    public BlockState getBlockStateAt(BlockPos relPos) {
        return blocks.get(relPos);
    }

    public Block getBlockAt(BlockPos relPos) {
        BlockState state = blocks.get(relPos);
        return state != null ? state.getBlock() : null;
    }

    public int getTotalBlocks() {
        return blocks.size();
    }

    public int getSizeX() {
        return sizeX;
    }

    public int getSizeY() {
        return sizeY;
    }

    public int getSizeZ() {
        return sizeZ;
    }
}
