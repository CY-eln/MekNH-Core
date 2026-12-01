package c_y.meknh_core.common.pipe;

import c_y.meknh_core.MekNHCore;
import mekanism.api.MekanismAPI;
import mekanism.api.chemical.Chemical;
import mekanism.api.chemical.ChemicalStack;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.fluids.BaseFlowingFluid;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import org.jetbrains.annotations.Nullable;

/**
 * “mek 槽位”的占位流体：把化学品编码成一滴流体，让管道继续由 Mek 的机械管道原生搬运/渲染/连接。
 *
 * <p>缓冲区里只放 {@link FluidStack}：真流体就是原样；化学品是 {@code meknh_core:mek_slot}
 * + {@link #CHEMICAL_ID} 组件。Mek 的 {@code FluidStack.isSameFluidSameComponents} 会连组件一起比较，
 * 所以不同化学品、流体↔化学品本来就不会并网；渲染拿的仍是化学品的图集贴图与颜色（见客户端扩展）。</p>
 *
 * <p>该流体不注册桶/液体方块，也不会出现在 JEI 里（JEI 侧还会额外移除一次）。</p>
 */
public final class MekPipeSlotFluid {

    public static final String DESCRIPTION_ID = "fluid_type." + MekNHCore.MODID + ".mek_slot";

    public static final DeferredRegister<FluidType> TYPES =
            DeferredRegister.create(NeoForgeRegistries.Keys.FLUID_TYPES, MekNHCore.MODID);
    public static final DeferredRegister<Fluid> FLUIDS =
            DeferredRegister.create(Registries.FLUID, MekNHCore.MODID);
    public static final DeferredRegister<DataComponentType<?>> COMPONENTS =
            DeferredRegister.create(Registries.DATA_COMPONENT_TYPE, MekNHCore.MODID);

    /** 占位流体里记录的化学品 id；参与 Network 同步与流体栈比较。 */
    public static final DeferredHolder<DataComponentType<?>, DataComponentType<ResourceLocation>> CHEMICAL_ID =
            COMPONENTS.register("pipe_slot_chemical", () -> DataComponentType.<ResourceLocation>builder()
                    .persistent(ResourceLocation.CODEC)
                    .networkSynchronized(ResourceLocation.STREAM_CODEC)
                    .build());

    public static final DeferredHolder<FluidType, FluidType> TYPE = TYPES.register("mek_slot",
            () -> new FluidType(FluidType.Properties.create().descriptionId(DESCRIPTION_ID)));

    private static BaseFlowingFluid.Properties properties;
    public static final DeferredHolder<Fluid, BaseFlowingFluid.Source> SOURCE =
            FLUIDS.register("mek_slot", () -> new BaseFlowingFluid.Source(properties));
    public static final DeferredHolder<Fluid, BaseFlowingFluid.Flowing> FLOWING =
            FLUIDS.register("mek_slot_flowing", () -> new BaseFlowingFluid.Flowing(properties));

    static {
        properties = new BaseFlowingFluid.Properties(TYPE, SOURCE, FLOWING);
    }

    private MekPipeSlotFluid() {
    }

    public static void initialize(IEventBus bus) {
        TYPES.register(bus);
        FLUIDS.register(bus);
        COMPONENTS.register(bus);
    }

    /** 这滴流体是不是“化学品占位流体”。 */
    public static boolean isSlot(FluidStack stack) {
        return !stack.isEmpty() && stack.getFluid() == SOURCE.get();
    }

    /** 占位流体里记录的化学品 id；不是占位流体时为 {@code null}。 */
    @Nullable
    public static ResourceLocation chemicalId(FluidStack stack) {
        return isSlot(stack) ? stack.get(CHEMICAL_ID.get()) : null;
    }

    /** 占位流体对应的化学品；无效时返回 {@code null}。 */
    @Nullable
    public static Chemical chemical(FluidStack stack) {
        ResourceLocation id = chemicalId(stack);
        if (id == null) {
            return null;
        }
        Chemical chemical = MekanismAPI.CHEMICAL_REGISTRY.get(id);
        return chemical == null || chemical == MekanismAPI.EMPTY_CHEMICAL_HOLDER.value() ? null : chemical;
    }

    /** 化学品 → 占位流体；数量按 mB 原样保留。 */
    public static FluidStack encode(ChemicalStack chemical) {
        if (chemical == null || chemical.isEmpty()) {
            return FluidStack.EMPTY;
        }
        ResourceLocation id = MekanismAPI.CHEMICAL_REGISTRY.getKey(chemical.getChemical());
        if (id == null) {
            return FluidStack.EMPTY;
        }
        FluidStack stack = new FluidStack(SOURCE.get(), (int)Math.min(Integer.MAX_VALUE, chemical.getAmount()));
        stack.set(CHEMICAL_ID.get(), id);
        return stack;
    }

    /** 占位流体 → 化学品；不是占位流体或化学品失效时返回 {@link ChemicalStack#EMPTY}。 */
    public static ChemicalStack decode(FluidStack stack) {
        Chemical chemical = chemical(stack);
        if (chemical == null) {
            return ChemicalStack.EMPTY;
        }
        return new ChemicalStack(MekanismAPI.CHEMICAL_REGISTRY.wrapAsHolder(chemical), stack.getAmount());
    }
}
