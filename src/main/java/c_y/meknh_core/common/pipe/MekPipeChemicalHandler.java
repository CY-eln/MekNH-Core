package c_y.meknh_core.common.pipe;

import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.common.content.network.transmitter.MechanicalPipe;
import mekanism.common.lib.transmitter.ConnectionType;
import mekanism.common.tile.transmitter.TileEntityMechanicalPipe;
import net.minecraft.core.Direction;
import net.neoforged.neoforge.fluids.FluidStack;
import org.jetbrains.annotations.Nullable;

/**
 * 管道“mek 槽位”的化学品视图：读写都落在管道自己的流体缓冲里（占位流体编解码），
 * 传输、连接、渲染仍完全交给 Mek 的机械管道。
 */
public final class MekPipeChemicalHandler implements IChemicalHandler {

    private final TileEntityMechanicalPipe tile;

    private MekPipeChemicalHandler(TileEntityMechanicalPipe tile) {
        this.tile = tile;
    }

    /**
     * 对外暴露的化学品能力；不是本模组管道、该面没连接、或缓冲里装着真流体时返回 {@code null}。
     */
    @Nullable
    public static IChemicalHandler of(TileEntityMechanicalPipe tile, @Nullable Direction side) {
        if (!(tile.getBlockState().getBlock() instanceof MekPipeBlock)) {
            return null;
        }
        FluidStack content = tile.getTransmitter().getBufferWithFallback();
        if (!content.isEmpty() && !MekPipeSlotFluid.isSlot(content)) {
            return null;
        }
        if (side != null && tile.getTransmitter().getConnectionTypeRaw(side) == ConnectionType.NONE) {
            return null;
        }
        return new MekPipeChemicalHandler(tile);
    }

    /** 内部使用：不过滤面。 */
    public static MekPipeChemicalHandler direct(TileEntityMechanicalPipe tile) {
        return new MekPipeChemicalHandler(tile);
    }

    private MechanicalPipe pipe() {
        return this.tile.getTransmitter();
    }

    /** 整张网络的缓冲容量。 */
    public long capacity() {
        MechanicalPipe pipe = pipe();
        if (pipe.hasTransmitterNetwork()) {
            return pipe.getTransmitterNetwork().fluidTank.getCapacity();
        }
        return pipe.getCapacity();
    }

    /** 当前缓冲里的内容（含网络回退）。 */
    public FluidStack content() {
        return pipe().getBufferWithFallback();
    }

    @Override
    public int getChemicalTanks() {
        return 1;
    }

    @Override
    public ChemicalStack getChemicalInTank(int tank) {
        return MekPipeSlotFluid.decode(content());
    }

    @Override
    public void setChemicalInTank(int tank, ChemicalStack stack) {
        MechanicalPipe pipe = pipe();
        if (pipe.hasTransmitterNetwork()) {
            pipe.getTransmitterNetwork().fluidTank.setEmpty();
        } else {
            pipe.buffer.setEmpty();
        }
        if (stack != null && !stack.isEmpty()) {
            insertChemical(tank, stack, Action.EXECUTE);
        }
    }

    @Override
    public long getChemicalTankCapacity(int tank) {
        return capacity();
    }

    @Override
    public boolean isValid(int tank, ChemicalStack stack) {
        if (stack == null || stack.isEmpty()) {
            return true;
        }
        FluidStack content = content();
        if (content.isEmpty()) {
            return true;
        }
        if (!MekPipeSlotFluid.isSlot(content)) {
            return false;
        }
        var existing = MekPipeSlotFluid.chemical(content);
        return existing == null || existing == stack.getChemical();
    }

    @Override
    public ChemicalStack insertChemical(int tank, ChemicalStack stack, Action action) {
        if (stack == null || stack.isEmpty() || !isValid(tank, stack)) {
            return stack == null ? ChemicalStack.EMPTY : stack;
        }
        MechanicalPipe pipe = pipe();
        FluidStack content = pipe.getBufferWithFallback();
        long stored = content.isEmpty() ? 0L : content.getAmount();
        long amount = Math.min(stack.getAmount(), Math.max(0L, capacity() - stored));
        if (amount <= 0L) {
            return stack;
        }
        // 占位流体只允许待在“本模组管道”的网络里，避免流入外部流体网络
        if (!networkOwnedByUs(pipe)) {
            return stack;
        }
        FluidStack encoded = MekPipeSlotFluid.encode(stack.copyWithAmount(amount));
        if (encoded.isEmpty()) {
            return stack;
        }
        FluidStack remainder = pipe.takeFluid(encoded, action);
        long moved = amount - remainder.getAmount();
        return stack.copyWithAmount(stack.getAmount() - moved);
    }

    @Override
    public ChemicalStack extractChemical(int tank, long amount, Action action) {
        MechanicalPipe pipe = pipe();
        FluidStack content = pipe.getBufferWithFallback();
        if (!MekPipeSlotFluid.isSlot(content)) {
            return ChemicalStack.EMPTY;
        }
        int toDrain = (int)Math.min(Integer.MAX_VALUE, Math.min(amount, content.getAmount()));
        if (toDrain <= 0) {
            return ChemicalStack.EMPTY;
        }
        FluidStack drained;
        if (pipe.hasTransmitterNetwork()) {
            drained = pipe.getTransmitterNetwork().fluidTank.extract(toDrain, action, AutomationType.INTERNAL);
        } else {
            drained = pipe.buffer.extract(toDrain, action, AutomationType.INTERNAL);
        }
        return MekPipeSlotFluid.decode(drained);
    }

    /**
     * 网络里是否只有本模组管道；混入 Mek/其它模组的机械管道时不允许写占位流体。
     */
    public static boolean networkOwnedByUs(MechanicalPipe pipe) {
        if (!pipe.hasTransmitterNetwork()) {
            return true;
        }
        for (MechanicalPipe other : pipe.getTransmitterNetwork().getTransmitters()) {
            if (!(other.getTransmitterTile().getBlockState().getBlock() instanceof MekPipeBlock)) {
                return false;
            }
        }
        return true;
    }
}
