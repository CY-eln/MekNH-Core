package c_y.meknh_core.common.hull;

import c_y.meknh_core.common.data.voltage.VoltageTier;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

/**
 * 机器外壳（machine hull）：{@code ulv_machine_hull} ~ {@code iv_machine_hull}。
 *
 * <p>它不是仓室，也不参与多方块结构：只是一个带内部 FE 缓存的方块，
 * 定位是仓室的原材料（用来合成仓室），外观与同级的能源输出仓一致。</p>
 *
 * <p>朝向语义与仓室相同：{@link #FACING} 那一面画能量覆盖层；
 * 手持 Mek 配置器的「旋转」模式潜行右键任意面即可换面（见
 * {@code WrenchInteractions}）。</p>
 */
public class MachineHullBlock extends Block implements EntityBlock {

    /**
     * 能量覆盖层所在面；6 个方向都可能，模型按此属性旋转。
     */
    public static final DirectionProperty FACING = BlockStateProperties.FACING;

    /**
     * 内部 FE 缓存的基础值：ULV 128，每升一级 ×4。
     */
    private static final int CAPACITY_BASE = 128;

    private final VoltageTier tier;

    public MachineHullBlock(VoltageTier tier, Properties properties) {
        super(properties);
        this.tier = tier;
        this.registerDefaultState(this.stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    /**
     * 该外壳的电压等级。
     */
    public VoltageTier tier() {
        return this.tier;
    }

    /**
     * 内部 FE 缓存：ULV 128，每级 ×4（LV 512、MV 2048、HV 8192、EV 32768、IV 131072）。
     */
    public static int capacity(VoltageTier tier) {
        return CAPACITY_BASE << (2 * tier.level());
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        // 放置时朝向玩家（与仓室一致），不贴上下。
        return this.defaultBlockState()
                .setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.setValue(FACING, mirror.mirror(state.getValue(FACING)));
    }

    @Override
    protected MapCodec<? extends Block> codec() {
        return simpleCodec(properties -> new MachineHullBlock(this.tier, properties));
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new MachineHullBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                  BlockEntityType<T> type) {
        return level.isClientSide ? null : (lvl, pos, st, be) -> {
            if (be instanceof MachineHullBlockEntity hull) {
                hull.tick();
            }
        };
    }

    /**
     * 空手右键打开外壳 GUI（与能源仓同样的界面，去掉安全 Tab）。
     */
    @Override
    public InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                            BlockHitResult hit) {
        if (!level.isClientSide
                && player instanceof net.minecraft.server.level.ServerPlayer serverPlayer
                && level.getBlockEntity(pos) instanceof MachineHullBlockEntity hull) {
            serverPlayer.openMenu(new net.minecraft.world.SimpleMenuProvider(
                    (id, inventory, p) -> new c_y.meknh_core.common.gui.menu.MachineHullMenu(id, inventory, hull),
                    new ItemStack(this).getHoverName()), buf -> buf.writeBlockPos(pos));
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
