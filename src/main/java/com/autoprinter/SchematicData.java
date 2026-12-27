package com.autoprinter;

import net.minecraft.block.Block;
import net.minecraft.util.math.BlockPos;

import java.util.Map;

public class SchematicData {
    private final String name;
    private final Map<BlockPos, Block> blocks;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;

    public SchematicData(String name, Map<BlockPos, Block> blocks, int sizeX, int sizeY, int sizeZ) {
        this.name = name;
        this.blocks = blocks;
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
    }

    public String getName() {
        return name;
    }

    public Block getBlockAt(BlockPos relPos) {
        return blocks.get(relPos);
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
