package c_y.meknh_core.api.pipe;

import mekanism.common.lib.transmitter.ConnectionType;
import net.minecraft.core.Direction;

/**
 * 管道方块实体的连接访问接口。
 *
 * <p>工具九宫格只通过这里读写连接状态，不依赖 Mekanism 的具体传输器类型，
 * 以后新增的管道实现这五个方法即可复用九宫格、连接状态显示和管道自动连接逻辑。</p>
 */
public interface PipeConnectionAccess {

    /**
     * 当前对外显示的连接类型（Mekanism 传输器会包含「强制连接」的覆盖）。
     */
    ConnectionType meknh_core$connection(Direction side);

    /**
     * 原始连接配置（NONE / NORMAL / PUSH / PULL）。
     */
    ConnectionType meknh_core$rawConnection(Direction side);

    /**
     * 写入原始连接配置，并刷新网络、模型和客户端同步。
     */
    void meknh_core$setRawConnection(Direction side, ConnectionType type);

    /**
     * 把该面的原始连接配置循环到下一个状态（NONE → NORMAL → PUSH → PULL → NONE）。
     */
    void meknh_core$cycleConnection(Direction side);

    /**
     * 邻接方块是否允许连接。
     *
     * <p>只检查方块/能力/管道兼容性，不考虑双方当前的原始连接开关，
     * 放置管道自动连接和强制连接显示都需要这个语义。</p>
     */
    boolean meknh_core$isConnectableNeighbor(Direction side);
}
