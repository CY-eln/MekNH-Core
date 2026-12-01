package c_y.meknh_core.mixin.mek.pipe;

import c_y.meknh_core.common.pipe.MekPipeBlock;
import c_y.meknh_core.common.pipe.MekPipeChemicalHandler;
import c_y.meknh_core.common.pipe.MekPipeDefinitionHolder;
import c_y.meknh_core.common.pipe.MekPipeSlotFluid;
import mekanism.api.Action;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalHandler;
import mekanism.common.content.network.transmitter.MechanicalPipe;
import mekanism.common.lib.transmitter.ConnectionType;
import mekanism.common.tile.transmitter.TileEntityMechanicalPipe;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.fluids.FluidStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * “mek 槽位”的化学品端点搬运。
 *
 * <p>管道之间的传输、渲染、连接仍然完全由 Mek 的机械管道负责；这里只做 Mek 自己不会做的事：
 * 在 PULL/PUSH 的面上和化学品的 {@code IChemicalHandler} 交换内容，并按内容类型变化刷新连接。</p>
 */
@Mixin(TileEntityMechanicalPipe.class)
public abstract class TileEntityMechanicalPipeMixin {

    /** 内容类型：0 空 / 1 化学品占位流体 / 2 真流体。 */
    @Unique
    private static final java.util.Map<TileEntityMechanicalPipe, Integer> MEKNH$KIND = new java.util.WeakHashMap<>();

    @Inject(method = "onUpdateServer", at = @At("TAIL"))
    private void meknh_core$tickSlot(CallbackInfo ci) {
        TileEntityMechanicalPipe self = (TileEntityMechanicalPipe)(Object)this;
        if (!(self.getBlockState().getBlock() instanceof MekPipeBlock)) {
            return;
        }
        Level level = self.getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        MechanicalPipe pipe = self.getTransmitter();
        FluidStack content = pipe.getBufferWithFallback();
        int kind = content.isEmpty() ? 0 : (MekPipeSlotFluid.isSlot(content) ? 1 : 2);
        Integer previous = MEKNH$KIND.put(self, kind);
        if (previous == null || previous != kind) {
            // 内容类型变了，流体/化学品两种 capability 与 acceptor 连接都要重新校验
            self.invalidateCapabilityAll(Capabilities.FluidHandler.BLOCK);
            self.invalidateCapabilityAll(mekanism.common.capabilities.Capabilities.CHEMICAL.block());
            for (Direction side : Direction.values()) {
                // 让网络的 acceptor 缓存重新取一次（装化学品时要丢掉流体 acceptor）
                pipe.markDirtyAcceptor(side);
            }
            pipe.refreshConnections();
        }
        if (kind != 2) {
            // 空管道也要能 PULL 化学品，所以空/化学品两种状态都跑端点搬运
            meknh_core$moveChemical(self, pipe);
        }
    }

    @Unique
    private static void meknh_core$moveChemical(TileEntityMechanicalPipe self, MechanicalPipe pipe) {
        Level level = self.getLevel();
        if (level == null) {
            return;
        }
        MekPipeChemicalHandler handler = MekPipeChemicalHandler.direct(self);
        long transfer = meknh_core$transfer(self);
        if (transfer <= 0L) {
            return;
        }
        for (Direction side : Direction.values()) {
            ConnectionType type = pipe.getConnectionTypeRaw(side);
            if (type == ConnectionType.NONE) {
                continue;
            }
            IChemicalHandler neighbour = level.getCapability(
                    mekanism.common.capabilities.Capabilities.CHEMICAL.block(),
                    self.getBlockPos().relative(side), side.getOpposite());
            if (neighbour == null) {
                continue;
            }
            if (type == ConnectionType.PULL) {
                meknh_core$pull(self, handler, neighbour, transfer);
            } else if (type.canSendTo()) {
                // NORMAL 与 PUSH 都要往外送，和 Mek 流体管道的语义一致
                meknh_core$push(handler, neighbour, transfer);
            }
        }
    }

    @Unique
    private static void meknh_core$pull(TileEntityMechanicalPipe self, MekPipeChemicalHandler handler,
                                        IChemicalHandler neighbour, long transfer) {
        FluidStack content = handler.content();
        long stored = content.isEmpty() ? 0L : content.getAmount();
        long space = handler.capacity() - stored;
        if (space <= 0L) {
            return;
        }
        for (int tank = 0, count = neighbour.getChemicalTanks(); tank < count; tank++) {
            ChemicalStack available = neighbour.getChemicalInTank(tank);
            if (available.isEmpty()) {
                continue;
            }
            long amount = Math.min(Math.min(transfer, space), available.getAmount());
            if (amount <= 0L) {
                continue;
            }
            ChemicalStack simulated = neighbour.extractChemical(tank, amount, Action.SIMULATE);
            if (simulated.isEmpty()) {
                continue;
            }
            ChemicalStack remainder = handler.insertChemical(0, simulated, Action.SIMULATE);
            long canMove = simulated.getAmount() - remainder.getAmount();
            if (canMove <= 0L) {
                continue;
            }
            ChemicalStack extracted = neighbour.extractChemical(tank, canMove, Action.EXECUTE);
            if (!extracted.isEmpty()) {
                handler.insertChemical(0, extracted, Action.EXECUTE);
            }
            // 一个连接每 tick 只搬一罐，避免同一根管道把多罐同时抽干
            return;
        }
    }

    @Unique
    private static void meknh_core$push(MekPipeChemicalHandler handler, IChemicalHandler neighbour, long transfer) {
        FluidStack content = handler.content();
        if (!MekPipeSlotFluid.isSlot(content)) {
            return;
        }
        ChemicalStack stored = MekPipeSlotFluid.decode(content);
        if (stored.isEmpty()) {
            return;
        }
        ChemicalStack offered = stored.copyWithAmount(Math.min(transfer, stored.getAmount()));
        ChemicalStack remainder = neighbour.insertChemical(offered, Action.SIMULATE);
        long accepted = offered.getAmount() - remainder.getAmount();
        if (accepted <= 0L) {
            return;
        }
        ChemicalStack drained = handler.extractChemical(0, accepted, Action.EXECUTE);
        if (!drained.isEmpty()) {
            neighbour.insertChemical(drained, Action.EXECUTE);
        }
    }

    @Unique
    private static long meknh_core$transfer(TileEntityMechanicalPipe self) {
        Block block = self.getBlockState().getBlock();
        return block instanceof MekPipeDefinitionHolder holder ? holder.meknh_core$definition().transfer() : 0L;
    }
}
