package c_y.meknh_core.api.tool;

import c_y.meknh_core.api.machine.MachineBlockEntity;
import c_y.meknh_core.api.multiblock.MultiblockControllerBlock;
import c_y.meknh_core.api.pipe.PipeConnections;
import c_y.meknh_core.common.generator.boiler.BoilerBlockEntity;
import c_y.meknh_core.common.machine.config.MachineConfigType;
import c_y.meknh_core.common.machine.config.SideMode;
import mekanism.common.item.ItemConfigurator;
import mekanism.common.item.ItemConfigurator.ConfiguratorMode;
import mekanism.common.lib.transmitter.ConnectionType;
import mekanism.common.registries.MekanismDataComponents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.MovingPistonBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.BlockHitResult;
import org.jetbrains.annotations.Nullable;

/**
 * 格雷风格工具九宫格的公共逻辑。
 *
 * <p>九宫格把被瞄准的方块面按 25% / 50% / 25% 切成 3×3 区域：中间是正对这一面，
 * 四条边是相对这一面的上/下/左/右，四个角都是背面。这个映射与格雷
 * {@code GTUtil.determineWrenchingSide} 一致，客户端渲染和服务端点击共用同一份。</p>
 *
 * <p>本模组只把九宫格用于 Mekanism 配置器：</p>
 * <ul>
 *     <li>{@code ROTATE}：全部格子代表目标朝向，右键（无需潜行）设置方块朝向；支持
 *     所有带 {@code FACING}/{@code HORIZONTAL_FACING}/{@code FACING_HOPPER} 属性的方块；</li>
 *     <li>{@code CONFIGURATE_ITEMS/FLUIDS/CHEMICALS/ENERGY}：格子代表对应传输类型的侧面配置，
 *     右键（无需潜行）切换到下一个状态；</li>
 *     <li>本项目管道：只绑定配置模式（物品/流体/化学品/能量/热）；Shift+右键切换
 *     断开/正常，普通右键切换抽出/输入；</li>
 *     <li>单方块蒸汽机器和三种单方块锅炉：{@code WRENCH} 模式普通右键设置排气面（Shift 仍保留拆卸）。</li>
 * </ul>
 */
public final class ToolGrid {

    private static final float SIDE_SPLIT_LOW = 0.25F;
    private static final float SIDE_SPLIT_HIGH = 0.75F;

    private ToolGrid() {
    }

    public static float splitLow() {
        return SIDE_SPLIT_LOW;
    }

    public static float splitHigh() {
        return SIDE_SPLIT_HIGH;
    }

    /**
     * 当前手持物是否是 Mekanism 配置器。
     */
    public static boolean isConfigurator(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof ItemConfigurator;
    }

    /**
     * 读取配置器当前模式；没有组件时与 Mekanism 默认值一样按「物品配置」处理。
     */
    public static ConfiguratorMode configuratorMode(ItemStack stack) {
        return stack.getOrDefault(MekanismDataComponents.CONFIGURATOR_MODE.get(),
                ConfiguratorMode.CONFIGURATE_ITEMS);
    }

    /**
     * 把配置器的模式映射成机器侧配置类型；不负责侧面配置的模式返回 {@code null}。
     */
    @Nullable
    public static MachineConfigType configType(@Nullable ConfiguratorMode mode) {
        if (mode == null) {
            return null;
        }
        return switch (mode) {
            case CONFIGURATE_ITEMS -> MachineConfigType.ITEM;
            case CONFIGURATE_FLUIDS -> MachineConfigType.FLUID;
            case CONFIGURATE_CHEMICALS -> MachineConfigType.CHEMICAL;
            case CONFIGURATE_ENERGY -> MachineConfigType.ENERGY;
            default -> null;
        };
    }

    /**
     * 从一次方块命中位置算出九宫格代表的相对面。
     */
    public static Direction gridSide(BlockHitResult hit) {
        BlockPos pos = hit.getBlockPos();
        float x = clamp((float) (hit.getLocation().x - pos.getX()));
        float y = clamp((float) (hit.getLocation().y - pos.getY()));
        float z = clamp((float) (hit.getLocation().z - pos.getZ()));
        return determineWrenchingSide(hit.getDirection(), x, y, z);
    }

    /**
     * 根据命中面内的归一化坐标 (u, v) 计算该位置对应哪个世界方向。
     *
     * <p>u/v 的轴向选择与 {@link #determineWrenchingSide} 保持一致：
     * 南北面是 x/y，上下表面是 x/z，东西面是 z/y。</p>
     */
    public static Direction gridDirection(Direction face, float u, float v) {
        return determineWrenchingSide(face, sampleX(face, u, v), sampleY(face, u, v), sampleZ(face, u, v));
    }

    private static float sampleX(Direction face, float u, float v) {
        return switch (face.getAxis()) {
            case X -> 0.5F;
            case Y, Z -> u;
        };
    }

    private static float sampleY(Direction face, float u, float v) {
        return switch (face.getAxis()) {
            case Y -> 0.5F;
            case X, Z -> v;
        };
    }

    private static float sampleZ(Direction face, float u, float v) {
        return switch (face.getAxis()) {
            case Z -> 0.5F;
            case X -> u;
            case Y -> v;
        };
    }

    /**
     * 命中面内归一化坐标 (u, v) 到世界坐标的 X 分量。
     *
     * <p>与 {@link #gridDirection} 使用同一套轴向：南北面 u/v 对应 x/y，
     * 上下表面对应 x/z，东西面对应 z/y；{@code offset} 沿面法线向外偏移，
     * 避免覆盖层与方块表面 z-fighting。</p>
     */
    public static float faceX(BlockPos pos, Direction face, float u, float v, float offset) {
        float local = face.getAxis() == Direction.Axis.X ? facePlane(face) : u;
        return pos.getX() + local + face.getStepX() * offset;
    }

    public static float faceY(BlockPos pos, Direction face, float u, float v, float offset) {
        float local = face.getAxis() == Direction.Axis.Y ? facePlane(face) : v;
        return pos.getY() + local + face.getStepY() * offset;
    }

    public static float faceZ(BlockPos pos, Direction face, float u, float v, float offset) {
        float local = switch (face.getAxis()) {
            case Z -> facePlane(face);
            case X -> u;
            case Y -> v;
        };
        return pos.getZ() + local + face.getStepZ() * offset;
    }

    private static float facePlane(Direction face) {
        return face.getStepX() + face.getStepY() + face.getStepZ() > 0 ? 1.0F : 0.0F;
    }

    /**
     * 九宫格命中面到相对方向的映射。逻辑与格雷工具网格一致：
     * 四角是背面，中心是这一面本身，四条边是相邻的四个方向。
     */
    public static Direction determineWrenchingSide(Direction facing, float x, float y, float z) {
        Direction opposite = facing.getOpposite();
        return switch (facing) {
            case UP, DOWN -> {
                if (x < SIDE_SPLIT_LOW) {
                    yield z < SIDE_SPLIT_LOW || z > SIDE_SPLIT_HIGH ? opposite : Direction.WEST;
                }
                if (x > SIDE_SPLIT_HIGH) {
                    yield z < SIDE_SPLIT_LOW || z > SIDE_SPLIT_HIGH ? opposite : Direction.EAST;
                }
                if (z < SIDE_SPLIT_LOW) {
                    yield Direction.NORTH;
                }
                if (z > SIDE_SPLIT_HIGH) {
                    yield Direction.SOUTH;
                }
                yield facing;
            }
            case NORTH, SOUTH -> {
                if (x < SIDE_SPLIT_LOW) {
                    yield y < SIDE_SPLIT_LOW || y > SIDE_SPLIT_HIGH ? opposite : Direction.WEST;
                }
                if (x > SIDE_SPLIT_HIGH) {
                    yield y < SIDE_SPLIT_LOW || y > SIDE_SPLIT_HIGH ? opposite : Direction.EAST;
                }
                if (y < SIDE_SPLIT_LOW) {
                    yield Direction.DOWN;
                }
                if (y > SIDE_SPLIT_HIGH) {
                    yield Direction.UP;
                }
                yield facing;
            }
            case WEST, EAST -> {
                if (z < SIDE_SPLIT_LOW) {
                    yield y < SIDE_SPLIT_LOW || y > SIDE_SPLIT_HIGH ? opposite : Direction.NORTH;
                }
                if (z > SIDE_SPLIT_HIGH) {
                    yield y < SIDE_SPLIT_LOW || y > SIDE_SPLIT_HIGH ? opposite : Direction.SOUTH;
                }
                if (y < SIDE_SPLIT_LOW) {
                    yield Direction.DOWN;
                }
                if (y > SIDE_SPLIT_HIGH) {
                    yield Direction.UP;
                }
                yield facing;
            }
        };
    }

    /**
     * 方块是否支持工具网格旋转。
     */
    public static boolean canRotate(BlockState state) {
        Block block = state.getBlock();
        // 床、门和活塞结构不能只旋转一个方块，否则会破坏另一半，直接排除。
        if (block instanceof BedBlock || block instanceof DoorBlock
                || block instanceof PistonHeadBlock || block instanceof MovingPistonBlock) {
            return false;
        }
        if (block instanceof PistonBaseBlock && state.hasProperty(PistonBaseBlock.EXTENDED)
                && state.getValue(PistonBaseBlock.EXTENDED)) {
            return false;
        }
        if (block instanceof MultiblockControllerBlock
                && state.hasProperty(MultiblockControllerBlock.FORMED)
                && state.getValue(MultiblockControllerBlock.FORMED)) {
            return false;
        }
        // 其余带 FACING / HORIZONTAL_FACING / FACING_HOPPER 的方块都可以用九宫格旋转，
        // 包括原版箱子、漏斗、发射器、熔炉和大多数方向性方块。
        return facingProperty(state) != null;
    }

    /**
     * 目标方块实体是否属于本项目管道（或实现了 {@code PipeBlock} 的未来管道）。
     */
    public static boolean isPipe(@Nullable BlockEntity blockEntity) {
        return PipeConnections.isPipe(blockEntity);
    }

    /**
     * 管道连接只绑定到配置模式（物品/流体/化学品/能量/热），不绑定旋转、扳手或清空模式。
     */
    public static boolean supportsPipeGrid(ConfiguratorMode mode) {
        return mode == ConfiguratorMode.CONFIGURATE_ITEMS
                || mode == ConfiguratorMode.CONFIGURATE_FLUIDS
                || mode == ConfiguratorMode.CONFIGURATE_CHEMICALS
                || mode == ConfiguratorMode.CONFIGURATE_ENERGY
                || mode == ConfiguratorMode.CONFIGURATE_HEAT;
    }

    public static ConnectionType pipeConnection(@Nullable BlockEntity blockEntity, Direction side) {
        return PipeConnections.connection(blockEntity, side);
    }

    public static ConnectionType pipeRawConnection(@Nullable BlockEntity blockEntity, Direction side) {
        return PipeConnections.rawConnection(blockEntity, side);
    }

    public static void cyclePipeConnection(@Nullable BlockEntity blockEntity, Direction side) {
        PipeConnections.cycle(blockEntity, side);
    }

    public static void togglePipeConnection(@Nullable BlockEntity blockEntity, Direction side, boolean sneak) {
        PipeConnections.toggle(blockEntity, side, sneak);
    }

    /**
     * 是否可设置排气口：单方块蒸汽机器与三种单方块锅炉。
     */
    public static boolean supportsExhaust(@Nullable BlockEntity blockEntity) {
        return (blockEntity instanceof MachineBlockEntity machine && machine.machineLevel().isSteam())
                || blockEntity instanceof BoilerBlockEntity;
    }

    /**
     * 该方向是否是方块的正面；方块没有可旋转朝向属性时返回 false。
     */
    public static boolean isFrontFace(BlockState state, @Nullable Direction side) {
        return side != null && facing(state) == side;
    }

    public static boolean canSetExhaustSide(@Nullable BlockEntity blockEntity, @Nullable Direction side) {
        if (blockEntity instanceof MachineBlockEntity machine) {
            return machine.canSetExhaustSide(side);
        }
        return blockEntity instanceof BoilerBlockEntity boiler && boiler.canSetExhaustSide(side);
    }

    @Nullable
    public static Direction exhaustSide(@Nullable BlockEntity blockEntity) {
        if (blockEntity instanceof MachineBlockEntity machine) {
            return machine.exhaustSide();
        }
        return blockEntity instanceof BoilerBlockEntity boiler ? boiler.exhaustSide() : null;
    }

    public static boolean setExhaustSide(@Nullable BlockEntity blockEntity, Direction side) {
        if (!canSetExhaustSide(blockEntity, side)) {
            return false;
        }
        if (blockEntity instanceof MachineBlockEntity machine) {
            return machine.setExhaustSide(side);
        }
        return blockEntity instanceof BoilerBlockEntity boiler && boiler.setExhaustSide(side);
    }

    /**
     * 是否允许把目标方块转到该方向。
     */
    public static boolean canRotateTo(BlockState state, Direction direction) {
        if (direction == null || !canRotate(state)) {
            return false;
        }
        DirectionProperty property = facingProperty(state);
        return property != null && property.getPossibleValues().contains(direction);
    }

    /**
     * 当前方块朝向；不支持网格旋转时返回 {@code null}。
     */
    @Nullable
    public static Direction facing(BlockState state) {
        DirectionProperty property = facingProperty(state);
        return property == null ? null : state.getValue(property);
    }

    /**
     * 把方块朝向设为 {@code newFacing}，并把机器的侧面配置/输入颜色一起旋转。
     *
     * @return 朝向是否真的变化了；无效方向或本来就朝这里时返回 {@code false}
     */
    public static boolean rotateBlock(Level level, BlockPos pos, BlockState state, Direction newFacing) {
        if (level.isClientSide) {
            return false;
        }
        if (!canRotateTo(state, newFacing)) {
            return false;
        }
        Direction oldFacing = facing(state);
        if (oldFacing == null || oldFacing == newFacing) {
            return false;
        }
        BlockState rotated = withFacing(state, newFacing);
        if (rotated == state) {
            return false;
        }
        level.setBlockAndUpdate(pos, rotated);
        BlockEntity blockEntity = level.getBlockEntity(pos);
        if (blockEntity instanceof MachineBlockEntity machine) {
            machine.rotateSideConfig(oldFacing, newFacing);
        } else if (blockEntity instanceof BoilerBlockEntity boiler) {
            boiler.rotateSideConfig(oldFacing, newFacing);
        }
        return true;
    }

    /**
     * 当前方块是否支持某一类型的侧面配置（只认本模组的机器/锅炉）。
     */
    public static boolean supportsSideConfig(@Nullable BlockEntity blockEntity, MachineConfigType type) {
        if (blockEntity instanceof MachineBlockEntity machine) {
            return machine.supportsSideConfig(type);
        }
        return blockEntity instanceof BoilerBlockEntity boiler && boiler.supportsSideConfig(type);
    }

    /**
     * 读取某个世界方向上的侧面配置状态；不支持的方块返回 {@code NONE}。
     */
    public static SideMode sideMode(@Nullable BlockEntity blockEntity, MachineConfigType type, Direction side) {
        if (blockEntity instanceof MachineBlockEntity machine) {
            return machine.sideMode(type, side);
        }
        if (blockEntity instanceof BoilerBlockEntity boiler) {
            return boiler.sideMode(type, side);
        }
        return SideMode.NONE;
    }

    /**
     * 切换某个世界方向上的侧面配置。
     */
    public static void cycleSideMode(@Nullable BlockEntity blockEntity, MachineConfigType type, Direction side,
                                     boolean reverse) {
        if (blockEntity instanceof MachineBlockEntity machine) {
            machine.cycleSideMode(type, side, reverse);
        } else if (blockEntity instanceof BoilerBlockEntity boiler) {
            boiler.cycleSideMode(type, side, reverse);
        }
    }

    /**
     * 从 {@code from} 转到 {@code to} 需要顺时针转几个 90°；竖直方向或无效组合返回 -1。
     */
    public static int clockwiseSteps(Direction from, Direction to) {
        if (from == null || to == null || from.getAxis().isVertical() || to.getAxis().isVertical()) {
            return -1;
        }
        Direction current = from;
        for (int steps = 0; steps < 4; steps++) {
            if (current == to) {
                return steps;
            }
            current = current.getClockWise();
        }
        return -1;
    }

    /**
     * 绕 Y 轴顺时针旋转一个方向；上下方向保持不变。
     */
    public static Direction rotateAroundY(Direction direction, int clockwiseSteps) {
        Direction result = direction;
        int count = Math.floorMod(clockwiseSteps, 4);
        for (int index = 0; index < count && !result.getAxis().isVertical(); index++) {
            result = result.getClockWise();
        }
        return result;
    }

    @Nullable
    private static DirectionProperty facingProperty(BlockState state) {
        if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)) {
            return BlockStateProperties.HORIZONTAL_FACING;
        }
        if (state.hasProperty(BlockStateProperties.FACING)) {
            return BlockStateProperties.FACING;
        }
        if (state.hasProperty(BlockStateProperties.FACING_HOPPER)) {
            return BlockStateProperties.FACING_HOPPER;
        }
        return null;
    }

    private static BlockState withFacing(BlockState state, Direction direction) {
        DirectionProperty property = facingProperty(state);
        return property == null ? state : state.setValue(property, direction);
    }

    private static float clamp(float value) {
        return Math.max(0.0F, Math.min(1.0F, value));
    }
}
