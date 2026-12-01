package c_y.meknh_core.common.gui.menu;

import c_y.meknh_core.api.multiblock.MultiblockControllerBlockEntity;
import c_y.meknh_core.api.multiblock.MultiblockRegistration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.jetbrains.annotations.Nullable;

/**
 * 多方块控制器 GUI（只读信息屏，布局对齐格雷 {@code IDisplayUIMachine}）。
 *
 * <p>主屏只有文字：结构状态、运行状态、并行、蒸汽消耗/存量、进度、能量。
 * 仓室内容物仍然看各自的仓室 GUI 和 Jade，不塞进控制器。</p>
 *
 * <p>数据全部走 {@link ContainerData}：服务端构造时直接读控制器，客户端构造时用
 * {@link SimpleContainerData} 接同步包，屏幕侧只读菜单，不碰方块实体字段。</p>
 */
public class MultiblockMenu extends AbstractContainerMenu {

    public static final int DATA_FORMED = 0;
    public static final int DATA_RUNNING = 1;
    public static final int DATA_PARALLEL = 2;
    public static final int DATA_MAX_PARALLEL = 3;
    public static final int DATA_OVERCLOCKS = 4;
    public static final int DATA_PROGRESS = 5;
    public static final int DATA_TOTAL = 6;
    public static final int DATA_STEAM_STORED_LO = 7;
    public static final int DATA_STEAM_STORED_HI = 8;
    public static final int DATA_STEAM_CAPACITY_LO = 9;
    public static final int DATA_STEAM_CAPACITY_HI = 10;
    public static final int DATA_STEAM_PER_TICK = 11;
    public static final int DATA_ENERGY_STORED_LO = 12;
    public static final int DATA_ENERGY_STORED_HI = 13;
    public static final int DATA_ENERGY_CAPACITY_LO = 14;
    public static final int DATA_ENERGY_CAPACITY_HI = 15;
    public static final int DATA_SIZE = 16;

    /** 玩家物品栏起始 Y：信息屏 8..118，背包 134 起，和 GT 旧式多方块界面同高（176×216）。 */
    private static final int INVENTORY_Y = 134;
    private static final int PLAYER_INVENTORY_HEIGHT = 3 * 18 + 4 + 18;

    @Nullable
    private final MultiblockControllerBlockEntity controller;
    private final ContainerData data;

    /**
     * 服务端构造。
     */
    public MultiblockMenu(int windowId, Inventory playerInventory, MultiblockControllerBlockEntity controller) {
        this(windowId, playerInventory, controller, new ControllerData(controller));
    }

    private MultiblockMenu(int windowId, Inventory playerInventory,
                           @Nullable MultiblockControllerBlockEntity controller, ContainerData data) {
        super(MultiblockRegistration.MULTIBLOCK_MENU.get(), windowId);
        this.controller = controller;
        this.data = data;
        addPlayerInventory(playerInventory, INVENTORY_Y);
        this.addDataSlots(this.data);
    }

    /**
     * 客户端构造：只拿坐标，方块实体可能还没同步到客户端。
     */
    public MultiblockMenu(int windowId, Inventory playerInventory, FriendlyByteBuf buf) {
        this(windowId, playerInventory, resolve(playerInventory.player, buf.readBlockPos()),
                new SimpleContainerData(DATA_SIZE));
    }

    @Nullable
    private static MultiblockControllerBlockEntity resolve(Player player, BlockPos pos) {
        BlockEntity be = player.level().getBlockEntity(pos);
        return be instanceof MultiblockControllerBlockEntity controller ? controller : null;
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

    public static int inventoryY() {
        return INVENTORY_Y;
    }

    public static int imageHeight() {
        return INVENTORY_Y + PLAYER_INVENTORY_HEIGHT + 6;
    }

    @Nullable
    public MultiblockControllerBlockEntity controller() {
        return this.controller;
    }

    public boolean formed() {
        return this.data.get(DATA_FORMED) != 0;
    }

    public boolean running() {
        return this.data.get(DATA_RUNNING) != 0;
    }

    public int parallel() {
        return Math.max(1, this.data.get(DATA_PARALLEL));
    }

    public int maxParallel() {
        return Math.max(1, this.data.get(DATA_MAX_PARALLEL));
    }

    public int overclocks() {
        return Math.max(0, this.data.get(DATA_OVERCLOCKS));
    }

    public int progress() {
        return this.data.get(DATA_PROGRESS);
    }

    public int totalTicks() {
        return Math.max(0, this.data.get(DATA_TOTAL));
    }

    public double progressRatio() {
        int total = this.totalTicks();
        return total <= 0 ? 0.0D : Math.min(1.0D, (double) this.progress() / (double) total);
    }

    private static long combine(int low, int high) {
        return ((long) high << 32) | (low & 0xFFFFFFFFL);
    }

    public long steamStored() {
        return combine(this.data.get(DATA_STEAM_STORED_LO), this.data.get(DATA_STEAM_STORED_HI));
    }

    public long steamCapacity() {
        return combine(this.data.get(DATA_STEAM_CAPACITY_LO), this.data.get(DATA_STEAM_CAPACITY_HI));
    }

    public long steamPerTick() {
        return Math.max(0, this.data.get(DATA_STEAM_PER_TICK));
    }

    public long energyStored() {
        return combine(this.data.get(DATA_ENERGY_STORED_LO), this.data.get(DATA_ENERGY_STORED_HI));
    }

    public long energyCapacity() {
        return combine(this.data.get(DATA_ENERGY_CAPACITY_LO), this.data.get(DATA_ENERGY_CAPACITY_HI));
    }

    /**
     * 信息屏的文本行：结构状态 → 待机/运行正常 → 并行 → 进度。
     *
     * <p>颜色约定：结构绿/红，待机黄、运行中绿，并行与进度蓝。</p>
     */
    public List<Component> infoLines() {
        List<Component> lines = new ArrayList<>();
        boolean formed = formed();
        lines.add(Component.translatable(formed
                        ? "jade.meknh_core.multiblock.formed"
                        : "jade.meknh_core.multiblock.unformed")
                .withStyle(formed ? ChatFormatting.GREEN : ChatFormatting.RED));
        if (!formed) {
            return lines;
        }
        boolean running = this.running();
        lines.add(Component.translatable(running
                        ? "gui.meknh_core.multiblock.running"
                        : "gui.meknh_core.multiblock.idle")
                .withStyle(running ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
        if (running) {
            // 这三行是「运行正常」时的整串：状态 → 并行 → 进度。
            if (this.maxParallel() > 1) {
                lines.add(Component.translatable("gui.meknh_core.multiblock.parallel", this.maxParallel())
                        .withStyle(ChatFormatting.BLUE));
            }
            if (this.totalTicks() > 0) {
                lines.add(Component.translatable("gui.meknh_core.multiblock.progress",
                                seconds(this.progress()), seconds(this.totalTicks()),
                                Math.round(this.progressRatio() * 100.0D))
                        .withStyle(ChatFormatting.BLUE));
            }
        }
        return lines;
    }

    /** 进度按秒显示，两位小数（20 tick = 1s）。 */
    private static String seconds(int ticks) {
        return String.format(Locale.ROOT, "%.2f", ticks / 20.0D);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        // 控制器没有自己的物品槽，背包之间不搬运任何东西。
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player) {
        if (this.controller == null) {
            return true;
        }
        return player.level().getBlockEntity(this.controller.getBlockPos()) == this.controller
                && player.distanceToSqr(this.controller.getBlockPos().getX() + 0.5D,
                this.controller.getBlockPos().getY() + 0.5D,
                this.controller.getBlockPos().getZ() + 0.5D) <= 64.0D;
    }

    /**
     * 服务端数据源：每次同步都从控制器实时读，客户端只缓存同步到的值。
     */
    private static final class ControllerData implements ContainerData {

        private final MultiblockControllerBlockEntity controller;

        private ControllerData(MultiblockControllerBlockEntity controller) {
            this.controller = controller;
        }

        @Override
        public int get(int index) {
            long steamStored = this.controller.steamStored();
            long steamCapacity = this.controller.steamCapacity();
            long energyStored = this.controller.energyStored();
            long energyCapacity = this.controller.energyCapacity();
            return switch (index) {
                case DATA_FORMED -> this.controller.isFormed() ? 1 : 0;
                case DATA_RUNNING -> this.controller.isRunning() ? 1 : 0;
                case DATA_PARALLEL -> this.controller.activeParallel();
                case DATA_MAX_PARALLEL -> this.controller.maxParallel();
                case DATA_OVERCLOCKS -> this.controller.overclocks();
                case DATA_PROGRESS -> this.controller.progress();
                case DATA_TOTAL -> this.controller.totalTicks();
                case DATA_STEAM_STORED_LO -> (int) steamStored;
                case DATA_STEAM_STORED_HI -> (int) (steamStored >>> 32);
                case DATA_STEAM_CAPACITY_LO -> (int) steamCapacity;
                case DATA_STEAM_CAPACITY_HI -> (int) (steamCapacity >>> 32);
                case DATA_STEAM_PER_TICK -> (int) Math.min(Integer.MAX_VALUE, this.controller.steamPerTick());
                case DATA_ENERGY_STORED_LO -> (int) energyStored;
                case DATA_ENERGY_STORED_HI -> (int) (energyStored >>> 32);
                case DATA_ENERGY_CAPACITY_LO -> (int) energyCapacity;
                case DATA_ENERGY_CAPACITY_HI -> (int) (energyCapacity >>> 32);
                default -> 0;
            };
        }

        @Override
        public void set(int index, int value) {
            // 服务端不接收客户端写回。
        }

        @Override
        public int getCount() {
            return DATA_SIZE;
        }
    }
}
