package c_y.meknh_core.api.pipe;

import mekanism.common.lib.transmitter.ConnectionType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * 管道连接配置的公共辅助方法。
 *
 * <p>默认状态、放置自动连接、被不可连接方块堵住后的断开、以及工具九宫格读取/切换
 * 都走这里，避免每种管道各自复制一套规则。</p>
 */
public final class PipeConnections {

    private PipeConnections() {
    }

    public static boolean isPipe(@Nullable BlockState state) {
        return state != null && state.getBlock() instanceof PipeBlock;
    }

    public static boolean isPipe(@Nullable BlockEntity blockEntity) {
        return blockEntity != null && isPipe(blockEntity.getBlockState());
    }

    @Nullable
    public static PipeConnectionAccess access(@Nullable BlockEntity blockEntity) {
        return blockEntity instanceof PipeConnectionAccess access ? access : null;
    }

    public static ConnectionType connection(@Nullable BlockEntity blockEntity, Direction side) {
        PipeConnectionAccess access = access(blockEntity);
        return access == null ? ConnectionType.NONE : access.meknh_core$connection(side);
    }

    public static ConnectionType rawConnection(@Nullable BlockEntity blockEntity, Direction side) {
        PipeConnectionAccess access = access(blockEntity);
        return access == null ? ConnectionType.NONE : access.meknh_core$rawConnection(side);
    }

    public static boolean isConnectionEnabled(@Nullable BlockEntity blockEntity, Direction side) {
        return rawConnection(blockEntity, side) != ConnectionType.NONE;
    }

    public static void cycle(@Nullable BlockEntity blockEntity, Direction side) {
        PipeConnectionAccess access = access(blockEntity);
        if (access != null) {
            access.meknh_core$cycleConnection(side);
        }
    }

    /**
     * 配置器对管道的两套二态切换：
     *
     * <ul>
     *     <li>Shift+右键：当前是 NORMAL 就设为 NONE，否则设为 NORMAL（断开/正常）；</li>
     *     <li>普通右键：当前是 PULL 就设为 PUSH，否则设为 PULL（抽出/输入）。</li>
     * </ul>
     */
    public static void toggle(@Nullable BlockEntity blockEntity, Direction side, boolean sneak) {
        setRaw(blockEntity, side, nextForConfigClick(rawConnection(blockEntity, side), sneak));
    }

    /**
     * 计算配置器点击后的目标连接类型，单独抽出以便静态测试。
     */
    public static ConnectionType nextForConfigClick(ConnectionType current, boolean sneak) {
        ConnectionType next;
        if (sneak) {
            next = current == ConnectionType.NORMAL ? ConnectionType.NONE : ConnectionType.NORMAL;
        } else {
            next = current == ConnectionType.PULL ? ConnectionType.PUSH : ConnectionType.PULL;
        }
        return next;
    }

    public static void setRaw(@Nullable BlockEntity blockEntity, Direction side, ConnectionType type) {
        PipeConnectionAccess access = access(blockEntity);
        if (access != null) {
            access.meknh_core$setRawConnection(side, type);
            syncNeighbor(blockEntity, side, access.meknh_core$rawConnection(side));
        }
    }

    /**
     * 管道面配置变化时同步相邻管道：
     *
     * <ul>
     *     <li>本侧打开连接、邻侧仍是 NONE 且可连接时，把邻侧自动打开为 NORMAL；</li>
     *     <li>本侧断开时，把邻侧对应面也断开。</li>
     * </ul>
     *
     * <p>只同步同样是本项目管道的方块；原生 Mekanism 管道或机器不在此处改写。</p>
     */
    private static void syncNeighbor(@Nullable BlockEntity blockEntity, Direction side, ConnectionType type) {
        if (blockEntity == null || blockEntity.getLevel() == null || blockEntity.getLevel().isClientSide
                || !isPipe(blockEntity)) {
            return;
        }
        BlockEntity neighbor = blockEntity.getLevel().getBlockEntity(blockEntity.getBlockPos().relative(side));
        if (!isPipe(neighbor)) {
            return;
        }
        PipeConnectionAccess other = access(neighbor);
        if (other == null) {
            return;
        }
        Direction opposite = side.getOpposite();
        ConnectionType otherRaw = other.meknh_core$rawConnection(opposite);
        if (type == ConnectionType.NONE) {
            if (otherRaw != ConnectionType.NONE) {
                other.meknh_core$setRawConnection(opposite, ConnectionType.NONE);
            }
        } else if (otherRaw == ConnectionType.NONE && other.meknh_core$isConnectableNeighbor(opposite)) {
            other.meknh_core$setRawConnection(opposite, ConnectionType.NORMAL);
        }
    }

    /**
     * 邻接方块是否是本管道可以连接的方块（兼容管道或能力接受端）。
     */
    public static boolean isNeighborConnectable(@Nullable BlockEntity blockEntity, Direction side) {
        PipeConnectionAccess access = access(blockEntity);
        return access != null && access.meknh_core$isConnectableNeighbor(side);
    }

    /**
     * 原始连接是否应该显示出来。
     *
     * <p>空气面允许强制显示连接臂/贴图（还没有接受端时也保持连接状态）；
     * 非空气方块只有在它是可连接方块时才显示，否则视为被不可连接方块堵住。</p>
     */
    public static boolean isForcedConnectionVisible(@Nullable BlockEntity blockEntity, Direction side) {
        if (blockEntity == null || blockEntity.getLevel() == null) {
            return false;
        }
        Level level = blockEntity.getLevel();
        BlockPos neighborPos = blockEntity.getBlockPos().relative(side);
        if (level.getBlockState(neighborPos).isAir()) {
            return true;
        }
        return isNeighborConnectable(blockEntity, side);
    }

    /**
     * 兼容旧存档迁移：把相邻的兼容管道双方都设为 NORMAL 连接。
     *
     * <p>旧存档没有本次放置的点击面，因此迁移时对全部相邻管道执行一次自动连接。
     * 正常放置走 {@code PipeBlockItem}，只连接被点击的那一面。</p>
     */
    public static void connectOnPlacement(Level level, BlockPos pos) {
        connectOnPlacement(level, pos, null);
    }

    /**
     * 把指定面（或 {@code onlySide == null} 时全部相邻面）的兼容管道设为 NORMAL。
     *
     * <p>只自动连接相邻的传输器，不自动连接机器/储罐；机器/储罐仍由玩家配置连接。
     * 非本项目管道（例如原生 Mekanism 管道）的原始配置不会被改写，只连接新管道这一侧。</p>
     */
    public static void connectOnPlacement(Level level, BlockPos pos, @Nullable Direction onlySide) {
        if (level.isClientSide) {
            return;
        }
        BlockEntity self = level.getBlockEntity(pos);
        PipeConnectionAccess selfAccess = access(self);
        if (selfAccess == null) {
            return;
        }
        for (Direction side : Direction.values()) {
            if (onlySide != null && side != onlySide) {
                continue;
            }
            BlockEntity neighbor = level.getBlockEntity(pos.relative(side));
            PipeConnectionAccess neighborAccess = access(neighbor);
            if (neighborAccess == null) {
                continue;
            }
            if (!selfAccess.meknh_core$isConnectableNeighbor(side)
                    || !neighborAccess.meknh_core$isConnectableNeighbor(side.getOpposite())) {
                continue;
            }
            if (selfAccess.meknh_core$rawConnection(side) == ConnectionType.NONE) {
                selfAccess.meknh_core$setRawConnection(side, ConnectionType.NORMAL);
            }
            if (isPipe(neighbor)
                    && neighborAccess.meknh_core$rawConnection(side.getOpposite()) == ConnectionType.NONE) {
                neighborAccess.meknh_core$setRawConnection(side.getOpposite(), ConnectionType.NORMAL);
            }
        }
    }

    /**
     * 邻接方块变成不可连接方块时，断开这一面。
     *
     * <p>空气面不处理：连接配置要保留，模型继续显示连接臂。</p>
     */
    public static void disconnectIfBlocked(@Nullable BlockEntity blockEntity, Direction side) {
        if (blockEntity == null || !isPipe(blockEntity)) {
            return;
        }
        if (!isConnectionEnabled(blockEntity, side)) {
            return;
        }
        if (isForcedConnectionVisible(blockEntity, side)) {
            return;
        }
        setRaw(blockEntity, side, ConnectionType.NONE);
    }

    /**
     * 老存档迁移用：把一条管道的所有原始连接配置重置为不连接。
     */
    public static void resetConnections(@Nullable BlockEntity blockEntity) {
        if (blockEntity == null || !isPipe(blockEntity)) {
            return;
        }
        PipeConnectionAccess access = access(blockEntity);
        if (access == null) {
            return;
        }
        for (Direction side : Direction.values()) {
            if (access.meknh_core$rawConnection(side) != ConnectionType.NONE) {
                access.meknh_core$setRawConnection(side, ConnectionType.NONE);
            }
        }
    }
}
