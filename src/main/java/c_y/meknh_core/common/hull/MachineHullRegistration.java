package c_y.meknh_core.common.hull;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.common.data.voltage.VoltageTier;
import c_y.meknh_core.common.gui.menu.MachineHullMenu;
import java.util.Collection;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 机器外壳（machine hull）注册：{@code ulv_machine_hull} ~ {@code iv_machine_hull}。
 *
 * <p>ID 与 GT 一致（{@code gtceu:lv_machine_hull} 等）。外壳只是带内部 FE 缓存的方块：
 * 既不是仓室，也不能当能源仓接进多方块；它的用途是作为仓室的原材料。</p>
 */
public final class MachineHullRegistration {

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MekNHCore.MODID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MekNHCore.MODID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, MekNHCore.MODID);
    private static final DeferredRegister<MenuType<?>> MENU_TYPES =
            DeferredRegister.create(Registries.MENU, MekNHCore.MODID);

    private static final Map<VoltageTier, DeferredBlock<MachineHullBlock>> HULLS =
            new EnumMap<>(VoltageTier.class);
    private static final Map<VoltageTier, DeferredItem<BlockItem>> HULL_ITEMS =
            new EnumMap<>(VoltageTier.class);

    static {
        for (VoltageTier tier : VoltageTier.values()) {
            String path = path(tier);
            DeferredBlock<MachineHullBlock> hull = BLOCKS.registerBlock(path,
                    properties -> new MachineHullBlock(tier, properties),
                    BlockBehaviour.Properties.of()
                            .strength(5.0F, 6.0F)
                            .requiresCorrectToolForDrops()
                            .sound(SoundType.METAL));
            HULLS.put(tier, hull);
            HULL_ITEMS.put(tier, ITEMS.registerItem(path,
                    properties -> new c_y.meknh_core.common.item.VoltageBlockItem(hull.get(), properties, tier,
                            "block.meknh_core.machine_hull.description", MachineHullBlock.capacity(tier))));
        }
    }

    /**
     * 六个等级共用一个方块实体类型（等级从方块本身读）。
     */
    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<MachineHullBlockEntity>>
            HULL_BLOCK_ENTITY = BLOCK_ENTITIES.register("machine_hull", () -> BlockEntityType.Builder.of(
                    MachineHullBlockEntity::new,
                    HULLS.values().stream().map(hull -> (Block) hull.get()).toArray(Block[]::new))
                    .build(null));

    /**
     * 外壳 GUI（复制能源仓界面，去掉安全 Tab）。
     */
    public static final DeferredHolder<MenuType<?>, MenuType<MachineHullMenu>> HULL_MENU =
            MENU_TYPES.register("machine_hull", () -> new MenuType<>(
                    (net.neoforged.neoforge.network.IContainerFactory<MachineHullMenu>)
                            MachineHullMenu::new,
                    FeatureFlags.VANILLA_SET));

    private static boolean initialized;

    private MachineHullRegistration() {
    }

    public static synchronized void initialize(IEventBus bus) {
        if (initialized) {
            return;
        }
        initialized = true;
        BLOCKS.register(bus);
        ITEMS.register(bus);
        BLOCK_ENTITIES.register(bus);
        MENU_TYPES.register(bus);
        bus.addListener(MachineHullRegistration::registerCapabilities);
        bus.addListener(MachineHullRegistration::addCreativeTab);
    }

    /**
     * 外壳的注册路径，例如 {@code lv_machine_hull}。
     */
    public static String path(VoltageTier tier) {
        return tier.getSerializedName() + "_machine_hull";
    }

    /**
     * 某个等级的外壳方块。
     */
    public static DeferredBlock<MachineHullBlock> hull(VoltageTier tier) {
        return HULLS.get(tier);
    }

    /**
     * 全部等级的外壳方块（ULV..IV）。
     */
    public static Collection<DeferredBlock<MachineHullBlock>> hulls() {
        return HULLS.values();
    }

    /**
     * 方块 → 等级。
     */
    public static VoltageTier tierOf(Block block) {
        return block instanceof MachineHullBlock hull ? hull.tier() : null;
    }

    private static void registerCapabilities(RegisterCapabilitiesEvent event) {
        // 只挂 FE 能力：外壳既是充电宝（可抽出）也是电池（可输入），
        // 不让它接进多方块能量系统，因为外壳根本不在结构里。
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, HULL_BLOCK_ENTITY.get(),
                (be, side) -> be.energyStorage());
    }

    private static void addCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
            for (DeferredItem<BlockItem> item : HULL_ITEMS.values()) {
                event.accept(item.get());
            }
        }
    }
}
