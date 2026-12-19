package c_y.meknh_core.common.integration.jade;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.api.machine.MachineBlockEntity;
import c_y.meknh_core.common.pipe.MekPipeBlock;
import c_y.meknh_core.common.pipe.FeCableAccess;
import c_y.meknh_core.common.pipe.MekPipeDefinitionHolder;
import c_y.meknh_core.api.machine.MachineItemHandler;
import c_y.meknh_core.api.multiblock.MultiblockControllerBlockEntity;
import c_y.meknh_core.api.multiblock.MultiblockPartBlockEntity;
import c_y.meknh_core.common.coke.CokeOvenControllerBlockEntity;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalTank;
import mekanism.common.integration.lookingat.ChemicalElement;
import mekanism.common.integration.lookingat.EnergyElement;
import mekanism.common.integration.lookingat.FluidElement;
import mekanism.common.integration.lookingat.jade.JadeLookingAtHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.IServerDataProvider;

/**
 * 通用 Jade 数据桥：把本模组的流体/化学品罐转换成 Mekanism Jade 渲染器认识的 {@code MEK_DATA}。
 *
 * <p>之前只有锅炉注册了 provider，水泵仓以及普通机器里的罐体没有数据，所以 Jade 会显示为空。
 * 这里统一覆盖所有自带非物品罐的方块实体。</p>
 */
public final class MeknhTankJadeDataProvider implements IServerDataProvider<BlockAccessor> {

    public static final MeknhTankJadeDataProvider INSTANCE = new MeknhTankJadeDataProvider();

    private static final ResourceLocation UID = MekNHCore.rl("tank_data");

    private MeknhTankJadeDataProvider() {
    }

    @Override
    public ResourceLocation getUid() {
        return UID;
    }

    @Override
    public void appendServerData(CompoundTag data, BlockAccessor accessor) {
        BlockEntity blockEntity = accessor.getBlockEntity();
        if (blockEntity == null) {
            return;
        }
        JadeLookingAtHelper helper = new JadeLookingAtHelper(accessor.getLevel().registryAccess());
        // 注意：本 provider 和 Mek 自带的 JadeDataProvider 都往 MEK_DATA 这一把 key 写，
        // 后写的会覆盖先写的。所以这里必须把能量也一起写进来，否则有储罐的机器
        // （压缩机等）会只剩空储罐、能量条消失。
        boolean added = addEnergy(helper, blockEntity);
        if (blockEntity instanceof MultiblockPartBlockEntity part) {
            // 单个仓室：能量 + 物品 + 流体/化学品，和控制器里汇总的格式保持一致。
            added |= addPartContents(helper, part, false, true);
        } else if (blockEntity instanceof MachineBlockEntity machine) {
            added |= addMachineTanks(helper, machine);
        } else if (blockEntity instanceof CokeOvenControllerBlockEntity oven) {
            added |= addFluid(helper, oven.creosoteTank());
        } else if (blockEntity instanceof mekanism.common.tile.transmitter.TileEntityMechanicalPipe pipe
                && pipe.getBlockState().getBlock() instanceof MekPipeBlock) {
            added |= addPipeSlot(helper, pipe);
        } else if (blockEntity instanceof mekanism.common.tile.transmitter.TileEntityUniversalCable
                && blockEntity instanceof FeCableAccess access) {
            added |= addCableInfo(helper, access);
        }
        if (!added) {
            return;
        }
        if (added) {
            helper.finalizeData(data);
        }
    }

    /**
     * 机器能量条：Mek 的 EnergyElement 用 J，这里按 1 FE = 2.5 J 换算。
     */
    private static boolean addEnergy(JadeLookingAtHelper helper, BlockEntity blockEntity) {
        if (blockEntity instanceof MachineBlockEntity machine && machine.energyStorage() != null) {
            long stored = Math.round(machine.energyStorage().getEnergyStored() * 2.5D);
            long capacity = Math.round(machine.energyStorage().getMaxEnergyStored() * 2.5D);
            helper.addEnergyElement(new EnergyElement(stored, capacity));
            return true;
        }
        return false;
    }

    /**
     * 仓室内容物：能量条 + 流体/化学品罐（可选物品文本）。
     *
     * <p>控制器汇总仓室内容物时复用这里，保证单个仓室和控制器里显示的单位/格式一致。</p>
     *
     * @param includeItems 是否把物品总线的内容按文本列出。直接看仓室时为 {@code false}：
     *                     Jade 自带带图标的物品展示，再补一份会重复；控制器没有自带展示，才需要补。
     */
    public static boolean addPartContents(JadeLookingAtHelper helper, MultiblockPartBlockEntity part,
                                          boolean includeItems, boolean useControllerStorage) {
        // 部分多方块（焦炉、土高炉）的存储挂在控制器身上，仓室只是代理：反向去控制器取。
        if (useControllerStorage && part.items() == null && part.chemicalTank() == null && part.fluidTank() == null) {
            MultiblockControllerBlockEntity controller = part.linkedController();
            if (controller != null) {
                // 物品不用补：仓室的物品能力本身就是控制器的代理，Jade 自带的物品列已经显示了。
                FluidTank ownTank = controller.ownFluidTank();
                return ownTank != null && addFluid(helper, ownTank);
            }
        }
        boolean added = false;
        if (part.energyStorage() != null) {
            long stored = Math.round(part.energyStorage().getEnergyStored() * 2.5D);
            long capacity = Math.round(part.energyStorage().getMaxEnergyStored() * 2.5D);
            helper.addEnergyElement(new EnergyElement(stored, capacity));
            added = true;
        }
        if (includeItems) {
            added |= addPartItems(helper, part);
        }
        // 罐：优先显示「真的有东西」的那个。水泵仓的化学品罐永远是空的，
        // 水在流体罐里；反过来蒸汽仓只有化学品罐。
        IChemicalTank chemical = part.chemicalTank();
        FluidTank fluid = part.fluidTank();
        if (chemical != null && chemical.getStored() > 0L) {
            added |= addChemical(helper, chemical);
        } else if (fluid != null && !fluid.isEmpty()) {
            added |= addFluid(helper, fluid);
        } else if (chemical != null) {
            added |= addChemical(helper, chemical);
        } else if (fluid != null) {
            added |= addFluid(helper, fluid);
        }
        return added;
    }

    /**
     * 物品总线里的物品：Mek 的 Jade 元素只有能量/流体/化学品，物品只能按文本列出。
     */
    private static boolean addPartItems(JadeLookingAtHelper helper, MultiblockPartBlockEntity part) {
        return addItems(helper, part.items());
    }

    private static boolean addItems(JadeLookingAtHelper helper, MachineItemHandler items) {
        if (items == null) {
            return false;
        }
        boolean added = false;
        for (int slot = 0; slot < items.getSlots(); slot++) {
            net.minecraft.world.item.ItemStack stack = items.getStackInSlot(slot);
            if (stack.isEmpty()) {
                continue;
            }
            helper.addText(net.minecraft.network.chat.Component.literal(stack.getCount() + " × ")
                    .append(stack.getHoverName()));
            added = true;
        }
        return added;
    }

    private static boolean addPartTanks(JadeLookingAtHelper helper, MultiblockPartBlockEntity part) {
        boolean added = false;
        FluidTank fluidTank = part.fluidTank();
        IChemicalTank chemicalTank = part.chemicalTank();
        if (fluidTank != null && !fluidTank.isEmpty()) {
            added |= addFluid(helper, fluidTank);
        }
        if (chemicalTank != null && chemicalTank.getStored() > 0L) {
            added |= addChemical(helper, chemicalTank);
        }
        if (!added && fluidTank != null && fluidTank.getCapacity() > 0) {
            added = addFluid(helper, fluidTank);
        }
        return added;
    }

    private static boolean addMachineTanks(JadeLookingAtHelper helper, MachineBlockEntity machine) {
        boolean added = false;
        if (machine.inputFluidTank() != null && !machine.inputFluidTank().isEmpty()) {
            added |= addFluid(helper, machine.inputFluidTank());
        }
        if (machine.outputFluidTank() != null && !machine.outputFluidTank().isEmpty()) {
            added |= addFluid(helper, machine.outputFluidTank());
        }
        if (machine.inputGasTank() != null && machine.inputGasTank().getStored() > 0L) {
            added |= addChemical(helper, machine.inputGasTank());
        }
        if (machine.outputGasTank() != null && machine.outputGasTank().getStored() > 0L) {
            added |= addChemical(helper, machine.outputGasTank());
        }
        if (machine.steamTank() != null && machine.steamTank().getStored() > 0L) {
            added |= addChemical(helper, machine.steamTank());
        }
        if (!added) {
            if (machine.inputFluidTank() != null) {
                added = addFluid(helper, machine.inputFluidTank());
            } else if (machine.inputGasTank() != null) {
                added = addChemical(helper, machine.inputGasTank());
            }
        }
        return added;
    }

    /** 管道只显示一个“mek 槽位”：缓冲里是占位流体时显示化学品，否则显示流体（空也显示一个空槽）。 */
    private static boolean addPipeSlot(JadeLookingAtHelper helper,
                                       mekanism.common.tile.transmitter.TileEntityMechanicalPipe pipe) {
        long capacity = pipe.getBlockState().getBlock() instanceof MekPipeDefinitionHolder holder
                ? holder.meknh_core$definition().capacity() : 0L;
        c_y.meknh_core.common.pipe.MekPipeChemicalHandler handler =
                c_y.meknh_core.common.pipe.MekPipeChemicalHandler.direct(pipe);
        mekanism.api.chemical.ChemicalStack chemical =
                c_y.meknh_core.common.pipe.MekPipeSlotFluid.decode(handler.content());
        if (!chemical.isEmpty()) {
            helper.addChemicalElement(new ChemicalElement(chemical, handler.capacity()));
            return true;
        }
        helper.addFluidElement(new FluidElement(handler.content(), (int) Math.min(Integer.MAX_VALUE, capacity)));
        return true;
    }

    /** FE 电缆不存能量，只显示耐压与额定电流。 */
    private static boolean addCableInfo(JadeLookingAtHelper helper, FeCableAccess access) {
        c_y.meknh_core.common.pipe.FePipeDefinition definition = access.meknh_core$feDefinition();
        if (definition == null) {
            return false;
        }
        helper.addText(Component.translatable("gui.meknh_core.jade.voltage", definition.tier().voltage()));
        helper.addText(Component.translatable("gui.meknh_core.jade.amperage", definition.amperage()));
        return true;
    }

    private static boolean addFluid(JadeLookingAtHelper helper, FluidTank tank) {
        if (tank == null || tank.getCapacity() <= 0) {
            return false;
        }
        FluidStack stack = tank.getFluid();
        helper.addFluidElement(new FluidElement(stack, tank.getCapacity()));
        return true;
    }

    private static boolean addChemical(JadeLookingAtHelper helper, IChemicalTank tank) {
        if (tank == null || tank.getCapacity() <= 0L) {
            return false;
        }
        ChemicalStack stack = tank.getStack();
        helper.addChemicalElement(new ChemicalElement(stack, tank.getCapacity()));
        return true;
    }
}
