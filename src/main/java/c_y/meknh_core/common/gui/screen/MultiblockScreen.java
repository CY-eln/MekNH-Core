package c_y.meknh_core.common.gui.screen;

import c_y.meknh_core.common.gui.layout.MekGuiTextures;
import c_y.meknh_core.common.gui.menu.MultiblockMenu;
import c_y.meknh_core.common.gui.render.GuiDraw;
import mekanism.client.gui.GuiMekanism;
import mekanism.client.gui.element.GuiInnerScreen;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;

/**
 * 多方块控制器 GUI：一个信息屏 + 玩家背包，布局对齐格雷旧式多方块界面（176×216）。
 *
 * <p>信息屏是 Mek 的 {@link GuiInnerScreen}（{@code gui/inner_screen.png}）：
 * 结构状态、运行状态、并行、蒸汽存量/消耗、能量、进度都画在屏内，文字内容由
 * {@link MultiblockMenu#infoLines()} 提供（服务端同步，客户端只读）。</p>
 *
 * <p>不做仓室内容物展示：物品/流体看对应仓室的 GUI 或 Jade。</p>
 */
public class MultiblockScreen extends GuiMekanism<MultiblockMenu> {

    /** 信息屏：8..168 宽、18..118 高，下面留给背包标题（125）与 36 个背包槽。 */
    private static final int SCREEN_X = 8;
    private static final int SCREEN_Y = 18;
    private static final int SCREEN_WIDTH = 160;
    private static final int SCREEN_HEIGHT = 100;

    /** Mek 的槽位贴图四周各 1px 边框。 */
    private static final int SLOT_BORDER = 1;

    public MultiblockScreen(MultiblockMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.imageWidth = 176;
        this.imageHeight = MultiblockMenu.imageHeight();
        this.inventoryLabelY = 125;
    }

    @Override
    protected void addGuiElements() {
        // 背包槽位没有机器槽，只画玩家物品栏底图（见 renderBg）。
        // 信息屏放在 super 之后，保证画在背包底图之上。
        super.addGuiElements();
        addRenderableWidget(new GuiInnerScreen(this, SCREEN_X, SCREEN_Y, SCREEN_WIDTH, SCREEN_HEIGHT,
                this.menu::infoLines).padding(4).spacing(1).textScale(1.0F).clearFormat());
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        super.renderBg(graphics, partialTick, mouseX, mouseY);
        for (Slot slot : this.menu.slots) {
            GuiDraw.nineSlice(graphics, MekGuiTextures.SLOT_NORMAL,
                    this.leftPos + slot.x - SLOT_BORDER, this.topPos + slot.y - SLOT_BORDER,
                    18, 18, SLOT_BORDER, 18, 18);
        }
    }

    @Override
    protected void drawForegroundText(GuiGraphics graphics, int mouseX, int mouseY) {
        renderTitleText(graphics);
        renderInventoryText(graphics);
        super.drawForegroundText(graphics, mouseX, mouseY);
    }
}
