package c_y.meknh_core.mixin.mek.pipe;

import c_y.meknh_core.common.pipe.MekPipeBlock;
import c_y.meknh_core.common.pipe.MekPipeSlotFluid;
import mekanism.api.Action;
import mekanism.api.chemical.ChemicalStack;
import mekanism.common.tile.base.TileEntityMekanism;
import mekanism.common.tile.transmitter.TileEntityMechanicalPipe;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.neoforged.neoforge.fluids.FluidStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 老存档迁移：以前化学品存在独立的 {@code MeknhChem} 罐里，现在改成缓冲里的占位流体。
 * 读档时把它转成占位流体塞进管道缓冲，然后删掉旧键。
 */
@Mixin(TileEntityMekanism.class)
public abstract class MekPipeMigrationMixin {

    @Inject(method = "loadAdditional", at = @At("TAIL"))
    private void meknh_core$migrateOldChemical(CompoundTag tag, HolderLookup.Provider registries, CallbackInfo ci) {
        if (!((Object)this instanceof TileEntityMechanicalPipe pipe)
                || !(pipe.getBlockState().getBlock() instanceof MekPipeBlock)) {
            return;
        }
        if (!tag.contains("MeknhChem")) {
            return;
        }
        RegistryOps<Tag> ops = registries.createSerializationContext(NbtOps.INSTANCE);
        ChemicalStack.CODEC.parse(ops, tag.get("MeknhChem")).result().ifPresent(stack -> {
            FluidStack encoded = MekPipeSlotFluid.encode(stack);
            if (!encoded.isEmpty()) {
                pipe.getTransmitter().takeFluid(encoded, Action.EXECUTE);
            }
        });
        tag.remove("MeknhChem");
    }
}
