package com.radaeli.easyblockpalettes.client;

import com.radaeli.easyblockpalettes.domain.Palette.BlockType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.*;

/** Main-thread structural classification; never uses the active level or ID naming conventions. */
public final class BlockClassifier {
  private BlockClassifier() {}

  public record Classification(BlockType type, String reason) {}

  public static Classification classify(Block block) {
    BlockType type =
        block instanceof SlabBlock
            ? BlockType.SLAB
            : block instanceof StairBlock
                ? BlockType.STAIRS
                : block instanceof FenceGateBlock
                    ? BlockType.FENCE_GATE
                    : block instanceof FenceBlock
                        ? BlockType.FENCE
                        : block instanceof WallBlock
                            ? BlockType.WALL
                            : block instanceof TrapDoorBlock
                                ? BlockType.TRAPDOOR
                                : block instanceof DoorBlock
                                    ? BlockType.DOOR
                                    : block instanceof IronBarsBlock ? BlockType.PANE : null;
    if (type != null) return new Classification(type, "class:" + block.getClass().getName());
    try {
      var state = block.defaultBlockState();
      boolean outlineCube =
          Block.isShapeFullBlock(state.getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
      boolean physicalVolume =
          !state.getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty();
      boolean cube = outlineCube && physicalVolume;
      return new Classification(
          cube ? BlockType.FULL_BLOCK : BlockType.OTHER,
          cube
              ? "default-shape:full-cube-with-collision"
              : !physicalVolume ? "default-shape:non-colliding" : "default-shape:other");
    } catch (RuntimeException e) {
      return new Classification(
          BlockType.OTHER, "classification-failure:" + e.getClass().getSimpleName());
    }
  }
}
