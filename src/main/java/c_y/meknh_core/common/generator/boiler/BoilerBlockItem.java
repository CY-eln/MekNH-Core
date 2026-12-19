package c_y.meknh_core.common.generator.boiler;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.api.generator.boiler.BoilerDefinition;
import c_y.meknh_core.api.generator.boiler.BoilerTier;
import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import java.util.Locale;
import mekanism.api.text.EnumColor;
import mekanism.common.MekanismLang;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.block.Block;
import org.lwjgl.glfw.GLFW;

/**
 * 单方块锅炉的物品：无 Shift 显示操作提示，左 Shift 显示详细属性，Shift+N 显示词条描述。
 */
public class BoilerBlockItem extends BlockItem {

    private final BoilerDefinition definition;
    private final BoilerTier tier;

    public BoilerBlockItem(Block block, Properties properties, BoilerDefinition definition, BoilerTier tier) {
        super(block, properties);
        this.definition = definition;
        this.tier = tier;
    }

    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> tooltip,
                                TooltipFlag flag) {
        boolean shift = Screen.hasShiftDown();
        if (shift && isKeyDownN()) {
            tooltip.add(Component.translatable("generator." + MekNHCore.MODID + ".desc."
                    + this.definition.type().name().toLowerCase(Locale.ROOT)));
            return;
        }
        if (shift) {
            this.addDetails(tooltip);
            return;
        }
        tooltip.add(MekanismLang.HOLD_FOR_DETAILS.translateColored(EnumColor.GRAY, EnumColor.INDIGO,
                Component.literal("左Shift")));
        tooltip.add(MekanismLang.HOLD_FOR_DESCRIPTION.translateColored(EnumColor.GRAY, EnumColor.AQUA,
                Component.literal("Shift + N")));
    }

    private void addDetails(List<Component> tooltip) {
        tooltip.add(MekanismLang.NO_OWNER.translateColored(EnumColor.RED));
        tooltip.add(MekanismLang.SECURITY.translateColored(EnumColor.DARK_GREEN,
                Component.translatable("security.mekanism.public")));
        tooltip.add(Component.translatable("machine.meknh_core.tooltip.steam",
                String.format(Locale.ROOT, "%,d", this.definition.steamCapacity()))
                .withStyle(ChatFormatting.GRAY));
        int rate = this.definition.steamPerTick()
                * (this.tier == BoilerTier.HIGH ? this.definition.highPressureMultiplier() : 1);
        tooltip.add(Component.translatable("generator.meknh_core.rate", rate)
                .withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("generator.meknh_core.tooltip.exhaust")
                .withStyle(ChatFormatting.GRAY));
        String tierKey = this.tier == BoilerTier.HIGH
                ? "machine.meknh_core.tier.hp_steam"
                : "machine.meknh_core.tier.lp_steam";
        tooltip.add(Component.translatable("machine.meknh_core.tooltip.tier",
                Component.translatable(tierKey)).withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("machine.meknh_core.tooltip.security_hint")
                .withStyle(ChatFormatting.DARK_GRAY));
    }

    private static boolean isKeyDownN() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.getWindow() != null
                && InputConstants.isKeyDown(minecraft.getWindow().getWindow(), GLFW.GLFW_KEY_N);
    }
}
