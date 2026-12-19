package c_y.meknh_core.mixin.mek.pipe;

import c_y.meknh_core.common.pipe.FeCableAccess;
import mekanism.common.tile.base.TileEntityMekanism;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** FE 电缆温度持久化。 */
@Mixin(TileEntityMekanism.class)
public abstract class TileEntityMekanismCableSaveMixin {

    private static final String TEMPERATURE_KEY = "MeknhCableTemperature";
    private static final String INBOX_KEY = "MeknhCableInbox";

    @Inject(method = "saveAdditional", at = @At("TAIL"))
    private void meknh_core$saveFe(CompoundTag tag, HolderLookup.Provider registries, CallbackInfo ci) {
        if ((Object) this instanceof FeCableAccess access && access.meknh_core$feDefinition() != null) {
            int temperature = access.meknh_core$temperature();
            if (temperature > c_y.meknh_core.common.pipe.FeEnergyNet.DEFAULT_TEMPERATURE) {
                tag.putInt(TEMPERATURE_KEY, temperature);
            }
            if (access.meknh_core$inbox() > 0L) {
                tag.putLong(INBOX_KEY, access.meknh_core$inbox());
            }
        }
    }

    @Inject(method = "loadAdditional", at = @At("TAIL"))
    private void meknh_core$loadFe(CompoundTag tag, HolderLookup.Provider registries, CallbackInfo ci) {
        if ((Object) this instanceof FeCableAccess access && access.meknh_core$feDefinition() != null) {
            if (tag.contains(TEMPERATURE_KEY)) {
                access.meknh_core$setTemperature(tag.getInt(TEMPERATURE_KEY));
            }
            if (tag.contains(INBOX_KEY)) {
                long capacity = access.meknh_core$feDefinition().tier().voltage()
                        * access.meknh_core$feDefinition().amperage();
                access.meknh_core$setInbox(Math.min(capacity, tag.getLong(INBOX_KEY)));
            }
        }
    }
}
