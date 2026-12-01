package c_y.meknh_core.mixin.mek.pipe;

import c_y.meknh_core.common.pipe.MekPipeBlock;
import c_y.meknh_core.common.pipe.MekPipeDefinition;
import c_y.meknh_core.common.pipe.MekPipeDefinitionHolder;
import c_y.meknh_core.common.pipe.MekPipeSlotFluid;
import mekanism.common.content.network.transmitter.MechanicalPipe;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collections;

/**
 * 让 Mek 机械管道的容量/抽取速率读取我们 JSON 里的值，并让“mek 槽位”的占位流体不暴露给外部流体能力。
 *
 * <p>只对实现了 {@link MekPipeDefinitionHolder} 的方块生效，Mek 原版管道不受影响。</p>
 */
@Mixin(MechanicalPipe.class)
public abstract class MechanicalPipeMixin {

    /** 装化学品（占位流体）时，管道对外没有流体罐，任何人（桶/其它管道/机器）都抽不到占位流体。 */
    @Inject(method = "getFluidTanks", at = @At("HEAD"), cancellable = true)
    private void meknh_core$hideSlotFluid(Direction side,
                                          CallbackInfoReturnable<java.util.List<mekanism.api.fluid.IExtendedFluidTank>> cir) {
        MechanicalPipe self = (MechanicalPipe)(Object)this;
        if (MekPipeSlotFluid.isSlot(self.getBufferWithFallback())) {
            cir.setReturnValue(Collections.emptyList());
        }
    }

    @Inject(method = "getCapacity", at = @At("RETURN"), cancellable = true)
    private void meknh_core$capacity(CallbackInfoReturnable<Long> cir) {
        MekPipeDefinition definition = meknh_core$definition();
        if (definition != null) {
            cir.setReturnValue((long)definition.capacity());
        }
    }

    @Inject(method = "getAvailablePull", at = @At("RETURN"), cancellable = true)
    private void meknh_core$pull(CallbackInfoReturnable<Integer> cir) {
        MekPipeDefinition definition = meknh_core$definition();
        if (definition != null) {
            MechanicalPipe self = (MechanicalPipe)(Object)this;
            cir.setReturnValue(Math.min(definition.transfer(), self.buffer.getNeeded()));
        }
    }

    /**
     * 占位流体只允许和本模组管道并网：任一侧装了化学品而另一侧不是本模组管道时直接拒绝。
     * 空管道仍然可以按 Mek 原生规则连接（这样才能被真流体或化学品灌满）。
     */
    @Inject(method = "isValidTransmitter", at = @At("HEAD"), cancellable = true)
    private void meknh_core$contentsCompatible(TileEntityTransmitter transmitter, Direction side,
                                                CallbackInfoReturnable<Boolean> cir) {
        MechanicalPipe self = (MechanicalPipe)(Object)this;
        if (!(transmitter.getTransmitter() instanceof MechanicalPipe other)) {
            return;
        }
        boolean selfSlot = MekPipeSlotFluid.isSlot(self.getBufferWithFallback());
        boolean otherSlot = MekPipeSlotFluid.isSlot(other.getBufferWithFallback());
        if (!selfSlot && !otherSlot) {
            return;
        }
        if (!meknh_core$isOurPipe(self) || !meknh_core$isOurPipe(other)) {
            cir.setReturnValue(false);
        }
    }

    private static boolean meknh_core$isOurPipe(MechanicalPipe pipe) {
        return pipe.getTransmitterTile().getBlockState().getBlock() instanceof MekPipeBlock;
    }

    private MekPipeDefinition meknh_core$definition() {
        MechanicalPipe self = (MechanicalPipe)(Object)this;
        Block block = self.getTransmitterTile().getBlockState().getBlock();
        return block instanceof MekPipeDefinitionHolder holder ? holder.meknh_core$definition() : null;
    }
}
