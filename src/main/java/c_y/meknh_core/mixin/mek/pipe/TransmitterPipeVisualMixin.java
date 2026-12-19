package c_y.meknh_core.mixin.mek.pipe;

import c_y.meknh_core.api.pipe.PipeConnections;
import mekanism.common.content.network.transmitter.Transmitter;
import mekanism.common.lib.transmitter.ConnectionType;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 本项目的管道在手动配置连接后，即使没有接受端也显示连接状态。
 *
 * <p>实际传输仍由 Mekanism 的 current connections / 原始配置决定；这里只覆盖
 * {@code getConnectionType} 的可见结果，供模型、碰撞箱和能力面使用。空气面以及
 * 可连接邻居面显示原始连接；不可连接方块堵住的面显示为断开。</p>
 */
@Mixin(Transmitter.class)
public abstract class TransmitterPipeVisualMixin {

    @Inject(method = "getConnectionType(Lnet/minecraft/core/Direction;)Lmekanism/common/lib/transmitter/ConnectionType;",
            at = @At("HEAD"), cancellable = true)
    private void meknh_core$showConfiguredPipeConnections(Direction side,
                                                          CallbackInfoReturnable<ConnectionType> cir) {
        Transmitter<?, ?, ?> self = (Transmitter<?, ?, ?>) (Object) this;
        TileEntityTransmitter tile = self.getTransmitterTile();
        if (!PipeConnections.isPipe(tile)) {
            return;
        }
        ConnectionType raw = self.getConnectionTypeRaw(side);
        if (raw == ConnectionType.NONE) {
            return;
        }
        if ((self.getAllCurrentConnections() & (1 << side.ordinal())) != 0) {
            return;
        }
        if (!PipeConnections.isForcedConnectionVisible(tile, side)) {
            cir.setReturnValue(ConnectionType.NONE);
        } else {
            cir.setReturnValue(raw);
        }
    }
}
