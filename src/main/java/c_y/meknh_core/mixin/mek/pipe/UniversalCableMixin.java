package c_y.meknh_core.mixin.mek.pipe;

import c_y.meknh_core.common.pipe.FeCableAccess;
import c_y.meknh_core.common.pipe.FeEnergyNet;
import c_y.meknh_core.common.pipe.FePipeDefinition;
import c_y.meknh_core.common.pipe.FePipeDefinitionHolder;
import mekanism.common.tile.transmitter.TileEntityUniversalCable;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在 Mek 通用线缆上注入本模组 FE 电缆的定义与温度。
 *
 * <p>电缆本身不存能量，只保留温度（过压会升温，到熔点烧毁）；
 * 每 tick 由 {@link FeEnergyNet} 结算一次所在网络。</p>
 */
@Mixin(TileEntityUniversalCable.class)
public abstract class UniversalCableMixin implements FeCableAccess {

    @Unique
    private int meknh_core$temperature = FeEnergyNet.DEFAULT_TEMPERATURE;

    @Unique
    private long meknh_core$inbox;

    @Override
    public FePipeDefinition meknh_core$feDefinition() {
        Block block = ((TileEntityUniversalCable) (Object) this).getBlockState().getBlock();
        return block instanceof FePipeDefinitionHolder holder ? holder.meknh_core$feDefinition() : null;
    }

    @Override
    public int meknh_core$temperature() {
        return this.meknh_core$temperature;
    }

    @Override
    public void meknh_core$setTemperature(int temperature) {
        this.meknh_core$temperature = Math.max(FeEnergyNet.DEFAULT_TEMPERATURE, temperature);
    }

    @Override
    public long meknh_core$inbox() {
        return this.meknh_core$inbox;
    }

    @Override
    public void meknh_core$setInbox(long fe) {
        this.meknh_core$inbox = Math.max(0L, fe);
    }

    @Inject(method = "onUpdateServer", at = @At("TAIL"))
    private void meknh_core$tickRules(CallbackInfo ci) {
        TileEntityUniversalCable self = (TileEntityUniversalCable) (Object) this;
        if (self.getLevel() instanceof ServerLevel serverLevel && meknh_core$feDefinition() != null) {
            FeEnergyNet.tick(serverLevel, self.getBlockPos());
        }
    }
}
