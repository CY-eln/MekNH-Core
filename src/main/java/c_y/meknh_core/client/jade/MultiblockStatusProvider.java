package c_y.meknh_core.client.jade;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.api.multiblock.MultiblockControllerBlock;
import c_y.meknh_core.common.casing.PrimitivePumpControllerBlock;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.IBlockComponentProvider;
import snownee.jade.api.ITooltip;
import snownee.jade.api.config.IPluginConfig;

/**
 * 控制器方块顶部的结构状态：成型绿色、不完整红色。
 *
 * <p>仓室里的内容物由 Mek 的 Jade 渲染器（{@code MEK_DATA}）与 Jade 自带的
 * 物品组件（控制器暴露的只读物品能力）负责，这里只管状态文字。</p>
 *
 * <p>注册在 {@code Block.class} 上并在这里判断属性，保证覆盖所有多方块控制器（含子类）。</p>
 */
public final class MultiblockStatusProvider implements IBlockComponentProvider {

    public static final ResourceLocation UID = MekNHCore.rl("multiblock_status");

    @Override
    public ResourceLocation getUid() {
        return UID;
    }

    @Override
    public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
        BlockState state = accessor.getBlockState();
        if (!state.hasProperty(MultiblockControllerBlock.FORMED)) {
            return;
        }
        boolean formed = state.getValue(MultiblockControllerBlock.FORMED);
        // 第 0 行是 Jade 的 ObjectNameProvider 加进来的方块名（优先级 -10100），不能被顶掉；
        // 这条只做「内容第一行」，所以插在标题后面。
        int index = Math.min(1, tooltip.size());
        tooltip.add(index, Component.translatable(formed
                        ? "jade.meknh_core.multiblock.formed"
                        : "jade.meknh_core.multiblock.unformed")
                .withStyle(formed ? ChatFormatting.GREEN : ChatFormatting.RED));
        if (formed && state.getBlock() instanceof PrimitivePumpControllerBlock) {
            tooltip.add(index + 1, Component.translatable("jade.meknh_core.waterpump.output", 250));
        }
    }
}
