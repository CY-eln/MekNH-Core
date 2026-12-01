package c_y.meknh_core.mixin.mek.pipe;

import c_y.meknh_core.common.pipe.MekPipeBlock;
import c_y.meknh_core.common.pipe.MekPipeSlotFluid;
import mekanism.common.content.network.transmitter.MechanicalPipe;
import mekanism.common.content.network.transmitter.Transmitter;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 让“mek 槽位”管道按内容物决定 acceptor：
 *
 * <ul>
 *     <li>空管道：流体 acceptor 走 Mek 原生，化学品 acceptor 额外放行；</li>
 *     <li>装化学品（占位流体）：只连化学品 acceptor，且隐藏流体 acceptor（否则网络会把占位流体推给流体机器）；</li>
 *     <li>装真流体：化学品 acceptor 不放行。</li>
 * </ul>
 *
 * <p>单侧与整轮刷新两条路径都要覆盖，否则改过面配置后模型会残留连接状态。</p>
 */
@Mixin(Transmitter.class)
public abstract class TransmitterAcceptorMixin {

    @Inject(method = "getPossibleAcceptorConnection", at = @At("HEAD"), cancellable = true)
    private void meknh_core$acceptorForSlot(Direction side, boolean markDirty,
                                             CallbackInfoReturnable<Boolean> cir) {
        MechanicalPipe pipe = meknh_core$self();
        if (pipe == null) {
            return;
        }
        TileEntityTransmitter tile = pipe.getTransmitterTile();
        Level level = tile.getLevel();
        if (level == null) {
            return;
        }
        BlockPos pos = tile.getBlockPos().relative(side);
        if (!pipe.canConnectMutual(side, level.getBlockEntity(pos))) {
            return;
        }
        boolean chemical = level.getCapability(
                mekanism.common.capabilities.Capabilities.CHEMICAL.block(), pos, side.getOpposite()) != null;
        boolean fluid = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, side.getOpposite()) != null;
        FluidStack content = pipe.getBufferWithFallback();
        if (MekPipeSlotFluid.isSlot(content)) {
            if (chemical) {
                cir.setReturnValue(true);
            } else if (fluid) {
                cir.setReturnValue(false);
            }
        } else if (!content.isEmpty()) {
            if (chemical) {
                cir.setReturnValue(false);
            }
        } else if (chemical && !fluid) {
            cir.setReturnValue(true);
        }
    }

    /** 整轮刷新（{@code refreshConnections()}）走的是这个批量方法，必须和单侧规则保持一致。 */
    @Inject(method = "getPossibleAcceptorConnections", at = @At("RETURN"), cancellable = true)
    private void meknh_core$acceptorBits(CallbackInfoReturnable<Byte> cir) {
        MechanicalPipe pipe = meknh_core$self();
        if (pipe == null) {
            return;
        }
        TileEntityTransmitter tile = pipe.getTransmitterTile();
        Level level = tile.getLevel();
        if (level == null) {
            return;
        }
        byte bits = cir.getReturnValue();
        FluidStack content = pipe.getBufferWithFallback();
        boolean slot = MekPipeSlotFluid.isSlot(content);
        boolean fluidContent = !content.isEmpty() && !slot;
        for (Direction side : Direction.values()) {
            int bit = 1 << side.ordinal();
            BlockPos pos = tile.getBlockPos().relative(side);
            if (!pipe.canConnectMutual(side, level.getBlockEntity(pos))) {
                bits &= (byte)~bit;
                continue;
            }
            boolean chemical = level.getCapability(
                    mekanism.common.capabilities.Capabilities.CHEMICAL.block(), pos, side.getOpposite()) != null;
            boolean fluid = level.getCapability(Capabilities.FluidHandler.BLOCK, pos, side.getOpposite()) != null;
            if (slot) {
                if (chemical) {
                    bits |= (byte)bit;
                } else {
                    bits &= (byte)~bit;
                }
            } else if (fluidContent) {
                if (chemical && !fluid) {
                    bits &= (byte)~bit;
                }
            } else if (chemical && !fluid) {
                bits |= (byte)bit;
            }
        }
        cir.setReturnValue(bits);
    }

    /**
     * 装化学品时把流体 acceptor 藏起来，Mek 的 pull/push 循环就碰不到流体机器，
     * 占位流体不会流进外部流体网络。
     */
    @Inject(method = "getAcceptor", at = @At("HEAD"), cancellable = true)
    private void meknh_core$hideFluidAcceptor(Direction side, CallbackInfoReturnable<Object> cir) {
        MechanicalPipe pipe = meknh_core$self();
        if (pipe != null && MekPipeSlotFluid.isSlot(pipe.getBufferWithFallback())) {
            cir.setReturnValue(null);
        }
    }

    /** 面配置改成“无连接”后，即使没有网络也要自己重算一次连接位，否则模型会残留连接。 */
    @Inject(method = "onModeChange", at = @At("TAIL"))
    private void meknh_core$refreshAfterModeChange(Direction side, CallbackInfo ci) {
        MechanicalPipe pipe = meknh_core$self();
        if (pipe != null) {
            pipe.refreshConnections();
        }
    }

    /** 只对本模组的机械管道生效；其它 transmitter 返回 {@code null}，走 Mek 原生逻辑。 */
    private MechanicalPipe meknh_core$self() {
        if (!((Object)this instanceof MechanicalPipe pipe)) {
            return null;
        }
        return pipe.getTransmitterTile().getBlockState().getBlock() instanceof MekPipeBlock ? pipe : null;
    }
}
