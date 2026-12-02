package c_y.meknh_core.api.casing;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.common.casing.FireboxCasingBlock;
import c_y.meknh_core.common.casing.PumpFacingBlock;
import c_y.meknh_core.common.casing.PrimitivePumpControllerBlock;
import c_y.meknh_core.api.multiblock.MultiblockRegistration;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 格雷风格外壳方块注册。
 *
 * <p>方块 ID 与 GTCEu 保持一致（去掉 {@code gtceu:} 命名空间），方便配方/多方块按名称对应：
 * 蒸汽外壳、燃烧室外壳，以及原始水泵、平台、防腐木框架和水泵仓。</p>
 */
public final class CasingRegistration {

    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(MekNHCore.MODID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MekNHCore.MODID);

    private static boolean initialized;

    /** 蒸汽机器外壳（青铜板材砖）。 */
    public static final DeferredBlock<Block> STEAM_MACHINE_CASING = BLOCKS.register("steam_machine_casing",
            () -> new Block(BlockBehaviour.Properties.of()
                    .strength(5.0F, 6.0F)
                    .requiresCorrectToolForDrops()
                    .sound(SoundType.METAL)));

    /** 青铜燃烧室外壳，带点燃状态。 */
    public static final DeferredBlock<FireboxCasingBlock> BRONZE_FIREBOX_CASING =
            BLOCKS.register("bronze_firebox_casing",
                    () -> new FireboxCasingBlock(BlockBehaviour.Properties.of()
                            .strength(5.0F, 6.0F)
                            .requiresCorrectToolForDrops()
                            .sound(SoundType.METAL)
                            .lightLevel(state -> state.getValue(FireboxCasingBlock.ACTIVE) ? 15 : 0)));

    /** 砖砌青铜外壳（对应 GT 的 bronze_brick_casing）。 */
    public static final DeferredBlock<Block> BRONZE_BRICK_CASING = BLOCKS.register("bronze_brick_casing",
            () -> new Block(BlockBehaviour.Properties.of()
                    .strength(5.0F, 6.0F)
                    .requiresCorrectToolForDrops()
                    .sound(SoundType.METAL)));

    /** 青铜齿轮箱（对应 GT 的 {@code gtceu:bronze_gearbox}）。 */
    public static final DeferredBlock<Block> BRONZE_GEARBOX = BLOCKS.register("bronze_gearbox",
            () -> new Block(BlockBehaviour.Properties.of()
                    .strength(5.0F, 6.0F)
                    .requiresCorrectToolForDrops()
                    .sound(SoundType.METAL)));

    /** 锻铁砖壁外壳（对应 GT 的 {@code gtceu:wrought_iron_brick_casing}）。 */
    public static final DeferredBlock<Block> WROUGHT_IRON_BRICK_CASING = BLOCKS.register("wrought_iron_brick_casing",
            () -> new Block(BlockBehaviour.Properties.of()
                    .strength(5.0F, 6.0F)
                    .requiresCorrectToolForDrops()
                    .sound(SoundType.METAL)));

    /** 青铜机器外壳（对应 GT 的 {@code gtceu:bronze_machine_casing}）。 */
    public static final DeferredBlock<Block> BRONZE_MACHINE_CASING = BLOCKS.register("bronze_machine_casing",
            () -> new Block(BlockBehaviour.Properties.of()
                    .strength(5.0F, 6.0F)
                    .requiresCorrectToolForDrops()
                    .sound(SoundType.METAL)));

    /** 青铜管道外壳（对应 GT 的 {@code gtceu:bronze_pipe_casing}）。 */
    public static final DeferredBlock<Block> BRONZE_PIPE_CASING = BLOCKS.register("bronze_pipe_casing",
            () -> new Block(BlockBehaviour.Properties.of()
                    .strength(5.0F, 6.0F)
                    .requiresCorrectToolForDrops()
                    .sound(SoundType.METAL)));

    /**
     * 青铜框架（对应 GT 的 {@code gtceu:bronze_frame}）。
     *
     * <p>名字以 {@code _frame} 结尾，会由 {@code FrameBlockMixin} 自动补上框架碰撞箱与攀爬能力，
     * 不需要在这里单独注册行为。</p>
     */
    public static final DeferredBlock<Block> BRONZE_FRAME = BLOCKS.register("bronze_frame",
            () -> new Block(BlockBehaviour.Properties.of()
                    .strength(4.0F, 6.0F)
                    .requiresCorrectToolForDrops()
                    .sound(SoundType.METAL)
                    .noOcclusion()));

    public static final DeferredItem<BlockItem> STEAM_MACHINE_CASING_ITEM =
            ITEMS.registerItem("steam_machine_casing",
                    properties -> new BlockItem(STEAM_MACHINE_CASING.get(), properties));

    public static final DeferredItem<BlockItem> BRONZE_FIREBOX_CASING_ITEM =
            ITEMS.registerItem("bronze_firebox_casing",
                    properties -> new BlockItem(BRONZE_FIREBOX_CASING.get(), properties));

    /** 与 GTCEu 对应的泵结构方块，仅注册方块与外观。 */
    public static final DeferredItem<BlockItem> BRONZE_BRICK_CASING_ITEM =
            ITEMS.registerItem("bronze_brick_casing",
                    properties -> new BlockItem(BRONZE_BRICK_CASING.get(), properties));

    public static final DeferredItem<BlockItem> WROUGHT_IRON_BRICK_CASING_ITEM =
            ITEMS.registerItem("wrought_iron_brick_casing",
                    properties -> new BlockItem(WROUGHT_IRON_BRICK_CASING.get(), properties));

    public static final DeferredItem<BlockItem> BRONZE_MACHINE_CASING_ITEM =
            ITEMS.registerItem("bronze_machine_casing",
                    properties -> new BlockItem(BRONZE_MACHINE_CASING.get(), properties));

    public static final DeferredItem<BlockItem> BRONZE_PIPE_CASING_ITEM =
            ITEMS.registerItem("bronze_pipe_casing",
                    properties -> new BlockItem(BRONZE_PIPE_CASING.get(), properties));

    public static final DeferredItem<BlockItem> BRONZE_FRAME_ITEM =
            ITEMS.registerItem("bronze_frame",
                    properties -> new BlockItem(BRONZE_FRAME.get(), properties));

    public static final DeferredItem<BlockItem> BRONZE_GEARBOX_ITEM =
            ITEMS.registerItem("bronze_gearbox",
                    properties -> new BlockItem(BRONZE_GEARBOX.get(), properties));

    public static final ResourceLocation PRIMITIVE_PUMP_ID = MekNHCore.rl("primitive_pump");

    public static final DeferredBlock<Block> PRIMITIVE_PUMP = BLOCKS.register("primitive_pump",
            () -> MultiblockRegistration.controllerDefinition(PRIMITIVE_PUMP_ID) != null
                    ? new PrimitivePumpControllerBlock(BlockBehaviour.Properties.of()
                    .strength(2.0F, 3.0F).sound(SoundType.WOOD))
                    : new PumpFacingBlock(BlockBehaviour.Properties.of()
                    .strength(2.0F, 3.0F).sound(SoundType.WOOD)));
    public static final DeferredBlock<Block> PUMP_DECK = BLOCKS.register("pump_deck",
            () -> new Block(BlockBehaviour.Properties.of().strength(2.0F, 3.0F).sound(SoundType.WOOD)));
    public static final DeferredBlock<Block> TREATED_WOOD_FRAME = BLOCKS.register("treated_wood_frame",
            () -> new Block(BlockBehaviour.Properties.of().strength(2.0F, 3.0F).sound(SoundType.WOOD).noOcclusion()));
    public static final DeferredBlock<Block> TREATED_WOOD_PLANKS = BLOCKS.register("treated_wood_planks",
            () -> new Block(BlockBehaviour.Properties.of().strength(2.0F, 3.0F).sound(SoundType.WOOD)));
    public static final DeferredItem<Item> TREATED_WOOD_ROD = ITEMS.registerSimpleItem("treated_wood_rod");

    public static final DeferredItem<BlockItem> PRIMITIVE_PUMP_ITEM =
            ITEMS.registerItem("primitive_pump", properties ->
                    new c_y.meknh_core.api.multiblock.MultiblockBlockItem(PRIMITIVE_PUMP.get(), properties));
    public static final DeferredItem<BlockItem> PUMP_DECK_ITEM =
            ITEMS.registerItem("pump_deck", properties -> new BlockItem(PUMP_DECK.get(), properties));
    public static final DeferredItem<BlockItem> TREATED_WOOD_FRAME_ITEM =
            ITEMS.registerItem("treated_wood_frame", properties -> new BlockItem(TREATED_WOOD_FRAME.get(), properties));
    public static final DeferredItem<BlockItem> TREATED_WOOD_PLANKS_ITEM =
            ITEMS.registerItem("treated_wood_planks",
                    properties -> new BlockItem(TREATED_WOOD_PLANKS.get(), properties));

    private CasingRegistration() {
    }

    public static synchronized void initialize(IEventBus bus) {
        if (initialized) {
            return;
        }
        initialized = true;
        BLOCKS.register(bus);
        ITEMS.register(bus);
        bus.addListener(CasingRegistration::addCreativeTab);
    }

    private static void addCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.BUILDING_BLOCKS) {
            event.accept(STEAM_MACHINE_CASING_ITEM.get());
            event.accept(BRONZE_BRICK_CASING_ITEM.get());
            event.accept(BRONZE_MACHINE_CASING_ITEM.get());
            event.accept(BRONZE_PIPE_CASING_ITEM.get());
            event.accept(BRONZE_FRAME_ITEM.get());
            event.accept(BRONZE_GEARBOX_ITEM.get());
            event.accept(WROUGHT_IRON_BRICK_CASING_ITEM.get());
            event.accept(BRONZE_FIREBOX_CASING_ITEM.get());
            event.accept(PRIMITIVE_PUMP_ITEM.get());
            event.accept(PUMP_DECK_ITEM.get());
            event.accept(TREATED_WOOD_FRAME_ITEM.get());
            event.accept(TREATED_WOOD_PLANKS_ITEM.get());
        } else if (event.getTabKey() == CreativeModeTabs.INGREDIENTS) {
            event.accept(TREATED_WOOD_ROD.get());
        }
    }
}
