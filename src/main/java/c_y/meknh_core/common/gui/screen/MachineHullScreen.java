package c_y.meknh_core.common.gui.screen;

import c_y.meknh_core.common.gui.menu.MachineHullMenu;
import c_y.meknh_core.common.hull.MachineHullBlockEntity;
import c_y.meknh_core.common.util.EnergyText;
import java.util.List;
import mekanism.client.gui.GuiMekanism;
import mekanism.client.gui.IGuiWrapper;
import mekanism.client.gui.element.gauge.GaugeType;
import mekanism.client.gui.element.gauge.GuiGauge;
import mekanism.client.gui.element.slot.GuiSlot;
import mekanism.client.gui.element.slot.SlotType;
import mekanism.client.render.MekanismRenderer;
import mekanism.common.inventory.container.slot.SlotOverlay;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import org.jetbrains.annotations.Nullable;

/**
 * 机器外壳 GUI：与能源输出仓（动力仓）同一套布局，只是没有安全 Tab、
 * 也没有自动搬运 Tab。
 */
public class MachineHullScreen extends GuiMekanism<MachineHullMenu> {

    /** 与能源仓一致的宽表位置。 */
    private static final int GAUGE_X = 55;
    private static final int GAUGE_Y = 18;

    public MachineHullScreen(MachineHullMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = 176;
        this.imageHeight = menu.imageHeight();
        this.inventoryLabelY = menu.inventoryY() - 11;
    }

    @Override
    protected void addGuiElements() {
        for (int index = 0; index < this.menu.slots.size(); index++) {
            Slot slot = this.menu.slots.get(index);
            GuiSlot guiSlot = new GuiSlot(SlotType.NORMAL, this, slot.x - 1, slot.y - 1);
            if (index == MachineHullBlockEntity.SLOT_DISCHARGE) {
                guiSlot.with(SlotOverlay.MINUS);
            } else if (index == MachineHullBlockEntity.SLOT_CHARGE) {
                guiSlot.with(SlotOverlay.PLUS);
            }
            this.addRenderableWidget(guiSlot);
        }
        this.addRenderableWidget(new HullGauge(this, GAUGE_X, GAUGE_Y, this.menu));
    }

    @Override
    protected void drawForegroundText(GuiGraphics graphics, int mouseX, int mouseY) {
        this.renderTitleText(graphics);
        this.renderInventoryText(graphics);
        super.drawForegroundText(graphics, mouseX, mouseY);
    }

    /**
     * 64×48 宽能量表：只显示缓存电量。
     */
    private static final class HullGauge extends GuiGauge<Void> {

        private final MachineHullMenu menu;

        private HullGauge(IGuiWrapper gui, int x, int y, MachineHullMenu menu) {
            super(GaugeType.WIDE, gui, x, y);
            this.menu = menu;
        }

        @Override
        public int getScaledLevel() {
            long stored = this.menu.stored();
            long capacity = this.menu.capacity();
            if (stored <= 0L || capacity <= 0L) {
                return 0;
            }
            double ratio = Math.min(1.0D, (double) stored / (double) capacity);
            return Math.max(1, (int) ((this.getHeight() - 2) * ratio));
        }

        @Nullable
        @Override
        public TextureAtlasSprite getIcon() {
            return MekanismRenderer.energyIcon;
        }

        @Override
        public Component getLabel() {
            return null;
        }

        @Override
        public List<Component> getTooltipText() {
            if (this.menu.stored() <= 0L) {
                return List.of(Component.translatable("gui.meknh_core.hatch.empty"));
            }
            return List.of(Component.literal(
                    EnergyText.shortFe(this.menu.stored()).getString() + " / "
                            + EnergyText.shortFe(this.menu.capacity()).getString()));
        }

        @Nullable
        @Override
        public mekanism.common.lib.transmitter.TransmissionType getTransmission() {
            return null;
        }
    }
}
