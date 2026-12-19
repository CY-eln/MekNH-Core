package c_y.meknh_core.common.pipe;

import c_y.meknh_core.api.pipe.PipeBlock;
import mekanism.common.block.transmitter.BlockSmallTransmitter;
import mekanism.common.registries.MekanismBlockTypes;
import mekanism.common.registries.MekanismItems;
import mekanism.common.tile.transmitter.TileEntityUniversalCable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * FE 电缆：直接继承 Mek 小型通用线缆方块，模型和连接形状来自 Mek；
 * 默认断开、九宫格连接配置与 FE 电网由本模组接管。
 */
public class FeCableBlock extends BlockSmallTransmitter<TileEntityUniversalCable>
        implements FePipeDefinitionHolder, PipeBlock {

    private final FePipeDefinition definition;

    public FeCableBlock(FePipeDefinition definition) {
        super(MekanismBlockTypes.BASIC_UNIVERSAL_CABLE);
        this.definition = definition;
    }

    @Override
    public FePipeDefinition meknh_core$feDefinition() {
        return this.definition;
    }

    @Override
    public TileEntityUniversalCable newBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityUniversalCable(BuiltInRegistries.BLOCK.wrapAsHolder(this), pos, state);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (context.isHoldingItem(MekanismItems.CONFIGURATOR.value())) {
            return Shapes.block();
        }
        return super.getShape(state, level, pos, context);
    }

}
