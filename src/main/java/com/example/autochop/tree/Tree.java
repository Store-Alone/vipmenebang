package com.example.autochop.tree;

import net.minecraft.block.Block;
import net.minecraft.util.math.BlockPos;

import java.util.List;

public final class Tree {
    public final BlockPos base;
    public final Block baseBlock;
    /** Terurut dari bawah ke atas. */
    public final List<BlockPos> logs;
    public int chopped;

    public Tree(BlockPos base, Block baseBlock, List<BlockPos> logs) {
        this.base = base;
        this.baseBlock = baseBlock;
        this.logs = logs;
    }
}
