package c_y.meknh_core.common.pipe;

import c_y.meknh_core.api.pipe.PipeBlock;
import mekanism.common.block.transmitter.BlockLargeTransmitter;
import mekanism.common.registries.MekanismBlockTypes;
import mekanism.common.registries.MekanismItems;
import mekanism.common.tile.transmitter.TileEntityMechanicalPipe;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * “mek 槽位”管道：直接继承 Mek 的大型机械管道方块。
 *
 * <p>方块状态、连接形状、PULL/PUSH/NONE、模型加载器来自 Mek；默认断开和九宫格连接配置
 * 由本模组接管。容量/速率由 {@code MechanicalPipeMixin} 从 {@link MekPipeDefinition} 注入。</p>
 */
public class MekPipeBlock extends BlockLargeTransmitter<TileEntityMechanicalPipe>
        implements MekPipeDefinitionHolder, PipeBlock {

    private final MekPipeDefinition definition;

    public MekPipeBlock(MekPipeDefinition definition) {
        super(MekanismBlockTypes.BASIC_MECHANICAL_PIPE);
        this.definition = definition;
    }

    @Override
    public MekPipeDefinition meknh_core$definition() {
        return this.definition;
    }

    @Override
    public TileEntityMechanicalPipe newBlockEntity(BlockPos pos, BlockState state) {
        return new TileEntityMechanicalPipe(BuiltInRegistries.BLOCK.wrapAsHolder(this), pos, state);
    }

    /**
     * 拿着配置器时把整个方块作为可瞄准区域，这样九宫格的六个方向都能点到。
     * 其余手持物仍使用 Mekanism 原本的管道细形状。
     */
    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (context.isHoldingItem(MekanismItems.CONFIGURATOR.value())) {
            return Shapes.block();
        }
        return super.getShape(state, level, pos, context);
    }

}
