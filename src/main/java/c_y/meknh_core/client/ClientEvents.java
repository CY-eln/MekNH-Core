package c_y.meknh_core.client;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.api.chemical.DataFluidType;
import c_y.meknh_core.api.machine.MachineBlockEntity;
import c_y.meknh_core.api.machine.MachineRegistration;
import c_y.meknh_core.api.machine.MachineVariant;
import c_y.meknh_core.api.generator.boiler.BoilerRegistration;
import c_y.meknh_core.api.multiblock.MultiblockRegistration;
import c_y.meknh_core.common.generator.boiler.BoilerBlockEntity;
import c_y.meknh_core.common.generator.boiler.BoilerScreen;
import c_y.meknh_core.common.gui.screen.HatchScreen;
import c_y.meknh_core.common.gui.screen.MachineScreen;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.client.event.RegisterSpriteSourceTypesEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/**
 * 客户端专用事件。
 */
@EventBusSubscriber(modid = MekNHCore.MODID, value = Dist.CLIENT)
public final class ClientEvents {

    private ClientEvents() {
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        // 退出/server 切换时清掉护盾实体选中缓存，新连接只认服务端重新同步的状态。
        c_y.meknh_core.common.shield.MagicShield.clearClient();
    }

    /**
     * 数据流体的贴图扩展（取代已删除的 {@code FluidType#initializeClient}）。
     */
    @SubscribeEvent
    public static void registerFluidTypeExtensions(RegisterClientExtensionsEvent event) {
        for (DataFluidType type : DataFluidType.instances()) {
            event.registerFluidType(type.clientExtensions(), type);
        }
        // “mek 槽位”占位流体：贴图和颜色都从栈上的化学品组件取，Mek 的管道渲染器会直接用它
        event.registerFluidType(new net.neoforged.neoforge.client.extensions.common.IClientFluidTypeExtensions() {
            private final ResourceLocation fallback = ResourceLocation.withDefaultNamespace("block/water_still");

            @Override
            public ResourceLocation getStillTexture(net.neoforged.neoforge.fluids.FluidStack stack) {
                mekanism.api.chemical.Chemical chemical = c_y.meknh_core.common.pipe.MekPipeSlotFluid.chemical(stack);
                return chemical == null ? this.fallback : chemical.getIcon();
            }

            @Override
            public ResourceLocation getFlowingTexture(net.neoforged.neoforge.fluids.FluidStack stack) {
                return getStillTexture(stack);
            }

            @Override
            public int getTintColor(net.neoforged.neoforge.fluids.FluidStack stack) {
                mekanism.api.chemical.Chemical chemical = c_y.meknh_core.common.pipe.MekPipeSlotFluid.chemical(stack);
                return chemical == null ? 0xFFFFFFFF : 0xFF000000 | (chemical.getTint() & 0xFFFFFF);
            }
        }, c_y.meknh_core.common.pipe.MekPipeSlotFluid.TYPE.get());
    }

    @SubscribeEvent
    public static void onRegisterSpriteSourceTypes(RegisterSpriteSourceTypesEvent event) {
        event.register(ResourceLocation.fromNamespaceAndPath(MekNHCore.MODID, "chemicals"), ChemicalAtlasSource.TYPE);
    }

    /**
     * 机器容器对应的界面（原版 {@code AbstractContainerScreen} 机制，与 Mekanism 一致）。
     */
    @SubscribeEvent
    public static void registerBlockEntityRenderers(
            net.neoforged.neoforge.client.event.EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(
                MultiblockRegistration.getBlockEntityType(MekNHCore.rl("primitive_blast_furnace")),
                c_y.meknh_core.client.render.PrimitiveBlastFurnaceRenderer::new);
        java.util.Set<BlockEntityType<?>> registeredVentTypes = new java.util.HashSet<>();
        for (MachineVariant variant : MachineRegistration.variants()) {
            if (!variant.level().isSteam()) {
                continue;
            }
            BlockEntityType<MachineBlockEntity> type = variant.blockEntityType().get();
            if (registeredVentTypes.add(type)) {
                event.registerBlockEntityRenderer(type,
                        c_y.meknh_core.client.render.MachineVentRenderer::new);
            }
        }
        for (BoilerRegistration.Variant variant : BoilerRegistration.variants()) {
            BlockEntityType<BoilerBlockEntity> type = variant.type().get();
            if (registeredVentTypes.add(type)) {
                event.registerBlockEntityRenderer(type,
                        c_y.meknh_core.client.render.MachineVentRenderer::new);
            }
        }
    }

    @SubscribeEvent
    public static void onRegisterMenuScreens(RegisterMenuScreensEvent event) {
        event.register(c_y.meknh_core.common.blast.PrimitiveBlastFurnaceRegistration.PRIMITIVE_BLAST_FURNACE_MENU.get(),
                c_y.meknh_core.common.blast.PrimitiveBlastFurnaceScreen::new);
        event.register(MachineRegistration.MACHINE_MENU.get(), MachineScreen::create);
        event.register(BoilerRegistration.BOILER_MENU.get(), BoilerScreen::new);
        event.register(MultiblockRegistration.HATCH_MENU.get(), HatchScreen::new);
        event.register(c_y.meknh_core.common.hull.MachineHullRegistration.HULL_MENU.get(),
                c_y.meknh_core.common.gui.screen.MachineHullScreen::new);
        event.register(MultiblockRegistration.MULTIBLOCK_MENU.get(),
                c_y.meknh_core.common.gui.screen.MultiblockScreen::new);
        event.register(c_y.meknh_core.common.coke.CokeOvenRegistration.COKE_OVEN_MENU.get(),
                c_y.meknh_core.common.coke.CokeOvenScreen::new);
    }
}
