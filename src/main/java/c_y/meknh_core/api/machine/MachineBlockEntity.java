package c_y.meknh_core.api.machine;

import c_y.meknh_core.api.recipe.MachineRecipe;
import c_y.meknh_core.api.tool.ToolGrid;
import c_y.meknh_core.common.data.overclock.Overclock;
import c_y.meknh_core.common.data.voltage.MachineLevel;
import c_y.meknh_core.common.machine.config.MachineConfigData;
import c_y.meknh_core.common.machine.energy.MachineEnergyStorage;
import c_y.meknh_core.common.machine.steam.SteamTank;
import c_y.meknh_core.common.recipe.MachineOutput;
import c_y.meknh_core.common.recipe.MachineRecipeInput;
import c_y.meknh_core.common.recipe.MachineRecipeLookup;
import c_y.meknh_core.decor.description.MachineNames;
import com.mojang.logging.LogUtils;
import java.util.List;
import mekanism.api.Action;
import mekanism.api.IConfigCardAccess;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalTank;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.Shapes;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * 机器的方块实体：处理配方、消耗能量、产出产物。
 *
 * <p>运行逻辑对应 {@code 运行，超频与能耗.txt}：</p>
 * <ol>
 *     <li>找一份等级足够、输入满足的配方；</li>
 *     <li>按超频次数计算处理时间与每 tick 耗能（蒸汽机器改用蒸汽）；</li>
 *     <li>开始时一次性扣掉输入，之后每 tick 扣能量并推进度；</li>
 *     <li>进度满后产出，产物带概率。</li>
 * </ol>
 *
 * <p>本类同时实现 {@link MachineOutput}，作为配方的产物入口。</p>
 */
public class MachineBlockEntity extends BlockEntity implements MachineOutput, c_y.meknh_core.common.machine.DropperTankHolder,
        c_y.meknh_core.common.pipe.FeEnergyEndpoint, c_y.meknh_core.common.security.SecureBlockEntity,
        IConfigCardAccess {

    private static final Logger LOGGER = LogUtils.getLogger();

    private final MachineDefinition definition;
    private final MachineLevel machineLevel;
    private final MachineItemHandler inventory;

    @Nullable
    private final MachineEnergyStorage energyStorage;
    @Nullable
    private final FluidTank inputFluidTank;
    @Nullable
    private final FluidTank outputFluidTank;
    @Nullable
    private final IChemicalTank inputGasTank;
    @Nullable
    private final IChemicalTank outputGasTank;
    @Nullable
    private final IChemicalTank steamTank;
    @Nullable
    private final CombinedFluidHandler fluidHandler;
    @Nullable
    private final CombinedChemicalHandler chemicalHandler;

    @Nullable
    private MachineRecipe activeRecipe;
    @Nullable
    private ResourceLocation activeRecipeId;
    private int progress;
    private int totalTicks;
    private int overclocks;
    private int activeParallel = 1;
    private long energyPerTick;
    private long steamPerTick;
    private boolean running;
    private boolean noRecipeLogged;
    /** 单方块蒸汽机器的排气面；非蒸汽机器为 null。 */
    @Nullable
    private Direction exhaustSide;
    /** 配方完成后等待排气；排气口被堵时保持为 true，并阻止下一份配方开始。 */
    private boolean needsVenting;
    private StartResult lastStartResult = StartResult.NONE;
    /**
     * 是否需要重新扫描配方。输入/输出/能量变化、配方重载等事件会置位；
     * 空闲机器没有事件时不再每 tick 扫描。初始为 true，保证放置/读档后先扫一次。
     */
    private boolean recipeScanPending = true;
    /** 上次看到的配方重载代次，用于在 {@code /reload} 后补扫一次。 */
    private long seenRecipeReload = -1L;

    /** 每种传输类型、每个面的物流配置（NONE / INPUT / OUTPUT / BOTH）。 */
    private final c_y.meknh_core.common.machine.config.SideMode[][] sideModes =
            new c_y.meknh_core.common.machine.config.SideMode
                    [c_y.meknh_core.common.machine.config.MachineConfigType.VALUES.length]
                    [Direction.values().length];
    private c_y.meknh_core.common.machine.config.RedstoneMode redstoneMode =
            c_y.meknh_core.common.machine.config.RedstoneMode.DISABLED;
    private final c_y.meknh_core.common.security.SecurityState security =
            new c_y.meknh_core.common.security.SecurityState(this::meknh_core$markSecurityChanged);
    private boolean strictInput;
    private int outputColor;
    private final int[] inputColors = new int[Direction.values().length];
    @Nullable


    /** 每种传输类型是否自动向相邻方块输出。 */
    private final boolean[] autoEject =
            new boolean[c_y.meknh_core.common.machine.config.MachineConfigType.VALUES.length];
    private int ejectCooldown;

    /**
     * 上一次尝试开工的结果，仅用于日志排查。
     */
    private enum StartResult {
        NONE,
        STARTED,
        NO_RECIPE,
        NO_OUTPUT_SPACE,
        NO_POWER
    }

    public MachineBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state,
                              MachineDefinition definition, MachineLevel level) {
        super(type, pos, state);
        this.definition = definition;
        this.machineLevel = level;
        this.inventory = new MachineItemHandler(definition.itemInputLimits(), definition.itemOutputLimits(),
                this::setChanged, this::onInventorySlotChanged);
        for (c_y.meknh_core.common.machine.config.SideMode[] modes : this.sideModes) {
            java.util.Arrays.fill(modes, c_y.meknh_core.common.machine.config.SideMode.NONE);
        }
        // 能量通道默认全输入：电力机器默认 FE 输入，蒸汽机器默认蒸汽输入。
        for (Direction side : Direction.values()) {
            int index = side.ordinal();
            if (this.machineLevel.isSteam()) {
                this.sideModes[c_y.meknh_core.common.machine.config.MachineConfigType.CHEMICAL.ordinal()][index]
                        = c_y.meknh_core.common.machine.config.SideMode.INPUT;
            } else {
                this.sideModes[c_y.meknh_core.common.machine.config.MachineConfigType.ENERGY.ordinal()][index]
                        = c_y.meknh_core.common.machine.config.SideMode.INPUT;
            }
        }
        // 物品通道默认：正面 OUTPUT，其余面 INPUT。
        // MachineItemHandler 的自动化视图已经把输入槽限制为「只插」、输出槽限制为「只抽」
        // （见 MachineItemHandler 的 automation 视图），所以这里只是「开门」，不会串味。
        // 少了这段，漏斗/管道默认一个面都插不进去，必须开 GUI 逐面配置。
        Direction front = state.getValue(MachineBlock.FACING);
        for (Direction side : Direction.values()) {
            this.sideModes[c_y.meknh_core.common.machine.config.MachineConfigType.ITEM.ordinal()][side.ordinal()]
                    = side == front
                            ? c_y.meknh_core.common.machine.config.SideMode.OUTPUT
                            : c_y.meknh_core.common.machine.config.SideMode.INPUT;
        }
        this.exhaustSide = this.machineLevel.isSteam() ? front.getOpposite() : null;

        long fluidInput = definition.fluidInputCapacity();
        long fluidOutput = definition.fluidOutputCapacity();
        long chemicalInput = definition.chemicalInputCapacity();
        long chemicalOutput = definition.chemicalOutputCapacity();

        // 提取机的 MEK 输出罐：电力版本按等级给 8/12/16/32/64 B。
        // 蒸汽版本刻意不给流体/化学品罐：蒸汽时代的提取机只能做「物品 → 物品」（染料之类），
        // 带流体/化学品产物的配方要等到 LV 才有。没有输出罐时这类配方会停在 NO_OUTPUT_SPACE，
        // 不会卡进度条。
        if (definition.id().equals(c_y.meknh_core.MekNHCore.rl("extractor"))) {
            if (level.isSteam()) {
                fluidOutput = 0L;
                chemicalOutput = 0L;
            } else {
                long mekCapacity = mekOutputCapacity(level);
                fluidOutput = mekCapacity;
                chemicalOutput = mekCapacity;
            }
        }

        this.inputFluidTank = fluidInput > 0L ? new FluidTank((int) Math.min(Integer.MAX_VALUE, fluidInput)) {
            @Override
            protected void onContentsChanged() {
                MachineBlockEntity.this.onInputStorageChanged();
            }
        } : null;
        this.outputFluidTank = fluidOutput > 0L ? new FluidTank((int) Math.min(Integer.MAX_VALUE, fluidOutput)) {
            @Override
            protected void onContentsChanged() {
                MachineBlockEntity.this.onOutputStorageChanged();
            }
        } : null;

        // 蒸汽机器的蒸汽走独立的蒸汽罐；气体输入罐拒绝蒸汽，避免管道把蒸汽灌进气体槽里被「吃掉」
        java.util.function.Predicate<mekanism.api.chemical.ChemicalStack> gasInsert =
                level.isSteam()
                        ? stack -> !stack.is(mekanism.common.registries.MekanismChemicals.STEAM)
                        : stack -> true;
        this.inputGasTank = chemicalInput > 0L
                ? mekanism.api.chemical.BasicChemicalTank.createModern(chemicalInput, stack -> true, gasInsert,
                        this::onInputStorageChanged)
                : null;
        this.outputGasTank = chemicalOutput > 0L
                ? mekanism.api.chemical.BasicChemicalTank.createModern(chemicalOutput, stack -> true, stack -> true,
                        this::onOutputStorageChanged)
                : null;

        this.steamTank = level.isSteam() ? SteamTank.create(level.steamCapacity(), this::onPowerStorageChanged) : null;
        this.energyStorage = level.isSteam() ? null
                : new MachineEnergyStorage(level.energyCapacity(), this::onPowerStorageChanged);

        // 只有输出罐可以被抽取；输入罐（燃料/原料）只进不出。
        int fluidInputCount = this.inputFluidTank != null ? 1 : 0;
        this.fluidHandler = this.inputFluidTank == null && this.outputFluidTank == null
                ? null
                : new CombinedFluidHandler(nonNullTanks(this.inputFluidTank, this.outputFluidTank), fluidInputCount);
        this.chemicalHandler = this.buildChemicalHandler();
    }

    /**
     * 化学品能力里罐的顺序：蒸汽罐 → 气体输入罐 → 气体输出罐。
     *
     * <p>蒸汽罐只认蒸汽，气体输入罐拒绝蒸汽，蒸汽永远进入第一个罐。</p>
     */
    @Nullable
    private CombinedChemicalHandler buildChemicalHandler() {
        List<IChemicalTank> tanks = new java.util.ArrayList<>(3);
        if (this.steamTank != null) {
            tanks.add(this.steamTank);
        }
        if (this.inputGasTank != null) {
            tanks.add(this.inputGasTank);
        }
        if (this.outputGasTank != null) {
            tanks.add(this.outputGasTank);
        }
        // 只有气体输出罐可以被抽取：蒸汽罐是燃料、输入罐是原料，都只进不出。
        int firstExtractable = tanks.size();
        if (this.outputGasTank != null) {
            firstExtractable = tanks.size() - 1;
        }
        return tanks.isEmpty() ? null : new CombinedChemicalHandler(tanks, firstExtractable);
    }

    private static List<FluidTank> nonNullTanks(FluidTank... tanks) {
        return java.util.Arrays.stream(tanks).filter(java.util.Objects::nonNull).toList();
    }

    /**
     * 提取机 MEK 输出容量：LV 8B、MV 12B、HV 16B，之后每级翻倍。
     */
    public static long mekOutputCapacity(MachineLevel level) {
        return switch (level.voltage()) {
            case LV -> 8_000L;
            case MV -> 12_000L;
            case HV -> 16_000L;
            case EV -> 32_000L;
            case IV -> 64_000L;
            default -> 0L;
        };
    }

    public MachineDefinition definition() {
        return this.definition;
    }

    public MachineLevel machineLevel() {
        return this.machineLevel;
    }

    /**
     * 单方块蒸汽机器的排气面；非蒸汽机器返回 {@code null}。
     */
    @Nullable
    public Direction exhaustSide() {
        return this.exhaustSide;
    }

    /**
     * 当前机器正面。正面不允许作为排气口。
     */
    public Direction frontFacing() {
        BlockState state = this.getBlockState();
        return state.hasProperty(MachineBlock.FACING) ? state.getValue(MachineBlock.FACING) : Direction.NORTH;
    }

    public boolean canSetExhaustSide(@Nullable Direction side) {
        return this.machineLevel.isSteam() && side != null
                && !ToolGrid.isFrontFace(this.getBlockState(), side);
    }

    /**
     * 设置排气面。除机器正面外允许其余五个方向；蒸汽多方块控制器不在此列。
     *
     * @return 是否真的改变
     */
    public boolean setExhaustSide(@Nullable Direction side) {
        if (!this.canSetExhaustSide(side) || side == this.exhaustSide) {
            return false;
        }
        this.exhaustSide = side;
        // 排气口变化可能让原本被堵住的机器可以继续跑配方。
        this.recipeScanPending = true;
        this.setChanged();
        if (this.level != null && !this.level.isClientSide) {
            this.level.sendBlockUpdated(this.worldPosition, this.getBlockState(), this.getBlockState(),
                    Block.UPDATE_CLIENTS);
        }
        return true;
    }

    /**
     * 排气口对面是否被方块堵住。空气和只占很小碰撞箱的方块不算堵住。
     */
    public boolean isExhaustBlocked() {
        if (!this.machineLevel.isSteam() || this.exhaustSide == null || this.level == null) {
            return false;
        }
        BlockPos ventPos = this.worldPosition.relative(this.exhaustSide);
        BlockState ventState = this.level.getBlockState(ventPos);
        if (ventState.isAir()) {
            return false;
        }
        return ventState.canOcclude()
                || Shapes.blockOccudes(ventState.getCollisionShape(this.level, ventPos),
                Shapes.block(), this.exhaustSide.getOpposite());
    }

    /**
     * 尝试排气；只有真正排出（或不需要排气）才返回 true。
     */
    private boolean tryVent() {
        if (!this.machineLevel.isSteam() || this.exhaustSide == null || !this.needsVenting) {
            return true;
        }
        if (this.level == null || this.level.isClientSide || this.isExhaustBlocked()) {
            return false;
        }
        Direction direction = this.exhaustSide;
        double x = this.worldPosition.getX() + 0.5 + direction.getStepX() * 0.6;
        double y = this.worldPosition.getY() + 0.5 + direction.getStepY() * 0.6;
        double z = this.worldPosition.getZ() + 0.5 + direction.getStepZ() * 0.6;
        if (this.level instanceof ServerLevel serverLevel) {
            int count = 7 + this.level.random.nextInt(3);
            serverLevel.sendParticles(ParticleTypes.CLOUD, x, y, z, count,
                    direction.getStepX() / 2.0, direction.getStepY() / 2.0, direction.getStepZ() / 2.0, 0.1);
        }
        this.level.playSound(null, x, y, z, SoundEvents.LAVA_EXTINGUISH, SoundSource.BLOCKS, 1.0F, 1.0F);
        this.needsVenting = false;
        this.setChanged();
        return true;
    }

    public MachineItemHandler inventory() {
        return this.inventory;
    }

    /**
     * 电力机器的能量槽（绿色 slot/power.png）：放带 FE 的物品，每 tick 往机器里充。
     */
    private final net.neoforged.neoforge.items.ItemStackHandler energySlot =
            new net.neoforged.neoforge.items.ItemStackHandler(1) {
                @Override
                public boolean isItemValid(int slot, ItemStack stack) {
                    return stack.getCapability(net.neoforged.neoforge.capabilities.Capabilities.EnergyStorage.ITEM) != null;
                }

                @Override
                protected void onContentsChanged(int slot) {
                    MachineBlockEntity.this.setChanged();
                }
            };

    public net.neoforged.neoforge.items.ItemStackHandler energySlot() {
        return this.energySlot;
    }

    private void chargeFromEnergySlot() {
        if (this.energyStorage == null) {
            return;
        }
        ItemStack stack = this.energySlot.getStackInSlot(0);
        if (stack.isEmpty()) {
            return;
        }
        net.neoforged.neoforge.energy.IEnergyStorage itemEnergy =
                stack.getCapability(net.neoforged.neoforge.capabilities.Capabilities.EnergyStorage.ITEM);
        if (itemEnergy == null) {
            return;
        }
        int space = this.energyStorage.getMaxEnergyStored() - this.energyStorage.getEnergyStored();
        int moved = itemEnergy.extractEnergy(Math.min(space, 1000), true);
        if (moved <= 0) {
            return;
        }
        int accepted = this.energyStorage.receiveEnergy(moved, false);
        if (accepted > 0) {
            itemEnergy.extractEnergy(accepted, false);
        }
    }

    /**
     * 物品槽内容变化：输入槽变化一定需要重扫配方；输出槽只有在
     * 「上次因输出放不下而没能开工」时才需要重扫。
     */
    private void onInventorySlotChanged(int slot) {
        if (slot < this.inventory.inputSlots()) {
            this.recipeScanPending = true;
        } else if (this.lastStartResult == StartResult.NO_OUTPUT_SPACE) {
            this.recipeScanPending = true;
        }
    }

    /**
     * 输入流体/化学品变化（外部输入或配方消耗）：安排一次配方重扫。
     */
    private void onInputStorageChanged() {
        this.setChanged();
        this.recipeScanPending = true;
    }

    /**
     * 输出流体/化学品变化（产出或外部抽取）：只有上次因输出满而停工时才重扫。
     */
    private void onOutputStorageChanged() {
        this.setChanged();
        if (this.lastStartResult == StartResult.NO_OUTPUT_SPACE) {
            this.recipeScanPending = true;
        }
    }

    /**
     * 能量/蒸汽变化：只有上次因能量不足而停工时才重扫。
     */
    private void onPowerStorageChanged() {
        this.setChanged();
        if (this.lastStartResult == StartResult.NO_POWER) {
            this.recipeScanPending = true;
        }
    }

    // ------------------------------------------------------------------
    // 侧面配置 / 红石 / 安全
    // ------------------------------------------------------------------

    // ------------------------------------------------------------------
    // Mekanism 配置卡
    // ------------------------------------------------------------------

    @Override
    public String getConfigCardName() {
        return MachineNames.displayKey(this.definition.id(), this.machineLevel);
    }

    @Override
    public Block getConfigurationDataType() {
        return this.getBlockState().getBlock();
    }

    /**
     * 同一机器 ID 的电力版本之间、或低压/高压蒸汽版本之间可以互相粘贴。
     * 电力与蒸汽机器的能量通道语义不同，不能直接套用彼此的侧面配置。
     */
    @Override
    public boolean isConfigurationDataCompatible(Block type) {
        return type instanceof MachineBlock machine
                && machine.definition().id().equals(this.definition.id())
                && machine.level().isSteam() == this.machineLevel.isSteam();
    }

    @Override
    public CompoundTag getConfigurationData(HolderLookup.Provider provider, Player player) {
        return MachineConfigData.capture(this.sideModes, this.autoEject, this.redstoneMode,
                this.strictInput, this.outputColor, this.inputColors, this.exhaustSide).toTag();
    }

    @Override
    public void setConfigurationData(HolderLookup.Provider provider, Player player, CompoundTag data) {
        MachineConfigData config = MachineConfigData.read(data);
        if (config == null) {
            return;
        }
        for (c_y.meknh_core.common.machine.config.MachineConfigType type
                : c_y.meknh_core.common.machine.config.MachineConfigType.VALUES) {
            boolean supported = this.supportsSideConfig(type);
            for (Direction side : Direction.values()) {
                c_y.meknh_core.common.machine.config.SideMode mode = config.sideMode(type, side);
                this.sideModes[type.ordinal()][side.ordinal()] =
                        supported && this.allowsSideMode(type, mode)
                                ? mode
                                : c_y.meknh_core.common.machine.config.SideMode.NONE;
            }
            this.autoEject[type.ordinal()] = this.canEjectSideType(type) && config.autoEject(type);
        }
        this.redstoneMode = config.redstoneMode();
        this.strictInput = config.strictInput();
        this.outputColor = config.outputColor();
        for (Direction side : Direction.values()) {
            this.inputColors[side.ordinal()] = config.inputColor(side);
        }
        if (this.machineLevel.isSteam()) {
            this.exhaustSide = config.exhaustSide();
        }
        // 目标机器的正面可能与来源机器不同；排气口不能落在目标正面上。
        this.normalizeExhaustSide();
        this.recipeScanPending = true;
    }

    @Override
    public void configurationDataSet() {
        this.setChanged();
        this.invalidateSideCapabilities();
    }

    public c_y.meknh_core.common.machine.config.SideMode sideMode(
            c_y.meknh_core.common.machine.config.MachineConfigType type, Direction side) {
        return this.sideModes[type.ordinal()][side.ordinal()];
    }

    public void cycleSideMode(c_y.meknh_core.common.machine.config.MachineConfigType type, Direction side) {
        int index = side.ordinal();
        this.sideModes[type.ordinal()][index] = this.allowedNextMode(type,
                this.sideModes[type.ordinal()][index], false);
        this.setChanged();
        this.invalidateSideCapabilities();
    }

    public void cycleSideMode(c_y.meknh_core.common.machine.config.MachineConfigType type, Direction side, boolean reverse) {
        int index = side.ordinal();
        this.sideModes[type.ordinal()][index] = this.allowedNextMode(type,
                this.sideModes[type.ordinal()][index], reverse);
        this.setChanged();
        this.invalidateSideCapabilities();
    }

    /**
     * 耗电机器/蒸汽机器的能量通道只允许 NONE/INPUT；发电机才允许 OUTPUT/BOTH。
     */
    public boolean allowsSideMode(c_y.meknh_core.common.machine.config.MachineConfigType type,
                                  c_y.meknh_core.common.machine.config.SideMode mode) {
        if (type == c_y.meknh_core.common.machine.config.MachineConfigType.ENERGY) {
            return mode == c_y.meknh_core.common.machine.config.SideMode.NONE
                    || mode == c_y.meknh_core.common.machine.config.SideMode.INPUT;
        }
        if (type == c_y.meknh_core.common.machine.config.MachineConfigType.CHEMICAL
                && this.machineLevel.isSteam()) {
            // 蒸汽机器的横向化学品槽就是能量槽：只允许输入蒸汽，不允许弹出。
            return mode == c_y.meknh_core.common.machine.config.SideMode.NONE
                    || mode == c_y.meknh_core.common.machine.config.SideMode.INPUT;
        }
        return true;
    }

    public boolean canEjectSideType(c_y.meknh_core.common.machine.config.MachineConfigType type) {
        return type != c_y.meknh_core.common.machine.config.MachineConfigType.ENERGY
                && !(type == c_y.meknh_core.common.machine.config.MachineConfigType.CHEMICAL
                && this.machineLevel.isSteam());
    }

    private c_y.meknh_core.common.machine.config.SideMode allowedNextMode(
            c_y.meknh_core.common.machine.config.MachineConfigType type,
            c_y.meknh_core.common.machine.config.SideMode current, boolean reverse) {
        c_y.meknh_core.common.machine.config.SideMode candidate = current;
        for (int i = 0; i < 4; i++) {
            candidate = reverse ? candidate.previous() : candidate.next();
            if (this.allowsSideMode(type, candidate)) {
                return candidate;
            }
        }
        return c_y.meknh_core.common.machine.config.SideMode.NONE;
    }

    private void invalidateSideCapabilities() {
        if (this.level != null && !this.level.isClientSide) {
            this.level.invalidateCapabilities(this.worldPosition);
            // 同时通知相邻管道/机器重新查询能力，避免它们继续持有旧引用。
            this.level.updateNeighborsAt(this.worldPosition, this.getBlockState().getBlock());
            // 把新的侧面配置同步给客户端，工具九宫格要用它显示每一面的状态。
            this.level.sendBlockUpdated(this.worldPosition, this.getBlockState(), this.getBlockState(),
                    Block.UPDATE_CLIENTS);
        }
    }

    /**
     * 当前机器是否支持某一类侧面配置。GUI 与工具九宫格共用这一判定，
     * 没有对应槽位/罐的传输类型不应显示配置入口。
     */
    public boolean supportsSideConfig(c_y.meknh_core.common.machine.config.MachineConfigType type) {
        return switch (type) {
            case ITEM -> this.inventory.getSlots() > 0;
            case FLUID -> this.inputFluidTank != null || this.outputFluidTank != null;
            case CHEMICAL -> this.machineLevel.isSteam()
                    || this.inputGasTank != null || this.outputGasTank != null;
            case ENERGY -> this.energyStorage != null;
        };
    }

    /**
     * 方块朝向被旋转后，把各面的物流配置与输入颜色一起旋转，
     * 保持「前面/后面/左侧/右侧」的相对语义（与 Mekanism 一致）。
     */
    public void rotateSideConfig(Direction oldFacing, Direction newFacing) {
        int steps = ToolGrid.clockwiseSteps(oldFacing, newFacing);
        if (steps <= 0) {
            return;
        }
        for (int type = 0; type < this.sideModes.length; type++) {
            c_y.meknh_core.common.machine.config.SideMode[] oldRow = this.sideModes[type];
            c_y.meknh_core.common.machine.config.SideMode[] newRow =
                    new c_y.meknh_core.common.machine.config.SideMode[oldRow.length];
            for (Direction side : Direction.values()) {
                newRow[ToolGrid.rotateAroundY(side, steps).ordinal()] = oldRow[side.ordinal()];
            }
            System.arraycopy(newRow, 0, oldRow, 0, oldRow.length);
        }
        int[] oldColors = this.inputColors.clone();
        for (Direction side : Direction.values()) {
            this.inputColors[ToolGrid.rotateAroundY(side, steps).ordinal()] = oldColors[side.ordinal()];
        }
        if (this.exhaustSide != null) {
            this.exhaustSide = ToolGrid.rotateAroundY(this.exhaustSide, steps);
            if (this.exhaustSide == newFacing) {
                this.exhaustSide = newFacing.getOpposite();
            }
        }
        this.setChanged();
        this.invalidateSideCapabilities();
    }

    public boolean strictInput() {
        return this.strictInput;
    }

    public void toggleStrictInput() {
        this.strictInput = !this.strictInput;
        this.setChanged();
    }

    public int outputColor() {
        return this.outputColor;
    }

    public int inputColor(Direction side) {
        return this.inputColors[side.ordinal()];
    }

    public void cycleOutputColor() {
        this.cycleOutputColor(false);
    }

    public void cycleOutputColor(boolean reverse) {
        this.outputColor = (this.outputColor + (reverse ? 15 : 1)) % 16;
        this.setChanged();
    }

    public void cycleInputColor(Direction side) {
        this.cycleInputColor(side, false);
    }

    public void cycleInputColor(Direction side, boolean reverse) {
        int index = side.ordinal();
        this.inputColors[index] = (this.inputColors[index] + (reverse ? 15 : 1)) % 16;
        this.setChanged();
    }

    /**
     * 把某一传输类型的所有面清空为 NONE。
     */
    public void clearSideModes(c_y.meknh_core.common.machine.config.MachineConfigType type) {
        java.util.Arrays.fill(this.sideModes[type.ordinal()], c_y.meknh_core.common.machine.config.SideMode.NONE);
        this.setChanged();
        this.invalidateSideCapabilities();
    }

    /**
     * 对应 Mek Side Config 的批量清空/递增按钮：把当前类型的六个面统一成
     * “共同模式的下一个/上一个”，混合模式则统一为 NONE。
     */
    public void batchCycleSideModes(c_y.meknh_core.common.machine.config.MachineConfigType type, boolean reverse) {
        c_y.meknh_core.common.machine.config.SideMode common = null;
        for (Direction side : Direction.values()) {
            c_y.meknh_core.common.machine.config.SideMode mode = this.sideModes[type.ordinal()][side.ordinal()];
            if (common == null) {
                common = mode;
            } else if (common != mode) {
                common = null;
                break;
            }
        }
        c_y.meknh_core.common.machine.config.SideMode target = common == null
                || !this.allowsSideMode(type, common)
                ? c_y.meknh_core.common.machine.config.SideMode.NONE
                : this.allowedNextMode(type, common, reverse);
        java.util.Arrays.fill(this.sideModes[type.ordinal()], target);
        this.setChanged();
        this.invalidateSideCapabilities();
    }

    public void clearAllSideModes() {
        for (c_y.meknh_core.common.machine.config.SideMode[] modes : this.sideModes) {
            java.util.Arrays.fill(modes, c_y.meknh_core.common.machine.config.SideMode.NONE);
        }
        this.setChanged();
        this.invalidateSideCapabilities();
    }

    public boolean autoEject(c_y.meknh_core.common.machine.config.MachineConfigType type) {
        return this.autoEject[type.ordinal()];
    }

    public void toggleAutoEject(c_y.meknh_core.common.machine.config.MachineConfigType type) {
        if (!this.canEjectSideType(type)) {
            return;
        }
        this.autoEject[type.ordinal()] = !this.autoEject[type.ordinal()];
        this.setChanged();
    }

    /**
     * 某个面是否允许指定传输类型的外部物流（NONE 就断开）。
     */
    public boolean allowsConnection(c_y.meknh_core.common.machine.config.MachineConfigType type, @Nullable Direction side) {
        // 外部能力查询必须带面；null 面不再被当成“全允许”，否则管道会绕过侧面配置。
        return side != null && this.sideModes[type.ordinal()][side.ordinal()]
                != c_y.meknh_core.common.machine.config.SideMode.NONE;
    }

    /**
     * 某个面的物品能力：NONE 断开；INPUT/OUTPUT 只允许一个方向；BOTH 和以前一样。
     */
    @Nullable
    public net.neoforged.neoforge.items.IItemHandler itemHandlerFor(@Nullable Direction side) {
        if (side == null) {
            return null;
        }
        c_y.meknh_core.common.machine.config.SideMode mode = this.sideMode(
                c_y.meknh_core.common.machine.config.MachineConfigType.ITEM, side);
        if (mode == c_y.meknh_core.common.machine.config.SideMode.NONE) {
            return null;
        }
        if (mode == c_y.meknh_core.common.machine.config.SideMode.BOTH) {
            return this.inventory.externalView();
        }
        return this.inventory.directionalView(mode.allowsInsert(), mode.allowsExtract());
    }

    public c_y.meknh_core.common.machine.config.RedstoneMode redstoneMode() {
        return this.redstoneMode;
    }

    public void cycleRedstoneMode() {
        this.redstoneMode = this.redstoneMode.next();
        this.setChanged();
    }

    @Override
    public c_y.meknh_core.common.security.SecurityState securityState() {
        return this.security;
    }

    /**
     * 安全等级序号（0 公开 / 1 私有 / 2 可信），供 GUI 数据槽使用。
     */
    public int securityModeOrdinal() {
        return this.security.mode().ordinal();
    }

    /**
     * 是否为「非公开」模式（兼容旧 GUI 的私有开关语义）。
     */
    public boolean privateMode() {
        return this.security.mode() != mekanism.api.security.SecurityMode.PUBLIC;
    }

    /**
     * 循环安全等级：PUBLIC → PRIVATE → TRUSTED → PUBLIC（仅主人可用）。
     */
    public void cycleSecurityMode(Player player) {
        if (this.meknh_core$isOwner(player)) {
            this.security.cycleMode();
        }
    }

    public void setOwner(Player player) {
        this.security.setOwner(player.getUUID());
    }

    public boolean isOwner(Player player) {
        return this.security.owner() != null && this.security.owner().equals(player.getUUID());
    }

    public boolean hasOwner() {
        return this.security.owner() != null;
    }

    /**
     * 打开界面 / 拆解前的权限检查：走 Mekanism 的 PUBLIC/PRIVATE/TRUSTED 判定。
     */
    public boolean canUse(Player player) {
        return this.meknh_core$canAccess(player);
    }

    private boolean redstoneAllows() {
        Level world = this.level;
        if (world == null) {
            return true;
        }
        return switch (this.redstoneMode) {
            case DISABLED -> true;
            case HIGH -> world.hasNeighborSignal(this.worldPosition);
            case LOW -> !world.hasNeighborSignal(this.worldPosition);
        };
    }

    /**
     * 机器等级电压（V）；无能量仓时返回 0。
     */
    public long feVoltage() {
        c_y.meknh_core.common.data.voltage.MachineLevel level = this.machineLevel();
        return level == null ? 0L : level.voltage().voltage();
    }

    @Override
    public long inputVoltage() {
        return this.feVoltage();
    }

    /**
     * 每 tick 能收几安：至少 1 安；超频后按「配方耗能 ÷ 电压」向上取整。
     */
    @Override
    public long inputAmperage() {
        long voltage = this.inputVoltage();
        if (voltage <= 0L) {
            return 0L;
        }
        long amps = (this.energyPerTick + voltage - 1L) / voltage;
        return Math.max(1L, Math.min(64L, amps));
    }

    @Override
    public long outputVoltage() {
        return this.feVoltage();
    }

    @Override
    public long outputAmperage() {
        return this.energyStorage == null ? 0L : 1L;
    }

    @Override
    public long storedFe() {
        return this.energyStorage == null ? 0L : this.energyStorage.getEnergyStored();
    }

    @Override
    public long capacityFe() {
        return this.energyStorage == null ? 0L : this.energyStorage.getMaxEnergyStored();
    }

    @Override
    public boolean acceptsFeFrom(Direction face) {
        return this.energyStorage != null
                && this.sideMode(c_y.meknh_core.common.machine.config.MachineConfigType.ENERGY, face)
                        .allowsInsert();
    }

    @Override
    public boolean outputsFeTo(Direction face) {
        return this.energyStorage != null
                && this.sideMode(c_y.meknh_core.common.machine.config.MachineConfigType.ENERGY, face)
                        .allowsExtract();
    }

    /**
     * 接收一个来自本模组电缆的能量包；包电压高于机器等级时爆炸。
     *
     * @return 实际接收的安培数
     */
    @Override
    public long acceptFe(long packetVoltage, long amperage) {
        if (this.energyStorage == null) {
            return 0L;
        }
        if (packetVoltage > this.inputVoltage()) {
            this.overvoltageExplode();
            return 0L;
        }
        if (packetVoltage <= 0L) {
            return 0L;
        }
        long space = capacityFe() - storedFe();
        long amps = Math.min(Math.min(amperage, this.inputAmperage()), space / packetVoltage);
        if (amps <= 0L) {
            return 0L;
        }
        int received = this.energyStorage.receiveEnergy(
                (int) Math.min(Integer.MAX_VALUE, packetVoltage * amps), false);
        if (received <= 0) {
            return 0L;
        }
        this.setChanged();
        return received / packetVoltage;
    }

    /**
     * 从机器缓存里取出能量包（电缆按输出面抽取）。
     *
     * @return 实际取出的安培数
     */
    @Override
    public long extractFe(long packetVoltage, long amperage) {
        if (this.energyStorage == null || packetVoltage <= 0L) {
            return 0L;
        }
        long amps = Math.min(amperage, storedFe() / packetVoltage);
        if (amps <= 0L) {
            return 0L;
        }
        long taken = this.energyStorage.take(amps * packetVoltage);
        if (taken > 0L) {
            this.setChanged();
        }
        return taken / packetVoltage;
    }

    /**
     * 机器超压爆炸（威力小于 TNT 的 4.0）。
     */
    @Override
    public void overvoltageExplode() {
        if (this.level == null || this.level.isClientSide) {
            return;
        }
        this.level.explode(null, this.worldPosition.getX() + 0.5D, this.worldPosition.getY() + 0.5D,
                this.worldPosition.getZ() + 0.5D, 2.0F, net.minecraft.world.level.Level.ExplosionInteraction.BLOCK);
    }

    public MachineEnergyStorage energyStorage() {
        return this.energyStorage;
    }

    /**
     * 按侧面配置返回的能量视图。
     *
     * <p>只用于读取存量 / 让 Jade 等工具显示；真正的收发都走能量包规则
     * （{@code acceptFe}/{@code extractFe}），外部 FE 与 Mek 严格能量都不能绕过电压直接进出。</p>
     */
    @Nullable
    public net.neoforged.neoforge.energy.IEnergyStorage energyStorageForSide(@Nullable Direction side) {
        if (this.energyStorage == null || !this.allowsConnection(
                c_y.meknh_core.common.machine.config.MachineConfigType.ENERGY, side)) {
            return null;
        }
        MachineEnergyStorage storage = this.energyStorage;
        return new net.neoforged.neoforge.energy.IEnergyStorage() {
            @Override
            public int receiveEnergy(int maxReceive, boolean simulate) {
                // 只接受本模组 FE 电缆按能量包规则注入（acceptFe），外部 FE 一律拒绝。
                return 0;
            }

            @Override
            public int extractEnergy(int maxExtract, boolean simulate) {
                // 抽取同样只走 extractFe：普通 FE 线缆不能绕过电压/安培直接抽电。
                return 0;
            }

            @Override
            public int getEnergyStored() {
                return storage.getEnergyStored();
            }

            @Override
            public int getMaxEnergyStored() {
                return storage.getMaxEnergyStored();
            }

            @Override
            public boolean canExtract() {
                return false;
            }

            @Override
            public boolean canReceive() {
                return false;
            }
        };
    }

    /**
     * 给 Mekanism LookingAt/Jade 用的严格能量视图。
     */
    public mekanism.api.energy.IStrictEnergyHandler strictEnergyHandler() {
        return this.strictEnergyHandler(false);
    }

    /**
     * 严格能量能力的按面视图；NONE 面返回 null，线缆不会连接。
     */
    @Nullable
    public mekanism.api.energy.IStrictEnergyHandler strictEnergyHandlerForSide(@Nullable Direction side) {
        if (this.energyStorage == null) {
            return null;
        }
        // Jade/观察按任意面读取存量的严格能量；插入仍然禁止。
        return this.strictEnergyHandler(false);
    }

    private mekanism.api.energy.IStrictEnergyHandler strictEnergyHandler(boolean allowInsert) {
        return new mekanism.api.energy.IStrictEnergyHandler() {
            @Override
            public int getEnergyContainerCount() {
                return MachineBlockEntity.this.energyStorage == null ? 0 : 1;
            }

            @Override
            public long getEnergy(int container) {
                return MachineBlockEntity.this.energyStorage == null ? 0L
                        : Math.round(MachineBlockEntity.this.energyStorage.getEnergyStored() * 2.5D);
            }

            @Override
            public void setEnergy(int container, long energy) {
                if (MachineBlockEntity.this.energyStorage != null) {
                    MachineBlockEntity.this.energyStorage.setEnergyStored(Math.round(energy / 2.5D));
                }
            }

            @Override
            public long getMaxEnergy(int container) {
                return MachineBlockEntity.this.energyStorage == null ? 0L
                        : Math.round(MachineBlockEntity.this.energyStorage.getMaxEnergyStored() * 2.5D);
            }

            @Override
            public long getNeededEnergy(int container) {
                return Math.max(0L, this.getMaxEnergy(container) - this.getEnergy(container));
            }

            @Override
            public long insertEnergy(int container, long amount, mekanism.api.Action action) {
                if (!allowInsert || MachineBlockEntity.this.energyStorage == null || amount <= 0L) {
                    return amount;
                }
                int accepted = MachineBlockEntity.this.energyStorage.receiveEnergy(
                        (int)Math.min(Integer.MAX_VALUE, Math.round(amount / 2.5D)), action.simulate());
                return amount - Math.round(accepted * 2.5D);
            }

            @Override
            public long extractEnergy(int container, long amount, mekanism.api.Action action) {
                return 0L;
            }
        };
    }

    @Nullable
    public CombinedFluidHandler fluidHandler() {
        return this.fluidHandler;
    }

    @Nullable
    public CombinedChemicalHandler chemicalHandler() {
        return this.chemicalHandler;
    }

    /**
     * 按侧面配置返回受限的化学品视图；NONE 断开，INPUT/OUTPUT 只允许对应方向。
     */
    @Nullable
    public mekanism.api.chemical.IChemicalHandler chemicalHandlerForSide(@Nullable Direction side) {
        if (this.chemicalHandler == null || !this.allowsConnection(
                c_y.meknh_core.common.machine.config.MachineConfigType.CHEMICAL, side)) {
            return null;
        }
        c_y.meknh_core.common.machine.config.SideMode mode = this.sideMode(
                c_y.meknh_core.common.machine.config.MachineConfigType.CHEMICAL, side);
        return new c_y.meknh_core.common.machine.config.SidedChemicalHandler(
                this.chemicalHandler, mode.allowsInsert(), mode.allowsExtract());
    }

    @Nullable
    public FluidTank inputFluidTank() {
        return this.inputFluidTank;
    }

    @Nullable
    public FluidTank outputFluidTank() {
        return this.outputFluidTank;
    }

    @Nullable
    public IChemicalTank inputGasTank() {
        return this.inputGasTank;
    }

    @Nullable
    public IChemicalTank outputGasTank() {
        return this.outputGasTank;
    }

    @Nullable
    public IChemicalTank steamTank() {
        return this.steamTank;
    }

    @Override
    @Nullable
    public mekanism.api.chemical.IChemicalHandler dropperChemicalHandler(int index) {
        return switch (index) {
            case 0 -> this.steamTank == null ? null : new c_y.meknh_core.common.machine.SingleChemicalTankHandler(this.steamTank);
            case 1 -> this.inputGasTank == null ? null : new c_y.meknh_core.common.machine.SingleChemicalTankHandler(this.inputGasTank);
            case 2 -> this.outputGasTank == null ? null : new c_y.meknh_core.common.machine.SingleChemicalTankHandler(this.outputGasTank);
            default -> null;
        };
    }

    @Override
    @Nullable
    public net.neoforged.neoforge.fluids.capability.IFluidHandler dropperFluidHandler(int index) {
        return switch (index) {
            case 0 -> this.inputFluidTank;
            case 1 -> this.outputFluidTank;
            default -> null;
        };
    }

    /**
     * 当前每 tick 蒸汽消耗（mB/t），用于能量标签页提示。
     */
    public long steamPerTick() {
        return this.steamPerTick;
    }

    public long energyPerTick() {
        return this.energyPerTick;
    }

    /**
     * GUI 问题提示位：1=蒸汽不足，2=没有匹配配方，4=输出已满。
     */
    public int warningCode() {
        int code = this.redstoneBlocked() ? 8 : 0;
        if (!this.running && this.hasInputs()) {
            code |= switch (this.lastStartResult) {
                case NO_POWER -> 1;
                case NO_RECIPE -> 2;
                case NO_OUTPUT_SPACE -> 4;
                default -> 0;
            };
        }
        return code;
    }

    /**
     * 红石控制条件当前是否阻止机器运行（用于红石 tab 的警告底板与问题 tab）。
     */
    public boolean redstoneBlocked() {
        return !this.redstoneAllows();
    }

    /**
     * 当前进度（tick）。
     */
    public int progress() {
        return this.progress;
    }

    /**
     * 当前批次总时长（tick）。
     */
    public int totalTicks() {
        return this.totalTicks;
    }

    /**
     * 是否正在处理。
     */
    public boolean isRunning() {
        return this.running;
    }

    /**
     * 区块加载时发一次完整数据，客户端方块实体与存档保持一致。
     *
     * <p>界面用的进度/储量不走方块更新包，而是走 {@code MachineMenu} 的
     * {@code ContainerData}（和 Mekanism 一样由容器同步）。</p>
     */
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return this.saveWithoutMetadata(registries);
    }

    @Override
    // 客户端工具九宫格需要读取每一面的配置状态；仅有 setChanged 不会把方块实体数据发给客户端。
    public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket() {
        return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
    }

    /**
     * 服务端每 tick 调用。
     */
    public void serverTick() {
        Level world = this.level;
        if (world == null || world.isClientSide) {
            return;
        }
        long recipeGeneration = MachineRecipeLookup.reloadGeneration();
        if (recipeGeneration != this.seenRecipeReload) {
            this.seenRecipeReload = recipeGeneration;
            this.recipeScanPending = true;
        }
        if (++this.ejectCooldown >= 5) {
            this.ejectCooldown = 0;
            this.autoEjectToNeighbors();
        }
        // 红石模式不满足时暂停：不消耗能量也不推进进度，批次保留
        if (!this.redstoneAllows()) {
            this.setActive(false);
            return;
        }
        this.chargeFromEnergySlot();
        // 排气口被堵时不能继续下一份配方；先让已经完成配方的机器等待排气。
        if (this.machineLevel.isSteam() && this.needsVenting && !this.tryVent()) {
            this.setActive(false);
            return;
        }
        if (this.activeRecipe == null) {
            if (this.resolvePendingRecipe()) {
                // 已按存档里的配方恢复未完成的批次，继续推进
            } else if (!this.recipeScanPending) {
                // 没有输入/输出/能量/配方重载事件：保持待机，不扫描配方。
                if (this.running) {
                    this.stopRunning();
                }
                return;
            } else {
                this.recipeScanPending = false;
                if (!this.startRecipe()) {
                    this.logNoRecipeOnce();
                    this.stopRunning();
                    return;
                }
            }
        }
        if (!this.consumePower()) {
            this.setActive(false);
            return;
        }
        this.progress++;
        if (this.progress >= this.totalTicks) {
            this.finishRecipe();
        } else {
            this.setActive(true);
        }
    }

    private void autoEjectToNeighbors() {
        Level world = this.level;
        if (world == null) {
            return;
        }
        for (c_y.meknh_core.common.machine.config.MachineConfigType type
                : c_y.meknh_core.common.machine.config.MachineConfigType.VALUES) {
            if (!this.autoEject[type.ordinal()]) {
                continue;
            }
            // 蒸汽罐只进不出，禁止把蒸汽作为输出弹出。
            if (type == c_y.meknh_core.common.machine.config.MachineConfigType.CHEMICAL && this.machineLevel.isSteam()) {
                continue;
            }
            for (Direction side : Direction.values()) {
                if (!this.sideMode(type, side).allowsExtract()) {
                    continue;
                }
                BlockPos targetPos = this.worldPosition.relative(side);
                switch (type) {
                    case ITEM -> this.ejectItems(world, side, targetPos);
                    case FLUID -> this.ejectFluid(world, side, targetPos);
                    case CHEMICAL -> this.ejectChemical(world, side, targetPos);
                    case ENERGY -> {
                        // 机器本身不产能，能量自动输出无意义。
                    }
                }
            }
        }
    }

    private void ejectItems(Level world, Direction side, BlockPos targetPos) {
        net.neoforged.neoforge.items.IItemHandler target = world.getCapability(
                net.neoforged.neoforge.capabilities.Capabilities.ItemHandler.BLOCK,
                targetPos, side.getOpposite());
        if (target == null) {
            return;
        }
        for (int slot = this.inventory.inputSlots(); slot < this.inventory.getSlots(); slot++) {
            ItemStack stack = this.inventory.getStackInSlot(slot);
            if (stack.isEmpty()) {
                continue;
            }
            for (int targetSlot = 0; targetSlot < target.getSlots() && !stack.isEmpty(); targetSlot++) {
                ItemStack simulated = target.insertItem(targetSlot, stack, true);
                int accepted = stack.getCount() - simulated.getCount();
                if (accepted <= 0) {
                    continue;
                }
                ItemStack extracted = this.inventory.extractItem(slot, accepted, false);
                target.insertItem(targetSlot, extracted, false);
                stack = this.inventory.getStackInSlot(slot);
            }
        }
    }

    private void ejectFluid(Level world, Direction side, BlockPos targetPos) {
        if (this.outputFluidTank == null || this.outputFluidTank.isEmpty()) {
            return;
        }
        net.neoforged.neoforge.fluids.capability.IFluidHandler target = world.getCapability(
                net.neoforged.neoforge.capabilities.Capabilities.FluidHandler.BLOCK,
                targetPos, side.getOpposite());
        if (target == null) {
            return;
        }
        int accepted = target.fill(this.outputFluidTank.getFluid(),
                net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE);
        if (accepted <= 0) {
            return;
        }
        net.neoforged.neoforge.fluids.FluidStack drained = this.outputFluidTank.drain(accepted,
                net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE);
        if (!drained.isEmpty()) {
            target.fill(drained, net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE);
        }
    }

    private void ejectChemical(Level world, Direction side, BlockPos targetPos) {
        if (this.outputGasTank == null || this.outputGasTank.isEmpty()) {
            return;
        }
        mekanism.api.chemical.IChemicalHandler target = world.getCapability(
                mekanism.common.capabilities.Capabilities.CHEMICAL.block(),
                targetPos, side.getOpposite());
        if (target == null) {
            return;
        }
        ChemicalStack simulated = target.insertChemical(this.outputGasTank.getStack(), Action.SIMULATE);
        long accepted = this.outputGasTank.getStored() - simulated.getAmount();
        if (accepted <= 0L) {
            return;
        }
        ChemicalStack drained = this.outputGasTank.extract(accepted, Action.EXECUTE,
                mekanism.api.AutomationType.INTERNAL);
        if (!drained.isEmpty()) {
            target.insertChemical(drained, Action.EXECUTE);
        }
    }

    /**
     * 尝试开始一个新批次。
     *
     * <p>只有在「配方匹配 + 输出放得下 + 至少够一 tick 的能量」时才扣输入，
     * 避免没电时把玩家的原料吞掉。</p>
     */
    private boolean startRecipe() {
        Level world = this.level;
        if (world == null) {
            return false;
        }
        MachineRecipeInput input = this.recipeInput();
        RecipeHolder<MachineRecipe> holder = MachineRecipeLookup.find(world, this.definition.id(), this.machineLevel.recipeTier(), input);
        if (holder == null) {
            this.lastStartResult = StartResult.NO_RECIPE;
            return false;
        }
        MachineRecipe recipe = holder.value();
        // 并行数：等级上限，再受当前输入数量限制，最后降到输出放得下的最大值。
        int parallel = Math.min(this.machineLevel.parallel(), input.maxCrafts(recipe));
        if (parallel < 1) {
            this.lastStartResult = StartResult.NO_RECIPE;
            return false;
        }
        while (parallel > 1 && !this.canAccept(recipe, parallel)) {
            parallel--;
        }
        if (!this.canAccept(recipe, parallel)) {
            this.lastStartResult = StartResult.NO_OUTPUT_SPACE;
            return false;
        }

        int baseTicks = this.definition.resolveTime(recipe);
        // 并行不再附加能耗惩罚：每 tick 能耗仍按单份配方的 energy 计算。
        double amperage = this.definition.resolveEnergy(recipe);
        int countedOverclocks = Overclock.count(this.machineLevel, recipe.level());
        int countedTicks = Overclock.ticks(baseTicks, countedOverclocks, this.machineLevel);
        // 配方电压不跟随机器：配方写什么等级，就按该等级的电压计算能耗。
        long power = Overclock.energyPerTick(amperage, recipe.level(), countedOverclocks);
        long countedEnergyPerTick = this.machineLevel.isSteam() ? 0L : power;
        long countedSteamPerTick = this.machineLevel.steamPerTick(power);
        if (!this.canAffordTick(countedEnergyPerTick, countedSteamPerTick)) {
            this.lastStartResult = StartResult.NO_POWER;
            return false;
        }

        this.activeRecipe = recipe;
        this.activeRecipeId = holder.id();
        this.overclocks = countedOverclocks;
        this.activeParallel = parallel;
        this.totalTicks = countedTicks;
        this.energyPerTick = countedEnergyPerTick;
        this.steamPerTick = countedSteamPerTick;
        this.progress = 0;

        input.consume(recipe, parallel);
        this.noRecipeLogged = false;
        this.lastStartResult = StartResult.STARTED;
        this.setChanged();
        return true;
    }

    /**
     * 缓存里是否足够跑一 tick（避免没电时先把输入扣掉）。
     */
    private boolean canAffordTick(long energy, long steam) {
        if (this.machineLevel.isSteam()) {
            return steam <= 0L || (this.steamTank != null && this.steamTank.getStored() >= steam);
        }
        return energy <= 0L || (this.energyStorage != null && this.energyStorage.getEnergyStored() >= energy);
    }

    /**
     * 有输入却匹配不到配方时，每个方块实体只告警一次，方便排查数据包问题。
     */
    private void logNoRecipeOnce() {
        if (this.noRecipeLogged || !this.hasInputs()) {
            return;
        }
        this.noRecipeLogged = true;
        int itemCount = 0;
        for (int slot = 0; slot < this.inventory.inputSlots(); slot++) {
            if (!this.inventory.getStackInSlot(slot).isEmpty()) {
                itemCount++;
            }
        }
        int registered = this.level == null ? -1 : MachineRecipeLookup
                .allFor(this.level.getRecipeManager(), this.definition.id()).size();
        if (this.lastStartResult == StartResult.NO_POWER) {
            if (this.machineLevel.isSteam()) {
                LOGGER.warn("Machine {} ({}) has input but needs {} mB/t steam and only has {} mB; "
                                + "the batch will not start until the steam buffer is filled",
                        this.getBlockState().getBlock().getName().getString(), this.worldPosition,
                        this.steamPerTick, this.steamTank == null ? 0L : this.steamTank.getStored());
            } else {
                LOGGER.warn("Machine {} ({}) has input but needs {} FE/t and only has {} FE; "
                                + "the batch will not start until the energy buffer is filled",
                        this.getBlockState().getBlock().getName().getString(), this.worldPosition,
                        this.energyPerTick, this.energyStorage == null ? 0L : this.energyStorage.getEnergyStored());
            }
            return;
        }
        if (this.lastStartResult == StartResult.NO_OUTPUT_SPACE) {
            LOGGER.warn("Machine {} ({}) has input and a matching recipe but the output slots are full",
                    this.getBlockState().getBlock().getName().getString(), this.worldPosition);
            return;
        }
        if (registered == 0) {
            LOGGER.warn("Machine {} ({}) has input but 0 recipe(s) are registered for {}; "
                            + "check that recipe JSON lives in data/<namespace>/recipe/{}/*.json with "
                            + "\"type\": \"meknh_core:machine\" and \"id\": \"{}\"",
                    this.getBlockState().getBlock().getName().getString(), this.worldPosition,
                    this.definition.id(), this.definition.id().getPath(), this.definition.id());
        } else {
            LOGGER.warn("Machine {} ({}) has input ({} item slot(s) filled) but none of the {} registered "
                            + "recipe(s) matched; machine level is {} (recipes above it are skipped), "
                            + "check the recipe inputs",
                    this.getBlockState().getBlock().getName().getString(), this.worldPosition,
                    itemCount, registered, this.machineLevel.recipeTier().getSerializedName());
        }
    }

    /**
     * 输入槽或输入罐里是否有东西。
     */
    private boolean hasInputs() {
        for (int slot = 0; slot < this.inventory.inputSlots(); slot++) {
            if (!this.inventory.getStackInSlot(slot).isEmpty()) {
                return true;
            }
        }
        if (this.inputFluidTank != null && !this.inputFluidTank.isEmpty()) {
            return true;
        }
        return this.inputGasTank != null && !this.inputGasTank.isEmpty();
    }

    /**
     * 重载后恢复未完成的批次：按存档里的配方 ID 找回配方对象。
     */
    private boolean resolvePendingRecipe() {
        Level world = this.level;
        if (world == null || this.activeRecipeId == null) {
            return false;
        }
        RecipeHolder<?> holder = world.getRecipeManager().byKey(this.activeRecipeId).orElse(null);
        if (holder != null && holder.value() instanceof MachineRecipe recipe) {
            this.activeRecipe = recipe;
            this.activeParallel = Math.max(1, this.activeParallel);
            return true;
        }
        this.activeRecipeId = null;
        this.progress = 0;
        // 存档里的配方已经不存在：安排重扫，按当前输入找一份新配方。
        this.recipeScanPending = true;
        return false;
    }

    /**
     * 消耗本 tick 的能量/蒸汽。
     */
    private boolean consumePower() {
        if (this.machineLevel.isSteam()) {
            if (this.steamPerTick <= 0L || this.steamTank == null) {
                return true;
            }
            return this.steamTank.shrinkStack(this.steamPerTick, Action.EXECUTE) >= this.steamPerTick;
        }
        if (this.energyPerTick <= 0L) {
            return true;
        }
        return this.energyStorage != null && this.energyStorage.consume(this.energyPerTick);
    }

    /**
     * 完成当前批次：产出产物并复位。
     */
    private void finishRecipe() {
        MachineRecipe recipe = this.activeRecipe;
        if (recipe != null && this.level != null) {
            this.produce(recipe, this.level.random, this.activeParallel);
        }
        this.activeRecipe = null;
        this.activeRecipeId = null;
        this.activeParallel = 1;
        this.progress = 0;
        this.totalTicks = 0;
        this.running = false;
        if (this.machineLevel.isSteam()) {
            // 格雷式：每次完成配方都要排气；排气被堵时保留 needsVenting，
            // 下一次 serverTick 会阻止后续配方开始。
            this.needsVenting = true;
            this.tryVent();
        }
        // 本批结束后，下一批可能要接着跑：安排一次重扫（输入消耗时通常也已置位）。
        this.recipeScanPending = true;
        this.setActive(false);
        this.setChanged();
    }

    private void stopRunning() {
        if (this.progress != 0 || this.running) {
            this.progress = 0;
            this.activeParallel = 1;
            this.running = false;
            this.setChanged();
        }
        this.setActive(false);
    }

    private void setActive(boolean active) {
        if (this.running != active) {
            this.running = active;
        }
        Level world = this.level;
        if (world == null || world.isClientSide) {
            return;
        }
        BlockState state = this.getBlockState();
        if (state.hasProperty(MachineBlock.ACTIVE) && state.getValue(MachineBlock.ACTIVE) != active) {
            world.setBlock(this.worldPosition, state.setValue(MachineBlock.ACTIVE, active), Block.UPDATE_CLIENTS);
        }
    }

    /**
     * 构造输入视图：只包含输入物品槽与输入罐，避免把输出槽里的东西当成原料。
     */
    public MachineRecipeInput recipeInput() {
        return new MachineRecipeInput(new InputView(this.inventory), this.inputFluidTank,
                this.inputGasTank == null ? null : new CombinedChemicalHandler(this.inputGasTank));
    }

    /**
     * 只暴露输入物品槽的视图；允许扣除（供配方消耗输入）。
     */
    private static final class InputView implements net.neoforged.neoforge.items.IItemHandler {

        private final MachineItemHandler handler;

        private InputView(MachineItemHandler handler) {
            this.handler = handler;
        }

        @Override
        public int getSlots() {
            return this.handler.inputSlots();
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            return slot >= 0 && slot < this.getSlots() ? this.handler.getStackInSlot(slot) : ItemStack.EMPTY;
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            return slot >= 0 && slot < this.getSlots() ? this.handler.insertItem(slot, stack, simulate) : stack;
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            if (slot < 0 || slot >= this.getSlots() || amount <= 0) {
                return ItemStack.EMPTY;
            }
            ItemStack current = this.handler.getStackInSlot(slot);
            if (current.isEmpty()) {
                return ItemStack.EMPTY;
            }
            int taken = Math.min(amount, current.getCount());
            ItemStack result = current.copyWithCount(taken);
            if (!simulate) {
                this.handler.setStackInSlot(slot, taken >= current.getCount()
                        ? ItemStack.EMPTY
                        : current.copyWithCount(current.getCount() - taken));
            }
            return result;
        }

        @Override
        public int getSlotLimit(int slot) {
            return this.handler.getSlotLimit(slot);
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return slot >= 0 && slot < this.getSlots() && this.handler.isItemValid(slot, stack);
        }
    }

    @Override
    public int insertItem(ItemStack stack, boolean simulate) {
        // 输出槽不能走 ItemStackHandler#insertItem（它按 isItemValid 拒绝输出槽），
        // 否则 canFitOutputs 永远为 false，机器一开工就判定「产出放不下」而永远不启动。
        int inserted = this.inventory.insertOutput(stack, simulate);
        if (inserted > 0 && !simulate) {
            this.setChanged();
        }
        return inserted;
    }

    @Override
    public long insertFluid(FluidStack stack, boolean simulate) {
        if (this.outputFluidTank == null || stack.isEmpty()) {
            return 0L;
        }
        return this.outputFluidTank.fill(stack, simulate
                ? net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.SIMULATE
                : net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction.EXECUTE);
    }

    @Override
    public long insertChemical(ChemicalStack stack, boolean simulate) {
        if (this.outputGasTank == null || stack.isEmpty()) {
            return 0L;
        }
        ChemicalStack leftover = this.outputGasTank.insert(stack, simulate ? Action.SIMULATE : Action.EXECUTE,
                mekanism.api.AutomationType.INTERNAL);
        long inserted = stack.getAmount() - leftover.getAmount();
        if (inserted > 0 && !simulate) {
            this.setChanged();
        }
        return inserted;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.put("Inventory", this.inventory.serializeNBT(registries));
        if (this.energyStorage != null) {
            tag.put("Energy", this.energyStorage.serializeNBT(registries));
        }
        if (this.inputFluidTank != null) {
            tag.put("InputFluid", this.inputFluidTank.writeToNBT(registries, new CompoundTag()));
        }
        if (this.outputFluidTank != null) {
            tag.put("OutputFluid", this.outputFluidTank.writeToNBT(registries, new CompoundTag()));
        }
        if (this.inputGasTank != null) {
            tag.put("InputGas", this.inputGasTank.serializeNBT(registries));
        }
        if (this.outputGasTank != null) {
            tag.put("OutputGas", this.outputGasTank.serializeNBT(registries));
        }
        if (this.steamTank != null) {
            tag.put("Steam", this.steamTank.serializeNBT(registries));
        }
        tag.putInt("Progress", this.progress);
        tag.putInt("TotalTicks", this.totalTicks);
        tag.putInt("Overclocks", this.overclocks);
        tag.putInt("ActiveParallel", this.activeParallel);
        tag.putLong("EnergyPerTick", this.energyPerTick);
        tag.putLong("SteamPerTick", this.steamPerTick);
        if (this.activeRecipeId != null) {
            tag.putString("Recipe", this.activeRecipeId.toString());
        }
        if (this.exhaustSide != null) {
            tag.putInt("ExhaustSide", this.exhaustSide.ordinal());
        }
        tag.putBoolean("NeedsVenting", this.needsVenting);

        byte[] sides = new byte[this.sideModes.length * Direction.values().length];
        for (int type = 0; type < this.sideModes.length; type++) {
            for (int index = 0; index < this.sideModes[type].length; index++) {
                sides[type * this.sideModes[type].length + index] = (byte) this.sideModes[type][index].ordinal();
            }
        }
        tag.putByteArray("SideModes", sides);
        byte[] eject = new byte[this.autoEject.length];
        for (int index = 0; index < this.autoEject.length; index++) {
            eject[index] = (byte) (this.autoEject[index] ? 1 : 0);
        }
        tag.putByteArray("AutoEject", eject);
        tag.putByte("RedstoneMode", (byte) this.redstoneMode.ordinal());
        this.meknh_core$saveSecurity(tag);
        tag.putBoolean("StrictInput", this.strictInput);
        tag.putInt("OutputColor", this.outputColor);
        tag.putIntArray("InputColors", this.inputColors);
        tag.put("EnergySlot", this.energySlot.serializeNBT(registries));
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        if (tag.contains("Inventory")) {
            this.inventory.deserializeNBT(registries, tag.getCompound("Inventory"));
        }
        if (this.energyStorage != null && tag.contains("Energy")) {
            // 注意：NeoForge 的 EnergyStorage 序列化出来是「数值 Tag」（IntTag），
            // 不能用 getCompound 读，否则 deserializeNBT 会抛
            // IllegalArgumentException: Can not deserialize to an instance that isn't the default implementation
            this.energyStorage.setEnergyStored(tag.getInt("Energy"));
        }
        if (this.inputFluidTank != null && tag.contains("InputFluid")) {
            this.inputFluidTank.readFromNBT(registries, tag.getCompound("InputFluid"));
        }
        if (this.outputFluidTank != null && tag.contains("OutputFluid")) {
            this.outputFluidTank.readFromNBT(registries, tag.getCompound("OutputFluid"));
        }
        if (this.inputGasTank != null && tag.contains("InputGas")) {
            this.inputGasTank.deserializeNBT(registries, tag.getCompound("InputGas"));
        }
        if (this.outputGasTank != null && tag.contains("OutputGas")) {
            this.outputGasTank.deserializeNBT(registries, tag.getCompound("OutputGas"));
        }
        if (this.steamTank != null && tag.contains("Steam")) {
            this.steamTank.deserializeNBT(registries, tag.getCompound("Steam"));
        }
        this.progress = tag.getInt("Progress");
        this.totalTicks = tag.getInt("TotalTicks");
        this.overclocks = tag.getInt("Overclocks");
        this.activeParallel = Math.max(1, tag.getInt("ActiveParallel"));
        this.energyPerTick = tag.getLong("EnergyPerTick");
        this.steamPerTick = tag.getLong("SteamPerTick");
        this.activeRecipeId = tag.contains("Recipe") ? ResourceLocation.tryParse(tag.getString("Recipe")) : null;
        if (this.machineLevel.isSteam()) {
            if (tag.contains("ExhaustSide")) {
                int id = tag.getInt("ExhaustSide");
                Direction[] directions = Direction.values();
                if (id >= 0 && id < directions.length) {
                    this.exhaustSide = directions[id];
                }
            }
            this.needsVenting = tag.getBoolean("NeedsVenting");
            this.normalizeExhaustSide();
        } else {
            this.exhaustSide = null;
            this.needsVenting = false;
        }

        if (tag.contains("SideModes")) {
            byte[] sides = tag.getByteArray("SideModes");
            if (sides.length == Direction.values().length) {
                // 旧存档：一份全局配置，套用到所有传输类型。
                for (c_y.meknh_core.common.machine.config.SideMode[] modes : this.sideModes) {
                    for (int index = 0; index < modes.length; index++) {
                        modes[index] = c_y.meknh_core.common.machine.config.SideMode.byOrdinal(sides[index]);
                    }
                }
            } else {
                for (int type = 0; type < this.sideModes.length; type++) {
                    for (int index = 0; index < this.sideModes[type].length; index++) {
                        int offset = type * this.sideModes[type].length + index;
                        this.sideModes[type][index] = c_y.meknh_core.common.machine.config.SideMode.byOrdinal(
                                offset < sides.length ? sides[offset] : c_y.meknh_core.common.machine.config.SideMode.NONE.ordinal());
                    }
                }
            }
        }
        this.redstoneMode = c_y.meknh_core.common.machine.config.RedstoneMode.byOrdinal(tag.getByte("RedstoneMode"));
        if (tag.contains("AutoEject")) {
            byte[] eject = tag.getByteArray("AutoEject");
            for (int index = 0; index < this.autoEject.length; index++) {
                this.autoEject[index] = index < eject.length && eject[index] != 0;
            }
        }
        this.meknh_core$loadSecurity(tag);
        this.strictInput = tag.getBoolean("StrictInput");
        this.outputColor = tag.getInt("OutputColor");
        int[] colors = tag.getIntArray("InputColors");
        for (int index = 0; index < this.inputColors.length; index++) {
            this.inputColors[index] = index < colors.length ? colors[index] : 0;
        }

        if (tag.contains("EnergySlot")) {
            this.energySlot.deserializeNBT(registries, tag.getCompound("EnergySlot"));
        }
        this.normalizeSideModes();
        this.recipeScanPending = true;
    }

    /**
     * 读档/旋转后保证排气口不会落在机器正面上。
     */
    private void normalizeExhaustSide() {
        if (!this.machineLevel.isSteam()) {
            this.exhaustSide = null;
            return;
        }
        Direction front = this.frontFacing();
        if (this.exhaustSide == null || this.exhaustSide == front) {
            this.exhaustSide = front.getOpposite();
        }
    }

    /**
     * 旧存档可能保存了耗电机器不允许的能量 OUTPUT/BOTH；读档时统一降级为 NONE。
     */
    private void normalizeSideModes() {
        for (c_y.meknh_core.common.machine.config.MachineConfigType type
                : c_y.meknh_core.common.machine.config.MachineConfigType.VALUES) {
            for (Direction side : Direction.values()) {
                int index = side.ordinal();
                if (!this.allowsSideMode(type, this.sideModes[type.ordinal()][index])) {
                    this.sideModes[type.ordinal()][index] = c_y.meknh_core.common.machine.config.SideMode.NONE;
                }
            }
        }
    }
}
