package com.example.autochop.path;

import com.example.autochop.AutoChopConfig;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.world.World;

import java.util.Set;

/** Query dunia untuk pathfinding. */
public final class NavGrid {
    private static final Set<Block> HAZARDS = Set.of(
            Blocks.LAVA, Blocks.FIRE, Blocks.SOUL_FIRE, Blocks.CACTUS, Blocks.MAGMA_BLOCK,
            Blocks.SWEET_BERRY_BUSH, Blocks.COBWEB, Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE,
            Blocks.WITHER_ROSE, Blocks.POWDER_SNOW, Blocks.POINTED_DRIPSTONE,
            Blocks.NETHER_PORTAL, Blocks.END_PORTAL);

    private static final int[][] CARD = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private final World world;
    /** true = daun dianggap bisa dilewati (nanti dihancurkan). false = daun dianggap dinding. */
    private final boolean leaves;

    public NavGrid(World world) {
        this(world, AutoChopConfig.breakLeaves);
    }

    public NavGrid(World world, boolean leaves) {
        this.world = world;
        this.leaves = leaves;
    }

    public boolean isHazard(BlockPos p) {
        BlockState s = world.getBlockState(p);
        return HAZARDS.contains(s.getBlock()) || s.getFluidState().isIn(FluidTags.LAVA);
    }

    public boolean isWater(BlockPos p) {
        return world.getFluidState(p).isIn(FluidTags.WATER);
    }

    /** Bisa dilewati badan (tanpa collision) dan tidak berbahaya. */
    public boolean passable(BlockPos p) {
        BlockState s = world.getBlockState(p);
        if (HAZARDS.contains(s.getBlock())) return false;
        if (s.getFluidState().isIn(FluidTags.LAVA)) return false;
        if (s.getCollisionShape(world, p).isEmpty()) return true;
        // daun dianggap bisa dilewati (nanti dihancurkan oleh PathFollower)
        return leaves && s.isIn(BlockTags.LEAVES);
    }

    public boolean isLeaf(BlockPos p) {
        return world.getBlockState(p).isIn(BlockTags.LEAVES);
    }

    /** Block penuh setinggi 1 yang bisa dipijak. */
    public boolean solidGround(BlockPos p) {
        BlockState s = world.getBlockState(p);
        if (HAZARDS.contains(s.getBlock())) return false;
        VoxelShape shape = s.getCollisionShape(world, p);
        return !shape.isEmpty() && shape.getMax(Direction.Axis.Y) >= 0.999;
    }

    /** Node valid: 2 block kosong dan (ada pijakan padat atau di air). */
    public boolean valid(BlockPos p) {
        if (!passable(p) || !passable(p.up())) return false;
        if (isWater(p)) return true;
        return solidGround(p.down());
    }

    public boolean nearHazard(BlockPos p) {
        for (int[] d : CARD) {
            BlockPos n = p.add(d[0], 0, d[1]);
            if (isHazard(n) || isHazard(n.up())) return true;
        }
        return false;
    }
}
