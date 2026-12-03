package c_y.meknh_core.client;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.api.multiblock.MultiblockPartBlock;
import c_y.meknh_core.api.multiblock.MultiblockPartType;
import c_y.meknh_core.api.multiblock.MultiblockRegistration;
import c_y.meknh_core.common.hull.MachineHullBlock;
import c_y.meknh_core.common.hull.MachineHullRegistration;
import java.util.List;
import net.minecraft.world.level.block.Block;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterColorHandlersEvent;

/**
 * 能源仓 / 机器外壳的 {@code overlay_tint} 电压色染色。
 *
 * <p>对应 GT 的 {@code tintindex: 2 -> GTValues.VC[tier]}；
 * 颜色注册属于 MOD 总线事件，必须显式指定 {@code bus = MOD}。</p>
 */
@EventBusSubscriber(modid = MekNHCore.MODID, value = Dist.CLIENT)
public final class MultiblockPartColors {

    /**
     * GTValues.VC 的 ULV～IV 段。
     */
    private static final int[] VC = {
            0xC80000, 0xDCDCDC, 0xFF6400, 0xFFFF1E, 0x808080, 0xF0F0F5
    };

    private MultiblockPartColors() {
    }

    private static int tint(MultiblockPartBlock part, int tintIndex) {
        if (tintIndex != 2) {
            return -1;
        }
        if (part.partType() != MultiblockPartType.ENERGY_INPUT
                && part.partType() != MultiblockPartType.ENERGY_OUTPUT) {
            return -1;
        }
        return tierTint(part.level().voltage().level());
    }

    /**
     * 机器外壳用同一条电压色（外观就是同级的能源输出仓）。
     */
    private static int tint(MachineHullBlock hull, int tintIndex) {
        if (tintIndex != 2) {
            return -1;
        }
        return tierTint(hull.tier().level());
    }

    private static int tierTint(int tier) {
        return 0xFF000000 | VC[Math.max(0, Math.min(VC.length - 1, tier))];
    }

    @SubscribeEvent
    public static void registerBlockColors(RegisterColorHandlersEvent.Block event) {
        var parts = MultiblockRegistration.partBlocks();
        if (!parts.isEmpty()) {
            event.register((state, level, pos, tintIndex) ->
                    state.getBlock() instanceof MultiblockPartBlock part ? tint(part, tintIndex) : -1,
                    parts.toArray(Block[]::new));
        }
        List<Block> hulls = MachineHullRegistration.hulls().stream()
                .map(hull -> (Block) hull.get()).toList();
        if (!hulls.isEmpty()) {
            event.register((state, level, pos, tintIndex) ->
                    state.getBlock() instanceof MachineHullBlock hull ? tint(hull, tintIndex) : -1,
                    hulls.toArray(Block[]::new));
        }
    }

    @SubscribeEvent
    public static void registerItemColors(RegisterColorHandlersEvent.Item event) {
        for (Block block : MultiblockRegistration.partBlocks()) {
            event.register((stack, tintIndex) ->
                    block instanceof MultiblockPartBlock part ? tint(part, tintIndex) : -1, block);
        }
        for (var holder : MachineHullRegistration.hulls()) {
            Block block = holder.get();
            event.register((stack, tintIndex) ->
                    block instanceof MachineHullBlock hull ? tint(hull, tintIndex) : -1, block);
        }
    }
}
