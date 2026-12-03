package c_y.meknh_core.common.item;

import c_y.meknh_core.common.data.voltage.VoltageTier;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import java.util.Locale;
import mekanism.api.text.EnumColor;
import mekanism.common.MekanismLang;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * 带电压等级的方块物品（机器外壳 / 电压机械方块）。
 *
 * <p>显示名本身由语言文件给出（带 {@code §} 颜色码，和格雷一致），这里只补提示文本：</p>
 * <ul>
 *     <li>不按 Shift：两行操作提示；</li>
 *     <li>左 Shift：详情（电压等级 + 有缓存时显示缓存）；</li>
 *     <li>Shift + N：词条描述（机器外壳用格雷那句「你需要绝对天马行空的想象力」）。</li>
 * </ul>
 */
public class VoltageBlockItem extends BlockItem {

    private final VoltageTier tier;
    private final String descriptionKey;
    /**
     * 内部 FE 缓存；{@code <= 0} 表示这个方块没有缓存（机械方块）。
     */
    private final int energyCapacity;

    public VoltageBlockItem(Block block, Properties properties, VoltageTier tier, String descriptionKey,
                            int energyCapacity) {
        super(block, properties);
        this.tier = tier;
        this.descriptionKey = descriptionKey;
        this.energyCapacity = energyCapacity;
    }

    /**
     * 电压等级，供外部（JEI/脚本）判断用。
     */
    public VoltageTier tier() {
        return this.tier;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip,
                                TooltipFlag flag) {
        boolean shift = Screen.hasShiftDown();
        if (shift && isKeyDownN()) {
            tooltip.add(Component.translatable(this.descriptionKey));
            return;
        }
        if (shift) {
            addDetails(tooltip);
            return;
        }
        tooltip.add(MekanismLang.HOLD_FOR_DETAILS.translateColored(EnumColor.GRAY, EnumColor.INDIGO,
                Component.literal("左Shift")));
        tooltip.add(MekanismLang.HOLD_FOR_DESCRIPTION.translateColored(EnumColor.GRAY, EnumColor.AQUA,
                Component.literal("Shift + N")));
    }

    private void addDetails(List<Component> tooltip) {
        tooltip.add(Component.translatable("machine.meknh_core.tooltip.tier", tierName(this.tier))
                .withStyle(ChatFormatting.GRAY));
        if (this.energyCapacity > 0) {
            tooltip.add(Component.translatable("multiblock.meknh_core.tooltip.energy",
                    String.format(Locale.ROOT, "%,d", this.energyCapacity)).withStyle(ChatFormatting.GRAY));
        }
    }

    /**
     * 与 {@code MachineNames#gtTierName} 同一套颜色：ULV 深灰、LV 浅灰、MV 青、HV 金、EV 紫、IV 蓝。
     */
    public static MutableComponent tierName(@Nullable VoltageTier tier) {
        if (tier == null) {
            return Component.empty();
        }
        String color = switch (tier) {
            case ULV -> "§8";
            case LV -> "§7";
            case MV -> "§b";
            case HV -> "§6";
            case EV -> "§5";
            case IV -> "§9";
        };
        return Component.literal(color + tier.name() + "§r");
    }

    private static boolean isKeyDownN() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.getWindow() != null
                && InputConstants.isKeyDown(minecraft.getWindow().getWindow(), GLFW.GLFW_KEY_N);
    }
}
