package c_y.meknh_core.common.pipe;

import c_y.meknh_core.api.pipe.PipeConnections;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;

/**
 * 本模组管道的物品。
 *
 * <p>放置完成后直接把“被点击面相对的面”自动连接。相比在方块里记录放置上下文，
 * 这里能直接拿到 {@link BlockPlaceContext} 的点击面，不依赖线程局部状态。</p>
 */
public final class PipeBlockItem extends BlockItem {

    public PipeBlockItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult place(BlockPlaceContext context) {
        // BlockPlaceContext#getClickedPos() 返回的是实际放置位置（替换可替换方块时为被替换位置），
        // 不是被点击的基底方块位置；基底与放置位置的关系由 getClickedFace() 给出。
        BlockPos placedPos = context.getClickedPos();
        InteractionResult result = super.place(context);
        if (result.consumesAction()
                && !context.getLevel().isClientSide
                && context.getLevel().getBlockState(placedPos).getBlock() == this.getBlock()) {
            PipeConnections.connectOnPlacement(
                    context.getLevel(), placedPos, context.getClickedFace().getOpposite());
        }
        return result;
    }
}
