package c_y.meknh_core.common.gui.menu;

import c_y.meknh_core.common.hull.MachineHullBlockEntity;
import c_y.meknh_core.common.hull.MachineHullRegistration;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.items.SlotItemHandler;
import org.jetbrains.annotations.Nullable;

/**
 * 机器外壳 GUI：布局照抄能源输出仓（动力仓），但去掉了安全 Tab。
 *
 * <p>两个槽位：左边放电（物品 → 缓存），右边充电（缓存 → 物品），中间是宽能量表。</p>
 */
public class MachineHullMenu extends AbstractContainerMenu {

    public static final int DATA_STORED_LO = 0;
    public static final int DATA_STORED_HI = 1;
    public static final int DATA_CAPACITY_LO = 2;
    public static final int DATA_CAPACITY_HI = 3;
    public static final int DATA_SIZE = 4;

    private static final int SLOT_DISCHARGE_X = 17;
    private static final int SLOT_CHARGE_X = 143;
    private static final int SLOT_Y = 35;
    private static final int INVENTORY_Y = 84;
    private static final int PLAYER_INV_HEIGHT = 3 * 18 + 4 + 18;

    @Nullable
    private final MachineHullBlockEntity hull;
    private final ContainerData data;

    /**
     * 服务端构造。
     */
    public MachineHullMenu(int windowId, Inventory playerInventory, MachineHullBlockEntity hull) {
        this(windowId, playerInventory, hull, new HullData(hull));
    }

    private MachineHullMenu(int windowId, Inventory playerInventory, @Nullable MachineHullBlockEntity hull,
                            ContainerData data) {
        super(MachineHullRegistration.HULL_MENU.get(), windowId);
        this.hull = hull;
        this.data = data;
        if (hull != null) {
            this.addSlot(new SlotItemHandler(hull.items(), MachineHullBlockEntity.SLOT_DISCHARGE,
                    SLOT_DISCHARGE_X, SLOT_Y));
            this.addSlot(new SlotItemHandler(hull.items(), MachineHullBlockEntity.SLOT_CHARGE,
                    SLOT_CHARGE_X, SLOT_Y));
        }
        this.addPlayerInventory(playerInventory, INVENTORY_Y);
        this.addDataSlots(data);
    }

    /**
     * 客户端构造：只拿到坐标，方块实体从本地世界查。
     */
    public MachineHullMenu(int windowId, Inventory playerInventory, FriendlyByteBuf buf) {
        this(windowId, playerInventory, resolve(playerInventory.player, buf.readBlockPos()),
                new SimpleContainerData(DATA_SIZE));
    }

    @Nullable
    private static MachineHullBlockEntity resolve(Player player, BlockPos pos) {
        BlockEntity be = player.level().getBlockEntity(pos);
        return be instanceof MachineHullBlockEntity hull ? hull : null;
    }

    private void addPlayerInventory(Inventory playerInventory, int inventoryY) {
        for (int row = 0; row < 3; row++) {
            for (int column = 0; column < 9; column++) {
                this.addSlot(new Slot(playerInventory, 9 + row * 9 + column, 8 + column * 18,
                        inventoryY + row * 18));
            }
        }
        for (int column = 0; column < 9; column++) {
            this.addSlot(new Slot(playerInventory, column, 8 + column * 18, inventoryY + 3 * 18 + 4));
        }
    }

    public int imageHeight() {
        return INVENTORY_Y + PLAYER_INV_HEIGHT + 6;
    }

    public int inventoryY() {
        return INVENTORY_Y;
    }

    public int data(int index) {
        return this.data.get(index);
    }

    public long stored() {
        return (long) this.data(DATA_STORED_LO) | ((long) this.data(DATA_STORED_HI) << 32);
    }

    public long capacity() {
        return (long) this.data(DATA_CAPACITY_LO) | ((long) this.data(DATA_CAPACITY_HI) << 32);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = this.slots.get(index);
        if (slot == null || !slot.hasItem()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = slot.getItem();
        ItemStack result = stack.copy();
        int machineSlots = this.hull == null ? 0 : 2;
        if (index < machineSlots) {
            if (!this.moveItemStackTo(stack, machineSlots, this.slots.size(), true)) {
                return ItemStack.EMPTY;
            }
        } else if (machineSlots > 0) {
            if (!this.moveItemStackTo(stack, 0, machineSlots, false)) {
                return ItemStack.EMPTY;
            }
        } else {
            return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) {
            slot.setByPlayer(ItemStack.EMPTY);
        } else {
            slot.setChanged();
        }
        return result;
    }

    @Override
    public boolean stillValid(Player player) {
        if (this.hull == null) {
            return false;
        }
        return player.distanceToSqr(this.hull.getBlockPos().getX() + 0.5,
                this.hull.getBlockPos().getY() + 0.5, this.hull.getBlockPos().getZ() + 0.5) <= 64.0;
    }

    /**
     * 服务端数据：把缓存写成 4 个 int（低/高 32 位）。
     */
    private static final class HullData implements ContainerData {

        private final MachineHullBlockEntity hull;

        private HullData(MachineHullBlockEntity hull) {
            this.hull = hull;
        }

        @Override
        public int get(int index) {
            long stored = this.hull.energyStorage().getEnergyStored();
            long capacity = this.hull.energyStorage().getMaxEnergyStored();
            return switch (index) {
                case DATA_STORED_LO -> (int) stored;
                case DATA_STORED_HI -> (int) (stored >>> 32);
                case DATA_CAPACITY_LO -> (int) capacity;
                case DATA_CAPACITY_HI -> (int) (capacity >>> 32);
                default -> 0;
            };
        }

        @Override
        public void set(int index, int value) {
        }

        @Override
        public int getCount() {
            return DATA_SIZE;
        }
    }
}
