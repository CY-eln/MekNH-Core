package c_y.meknh_core.mixin.mek.pipe;

import c_y.meknh_core.api.pipe.PipeBlock;
import c_y.meknh_core.api.pipe.PipeConnectionAccess;
import c_y.meknh_core.api.pipe.PipeConnections;
import c_y.meknh_core.common.pipe.FeEnergyEndpoint;
import c_y.meknh_core.common.pipe.MekPipeBlock;
import c_y.meknh_core.common.pipe.MekPipeSlotFluid;
import mekanism.common.content.network.transmitter.MechanicalPipe;
import mekanism.common.content.network.transmitter.Transmitter;
import mekanism.common.lib.transmitter.ConnectionType;
import mekanism.common.lib.transmitter.TransmissionType;
import mekanism.common.tile.transmitter.TileEntityTransmitter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.FluidStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import java.util.Arrays;

/**
 * 让 Mekanism 传输器方块实体为本项目管道提供统一的连接访问接口。
 *
 * <p>只对实现了 {@link PipeBlock} 的方块生效：新放置时原始连接默认全部 NONE；
 * 旧存档迁移为全 NONE（更早的存档会补一次管对管自动连接；上一版“全相邻面自动连接”
 * 的存档只重置、不自动重连）。邻居变成不可连接方块时由
 * {@code onNeighborBlockChange} 清掉该面的原始连接。</p>
 */
@Mixin(TileEntityTransmitter.class)
public abstract class TileEntityTransmitterPipeMixin implements PipeConnectionAccess {

    @Unique
    private boolean meknh_core$pipeNeedsReconnect;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void meknh_core$defaultPipeConnections(Holder<Block> blockProvider, BlockPos pos, BlockState state,
                                                  CallbackInfo ci) {
        if (!(state.getBlock() instanceof PipeBlock)) {
            return;
        }
        Transmitter<?, ?, ?> transmitter = meknh_core$self().getTransmitter();
        ConnectionType[] raw = transmitter.getConnectionTypesRaw();
        Arrays.fill(raw, ConnectionType.NONE);
        transmitter.setConnectionTypesRaw(raw);
    }

    @Inject(method = "loadAdditional", at = @At("TAIL"))
    private void meknh_core$migrateOldPipeConnections(CompoundTag nbt, HolderLookup.Provider provider,
                                                      CallbackInfo ci) {
        TileEntityTransmitter self = meknh_core$self();
        if (!(self.getBlockState().getBlock() instanceof PipeBlock)
                || nbt.getInt("MeknhPipeGridVersion") >= 2) {
            return;
        }
        // 上一版（boolean 标记、没有版本号）存在“放置时把所有相邻面都自动连接”的问题，
        // 这里只重置，不再自动重连；更早的存档则保留原有的管对管网络恢复逻辑。
        boolean previousFeatureSave = nbt.getBoolean("MeknhPipeGrid");
        ConnectionType[] raw = self.getTransmitter().getConnectionTypesRaw();
        Arrays.fill(raw, ConnectionType.NONE);
        self.getTransmitter().setConnectionTypesRaw(raw);
        self.setForceUpdate();
        self.setChanged();
        if (!previousFeatureSave) {
            meknh_core$pipeNeedsReconnect = true;
        }
    }

    @Inject(method = "saveAdditional", at = @At("TAIL"))
    private void meknh_core$markPipeConnections(CompoundTag nbt, HolderLookup.Provider provider, CallbackInfo ci) {
        if (meknh_core$self().getBlockState().getBlock() instanceof PipeBlock) {
            nbt.putBoolean("MeknhPipeGrid", true);
            nbt.putInt("MeknhPipeGridVersion", 2);
        }
    }

    @Inject(method = "onUpdateServer", at = @At("TAIL"))
    private void meknh_core$reconnectMigratedPipes(CallbackInfo ci) {
        if (!meknh_core$pipeNeedsReconnect) {
            return;
        }
        TileEntityTransmitter self = meknh_core$self();
        Level level = self.getLevel();
        if (level == null || level.isClientSide) {
            return;
        }
        meknh_core$pipeNeedsReconnect = false;
        PipeConnections.connectOnPlacement(level, self.getBlockPos());
        self.sendUpdatePacket();
    }

    @Inject(method = "onNeighborBlockChange", at = @At("HEAD"))
    private void meknh_core$disconnectBlockedPipeFace(Direction side, CallbackInfo ci) {
        TileEntityTransmitter self = meknh_core$self();
        if (self.getLevel() == null || self.getLevel().isClientSide) {
            return;
        }
        PipeConnections.disconnectIfBlocked(self, side);
    }

    @Unique
    private TileEntityTransmitter meknh_core$self() {
        return (TileEntityTransmitter) (Object) this;
    }

    @Override
    public ConnectionType meknh_core$connection(Direction side) {
        return meknh_core$self().getTransmitter().getConnectionType(side);
    }

    @Override
    public ConnectionType meknh_core$rawConnection(Direction side) {
        return meknh_core$self().getTransmitter().getConnectionTypeRaw(side);
    }

    @Override
    public void meknh_core$setRawConnection(Direction side, ConnectionType type) {
        TileEntityTransmitter self = meknh_core$self();
        if (!(self.getBlockState().getBlock() instanceof PipeBlock)
                || (self.getLevel() != null && self.getLevel().isClientSide)) {
            return;
        }
        // 配置到已经有不可连接方块/流体的面时不保留连接；空气面允许先配置再等待接受端。
        if (type != ConnectionType.NONE && self.getLevel() != null) {
            BlockPos neighborPos = self.getBlockPos().relative(side);
            if (!self.getLevel().getBlockState(neighborPos).isAir() && !meknh_core$isConnectableNeighbor(side)) {
                type = ConnectionType.NONE;
            }
        }
        Transmitter<?, ?, ?> transmitter = self.getTransmitter();
        transmitter.setConnectionTypeRaw(side, type);
        transmitter.onModeChange(side);
        transmitter.refreshConnections();
        transmitter.notifyTileChange();
        self.sendUpdatePacket();
    }

    @Override
    public void meknh_core$cycleConnection(Direction side) {
        TileEntityTransmitter self = meknh_core$self();
        if (!(self.getBlockState().getBlock() instanceof PipeBlock)
                || (self.getLevel() != null && self.getLevel().isClientSide)) {
            return;
        }
        ConnectionType next = meknh_core$rawConnection(side).getNext();
        meknh_core$setRawConnection(side, next);
    }

    @Override
    public boolean meknh_core$isConnectableNeighbor(Direction side) {
        TileEntityTransmitter self = meknh_core$self();
        Level level = self.getLevel();
        if (level == null) {
            return false;
        }
        BlockPos neighborPos = self.getBlockPos().relative(side);
        BlockEntity neighbor = level.getBlockEntity(neighborPos);
        if (neighbor == null) {
            return false;
        }
        Transmitter<?, ?, ?> transmitter = self.getTransmitter();
        if (neighbor instanceof TileEntityTransmitter other) {
            if (!transmitter.supportsTransmissionType(other)) {
                return false;
            }
            if (transmitter instanceof MechanicalPipe selfPipe
                    && other.getTransmitter() instanceof MechanicalPipe otherPipe) {
                return meknh_core$compatibleMechanicalPipes(selfPipe, otherPipe);
            }
            return true;
        }
        Direction face = side.getOpposite();
        // “mek 槽位”管道在 Mek 的流体能力之外还支持化学品占位流体，
        // 因此连接到普通机器时也要按内容物判断它能不能接化学品/真流体。
        if (transmitter instanceof MechanicalPipe mechanicalPipe) {
            boolean ownPipe = self.getBlockState().getBlock() instanceof MekPipeBlock;
            FluidStack content = mechanicalPipe.getBufferWithFallback();
            boolean slot = MekPipeSlotFluid.isSlot(content);
            boolean fluid = level.getCapability(
                    net.neoforged.neoforge.capabilities.Capabilities.FluidHandler.BLOCK,
                    neighborPos, face) != null;
            boolean chemical = level.getCapability(
                    mekanism.common.capabilities.Capabilities.CHEMICAL.block(), neighborPos, face) != null;
            if (ownPipe && slot) {
                return chemical;
            }
            if (ownPipe && !content.isEmpty() && !slot) {
                return fluid;
            }
            return fluid || ownPipe && chemical;
        }
        var types = transmitter.getSupportedTransmissionTypes();
        if (types.contains(TransmissionType.ENERGY)) {
            if (neighbor instanceof FeEnergyEndpoint endpoint
                    && (endpoint.acceptsFeFrom(face) || endpoint.outputsFeTo(face))) {
                return true;
            }
            if (level.getCapability(net.neoforged.neoforge.capabilities.Capabilities.EnergyStorage.BLOCK,
                    neighborPos, face) != null
                    || level.getCapability(mekanism.common.capabilities.Capabilities.STRICT_ENERGY.block(),
                    neighborPos, face) != null) {
                return true;
            }
        }
        if (types.contains(TransmissionType.ITEM)
                && level.getCapability(net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,
                        neighborPos, face) != null) {
            return true;
        }
        if (types.contains(TransmissionType.FLUID)
                && level.getCapability(net.neoforged.neoforge.capabilities.Capabilities.FluidHandler.BLOCK,
                        neighborPos, face) != null) {
            return true;
        }
        if (types.contains(TransmissionType.CHEMICAL)
                && level.getCapability(mekanism.common.capabilities.Capabilities.CHEMICAL.block(),
                        neighborPos, face) != null) {
            return true;
        }
        return types.contains(TransmissionType.HEAT)
                && level.getCapability(mekanism.common.capabilities.Capabilities.HEAT, neighborPos, face) != null;
    }

    @Unique
    private static boolean meknh_core$compatibleMechanicalPipes(MechanicalPipe selfPipe, MechanicalPipe otherPipe) {
        FluidStack selfBuffer = selfPipe.getBufferWithFallback();
        FluidStack otherBuffer = otherPipe.getBufferWithFallback();
        boolean selfSlot = MekPipeSlotFluid.isSlot(selfBuffer);
        boolean otherSlot = MekPipeSlotFluid.isSlot(otherBuffer);
        if (selfSlot || otherSlot) {
            boolean selfOwn = selfPipe.getTransmitterTile().getBlockState().getBlock() instanceof MekPipeBlock;
            boolean otherOwn = otherPipe.getTransmitterTile().getBlockState().getBlock() instanceof MekPipeBlock;
            if (!(selfOwn && otherOwn)) {
                return false;
            }
        }
        return selfBuffer.isEmpty() || otherBuffer.isEmpty()
                || FluidStack.isSameFluidSameComponents(selfBuffer, otherBuffer);
    }
}
