package c_y.meknh_core.common.pipe;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.api.pipe.PipeConnections;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTabs;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import c_y.meknh_core.mixin.mek.pipe.BlockEntityTypeAccessor;

/** 数据驱动 FE 电缆注册（data/addon/pipe/fe/*.json）。 */
public final class FePipeRegistration {

    public static final String ADDON_DATA_DIRECTORY = "addon";
    public static final String PIPE_DIRECTORY = "pipe/fe";

    private static final Map<ResourceLocation, FePipeDefinition> DEFINITIONS = new LinkedHashMap<>();
    private static final Map<ResourceLocation, DeferredBlock<FeCableBlock>> BLOCKS = new LinkedHashMap<>();
    private static final List<DeferredItem<BlockItem>> ITEMS = new ArrayList<>();

    private static final DeferredRegister.Blocks BLOCK_REGISTER = DeferredRegister.createBlocks(MekNHCore.MODID);
    private static final DeferredRegister.Items ITEM_REGISTER = DeferredRegister.createItems(MekNHCore.MODID);

    private static boolean initialized;

    private FePipeRegistration() {
    }

    public static synchronized void initialize(IEventBus bus) {
        if (initialized) {
            return;
        }
        initialized = true;
        BLOCK_REGISTER.register(bus);
        ITEM_REGISTER.register(bus);
        bus.addListener(FePipeRegistration::addCreativeTab);
        bus.addListener(FePipeRegistration::commonSetup);
        // 必须在其它模组之前注册，否则 Mek 自己的严格能量能力会先命中我们的电缆方块。
        bus.addListener(net.neoforged.bus.api.EventPriority.HIGHEST, FePipeRegistration::registerCapabilities);
    }

    public static synchronized boolean register(FePipeDefinition definition) {
        if (!initialized) {
            throw new IllegalStateException("FePipeRegistration has not been initialized");
        }
        if (DEFINITIONS.containsKey(definition.id())) {
            return false;
        }
        DEFINITIONS.put(definition.id(), definition);
        String path = definition.id().getPath();
        DeferredBlock<FeCableBlock> block = BLOCK_REGISTER.register(path, () -> new FeCableBlock(definition));
        BLOCKS.put(definition.id(), block);
        DeferredItem<BlockItem> item = ITEM_REGISTER.registerItem(path,
                properties -> new PipeBlockItem(block.get(), properties));
        ITEMS.add(item);
        return true;
    }

    public static List<FePipeDefinition> definitions() {
        return List.copyOf(DEFINITIONS.values());
    }

    private static void registerCapabilities(net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent event) {
        // 电缆本身不参与传输，只保留一个「入口缓存」：外来 FE / Mek 严格能量推进来，
        // 由 FeEnergyNet 按电缆等级折算成安培发出去。
        // 必须在 Mek 之前注册：能力提供者是按注册顺序取第一个非 null 的。
        event.registerBlockEntity(net.neoforged.neoforge.capabilities.Capabilities.EnergyStorage.BLOCK,
                mekanism.common.registries.MekanismTileEntityTypes.BASIC_UNIVERSAL_CABLE.get(),
                (blockEntity, side) -> feInbox(blockEntity, side));
        event.registerBlockEntity(mekanism.common.capabilities.Capabilities.STRICT_ENERGY.block(),
                mekanism.common.registries.MekanismTileEntityTypes.BASIC_UNIVERSAL_CABLE.get(),
                (blockEntity, side) -> strictInbox(blockEntity, side));
    }

    private static net.neoforged.neoforge.energy.IEnergyStorage feInbox(
            net.minecraft.world.level.block.entity.BlockEntity blockEntity, net.minecraft.core.Direction side) {
        if (!(blockEntity instanceof FeCableAccess access) || access.meknh_core$feDefinition() == null) {
            return null;
        }
        // 不能用 null 表示断开：NeoForge 会继续询问后面的 Mekanism 能力提供者，
        // 从而把原生通用线缆的能量能力暴露到未连接的面。这里返回一个拒绝收发的入口缓存。
        boolean enabled = side == null || PipeConnections.isConnectionEnabled(blockEntity, side);
        long capacity = inboxCapacity(access.meknh_core$feDefinition());
        return new net.neoforged.neoforge.energy.IEnergyStorage() {
            @Override
            public int receiveEnergy(int maxReceive, boolean simulate) {
                if (!enabled) {
                    return 0;
                }
                long space = capacity - access.meknh_core$inbox();
                long accepted = Math.min(space, maxReceive);
                if (accepted <= 0L) {
                    return 0;
                }
                if (!simulate) {
                    access.meknh_core$setInbox(access.meknh_core$inbox() + accepted);
                }
                return (int) accepted;
            }

            @Override
            public int extractEnergy(int maxExtract, boolean simulate) {
                return 0;
            }

            @Override
            public int getEnergyStored() {
                if (!enabled) {
                    return 0;
                }
                return (int) Math.min(Integer.MAX_VALUE, access.meknh_core$inbox());
            }

            @Override
            public int getMaxEnergyStored() {
                return (int) capacity;
            }

            @Override
            public boolean canExtract() {
                return false;
            }

            @Override
            public boolean canReceive() {
                return enabled;
            }
        };
    }

    private static mekanism.api.energy.IStrictEnergyHandler strictInbox(
            net.minecraft.world.level.block.entity.BlockEntity blockEntity, net.minecraft.core.Direction side) {
        if (!(blockEntity instanceof FeCableAccess access) || access.meknh_core$feDefinition() == null) {
            return null;
        }
        boolean enabled = side == null || PipeConnections.isConnectionEnabled(blockEntity, side);
        long capacity = inboxCapacity(access.meknh_core$feDefinition());
        return new mekanism.api.energy.IStrictEnergyHandler() {
            @Override
            public int getEnergyContainerCount() {
                return 1;
            }

            @Override
            public long getEnergy(int container) {
                if (!enabled) {
                    return 0L;
                }
                return Math.round(access.meknh_core$inbox() * FeEnergyNet.JOULE_PER_FE);
            }

            @Override
            public void setEnergy(int container, long energy) {
            }

            @Override
            public long getMaxEnergy(int container) {
                return Math.round(capacity * FeEnergyNet.JOULE_PER_FE);
            }

            @Override
            public long getNeededEnergy(int container) {
                if (!enabled) {
                    return 0L;
                }
                return Math.max(0L, this.getMaxEnergy(container) - this.getEnergy(container));
            }

            @Override
            public long insertEnergy(int container, long amount, mekanism.api.Action action) {
                if (!enabled || amount <= 0L) {
                    return amount;
                }
                long wanted = Math.round(amount / FeEnergyNet.JOULE_PER_FE);
                long space = capacity - access.meknh_core$inbox();
                long accepted = Math.min(space, wanted);
                if (accepted <= 0L) {
                    return amount;
                }
                if (action.execute()) {
                    access.meknh_core$setInbox(access.meknh_core$inbox() + accepted);
                }
                return amount - Math.round(accepted * FeEnergyNet.JOULE_PER_FE);
            }

            @Override
            public long extractEnergy(int container, long amount, mekanism.api.Action action) {
                return 0L;
            }
        };
    }

    /**
     * 入口缓存容量 = 一包（耐压 × 额定安培）。
     */
    private static long inboxCapacity(FePipeDefinition definition) {
        long capacity = definition.tier().voltage() * definition.amperage();
        return Math.max(1L, Math.min(Integer.MAX_VALUE, capacity));
    }

    private static void commonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            BlockEntityTypeAccessor accessor = (BlockEntityTypeAccessor) (Object)
                    mekanism.common.registries.MekanismTileEntityTypes.BASIC_UNIVERSAL_CABLE.get();
            java.util.Set<net.minecraft.world.level.block.Block> valid =
                    new java.util.HashSet<>(accessor.meknh_core$validBlocks());
            for (DeferredBlock<FeCableBlock> block : BLOCKS.values()) {
                valid.add(block.get());
            }
            accessor.meknh_core$setValidBlocks(java.util.Set.copyOf(valid));
        });
    }

    private static void addCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.REDSTONE_BLOCKS) {
            for (DeferredItem<BlockItem> item : ITEMS) {
                event.accept(item.get());
            }
        }
    }
}
