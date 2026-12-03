package c_y.meknh_core.common.hull;

import c_y.meknh_core.api.machine.MachineItemHandler;
import c_y.meknh_core.common.data.voltage.VoltageTier;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.EnergyStorage;
import net.neoforged.neoforge.energy.IEnergyStorage;

/**
 * 机器外壳的方块实体：一个内部 FE 缓存 + 两个能量物品槽（与能源仓 GUI 相同的布局）。
 *
 * <p>槽位语义对齐能源仓：</p>
 * <ul>
 *     <li>槽 0（输入，减号图标）：把物品里的电放进缓存；</li>
 *     <li>槽 1（输出，加号图标）：把缓存里的电充进物品。</li>
 * </ul>
 *
 * <p>它不是 {@code MultiblockPartBlockEntity}，也不会被任何多方块结构识别为仓室。</p>
 */
public class MachineHullBlockEntity extends BlockEntity {

    /** 放电槽：物品 → 缓存。 */
    public static final int SLOT_DISCHARGE = 0;
    /** 充电槽：缓存 → 物品。 */
    public static final int SLOT_CHARGE = 1;

    private final HullEnergyStorage energy;
    private final MachineItemHandler items = new MachineItemHandler(
            List.of(1), List.of(1), this::setChanged);

    public MachineHullBlockEntity(BlockPos pos, BlockState state) {
        super(MachineHullRegistration.HULL_BLOCK_ENTITY.get(), pos, state);
        VoltageTier tier = state.getBlock() instanceof MachineHullBlock hull
                ? hull.tier() : VoltageTier.ULV;
        this.energy = new HullEnergyStorage(MachineHullBlock.capacity(tier), this::setChanged);
    }

    /**
     * 内部 FE 缓存；外部能力与 GUI 都读它。
     */
    public HullEnergyStorage energyStorage() {
        return this.energy;
    }

    /**
     * 两个能量物品槽。
     */
    public MachineItemHandler items() {
        return this.items;
    }

    /**
     * 服务端每 tick：把物品与缓存之间的电搬运一下。
     */
    public void tick() {
        if (this.level == null || this.level.isClientSide) {
            return;
        }
        boolean changed = this.dischargeItem();
        changed |= this.chargeItem();
        if (changed) {
            this.setChanged();
        }
    }

    private boolean dischargeItem() {
        ItemStack stack = this.items.getStackInSlot(SLOT_DISCHARGE);
        if (stack.isEmpty()) {
            return false;
        }
        IEnergyStorage storage = stack.getCapability(Capabilities.EnergyStorage.ITEM);
        if (storage == null) {
            return false;
        }
        int available = storage.extractEnergy(Integer.MAX_VALUE, true);
        if (available <= 0) {
            return false;
        }
        int accepted = this.energy.receiveEnergy(available, false);
        if (accepted <= 0) {
            return false;
        }
        storage.extractEnergy(accepted, false);
        this.items.setStackInSlot(SLOT_DISCHARGE, stack);
        return true;
    }

    private boolean chargeItem() {
        ItemStack stack = this.items.getStackInSlot(SLOT_CHARGE);
        if (stack.isEmpty()) {
            return false;
        }
        IEnergyStorage storage = stack.getCapability(Capabilities.EnergyStorage.ITEM);
        if (storage == null) {
            return false;
        }
        int wanted = storage.receiveEnergy(Integer.MAX_VALUE, true);
        if (wanted <= 0) {
            return false;
        }
        int drained = this.energy.extractEnergy(wanted, false);
        if (drained <= 0) {
            return false;
        }
        storage.receiveEnergy(drained, false);
        this.items.setStackInSlot(SLOT_CHARGE, stack);
        return true;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.put("Items", this.items.serializeNBT(registries));
        tag.putInt("Energy", this.energy.getEnergyStored());
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("Items")) {
            this.items.deserializeNBT(registries, tag.getCompound("Items"));
        }
        if (tag.contains("Energy")) {
            this.energy.setStored(tag.getInt("Energy"));
        }
    }

    /**
     * 双向 FE 缓存（能源仓只有单向，这里外壳要能充也能放）。
     */
    public static final class HullEnergyStorage extends EnergyStorage {

        private final Runnable onChanged;

        private HullEnergyStorage(int capacity, Runnable onChanged) {
            super(Math.max(1, capacity), Integer.MAX_VALUE, Integer.MAX_VALUE, 0);
            this.onChanged = onChanged;
        }

        @Override
        public int receiveEnergy(int toReceive, boolean simulate) {
            int received = super.receiveEnergy(toReceive, simulate);
            if (received > 0 && !simulate) {
                this.onChanged.run();
            }
            return received;
        }

        @Override
        public int extractEnergy(int toExtract, boolean simulate) {
            int extracted = super.extractEnergy(toExtract, simulate);
            if (extracted > 0 && !simulate) {
                this.onChanged.run();
            }
            return extracted;
        }

        private void setStored(int amount) {
            this.energy = Math.max(0, Math.min(this.getMaxEnergyStored(), amount));
        }
    }
}
