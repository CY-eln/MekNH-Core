package c_y.meknh_core.api.multiblock;

import c_y.meknh_core.api.machine.CombinedChemicalHandler;
import c_y.meknh_core.api.machine.CombinedFluidHandler;
import c_y.meknh_core.api.machine.MachineItemHandler;
import c_y.meknh_core.api.recipe.MachineRecipe;
import c_y.meknh_core.common.data.overclock.Overclock;
import c_y.meknh_core.common.data.voltage.MachineLevel;
import c_y.meknh_core.common.data.voltage.VoltageTier;
import c_y.meknh_core.common.recipe.MachineOutput;
import c_y.meknh_core.common.recipe.MachineRecipeInput;
import c_y.meknh_core.common.recipe.MachineRecipeLookup;
import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import mekanism.api.Action;
import mekanism.api.AutomationType;
import mekanism.api.chemical.ChemicalStack;
import mekanism.api.chemical.IChemicalTank;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler;
import net.neoforged.neoforge.fluids.capability.templates.FluidTank;
import net.neoforged.neoforge.items.IItemHandler;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * 多方块控制器：结构匹配 + 仓室聚合 + 配方执行。
 *
 * <p>生命周期：</p>
 * <ol>
 *     <li>未成型时每 {@value #CHECK_INTERVAL} tick 尝试一次结构匹配；</li>
 *     <li>成型后每 {@value #VALIDATE_INTERVAL} tick 复检一次，仓室被拆/放错会立即失效；</li>
 *     <li>相邻方块变化与仓室移除会提前触发复检；</li>
 *     <li>成型的控制器从输入仓取原料、从能量仓扣 FE，按配方推进进度，
 *     完成后把产物写进输出仓。</li>
 * </ol>
 *
 * <p>控制器不提供 GUI：输入输出全部通过仓室能力（漏斗/管道/右键）完成。
 * 右键控制器会在聊天栏打印结构状态，方便搭结构时排查。</p>
 */
public class MultiblockControllerBlockEntity extends BlockEntity implements MachineOutput,
        c_y.meknh_core.common.security.SecureBlockEntity, MultiblockControllerGui {

    private static final Logger LOGGER = LogUtils.getLogger();

    /**
     * 拥有者（放下时写入）+ 安全等级。
     */
    private final c_y.meknh_core.common.security.SecurityState security =
            new c_y.meknh_core.common.security.SecurityState(this::meknh_core$markSecurityChanged);

    @Override
    public c_y.meknh_core.common.security.SecurityState securityState() {
        return this.security;
    }

    /**
     * 未成型时的结构复检间隔（tick）。与格雷一致：格雷的异步结构扫描每 5 tick 跑一轮，
     * 控制器每 4 轮（20 tick）检查一次未成型结构。
     */
    public static final int CHECK_INTERVAL = 20;

    /**
     * 成型后的结构复检间隔（tick）。
     *
     * <p>格雷的成型结构主要靠方块变化事件失效，没有周期复检；这里保留 20 tick 的兜底复检，
     * 节奏与格雷的结构检查相同（1 秒一次）。</p>
     */
    public static final int VALIDATE_INTERVAL = 20;

    /**
     * 空闲多久之后才把控制器/燃烧室切回「未激活」。
     *
     * <p>配方批次之间会有一两 tick 的空档，立刻熄火会让贴图一闪一闪。</p>
     */
    public static final int IDLE_GRACE_TICKS = 20;

    /**
     * 蒸汽多方块的蒸汽换算：{@code 2 mB = 1 FE}，与格雷 {@code SteamParallelMultiblockMachine.CONVERSION_RATE} 一致。
     *
     * <p>多方块不分低压/高压，恒用这个比率；低压/高压的 1 : 2 只用于单方块蒸汽机器。</p>
     */
    public static final long STEAM_MULTIBLOCK_MB_PER_FE = 2L;

    /**
     * 蒸汽多方块的配方时长倍率：固定 ×1.5，与格雷 {@code durationMultiplier(1.5)} 一致。
     */
    public static final double STEAM_MULTIBLOCK_TIME_MULTIPLIER = 1.5D;

    private final MultiblockDefinition definition;
    private final MachineLevel machineLevel;

    private boolean formed;
    private boolean needsValidation = true;
    private boolean checkRequested;
    private int checkCooldown = 5;
    private int validateCooldown = VALIDATE_INTERVAL;

    private List<MultiblockPart> parts = List.of();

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
    private int idleTicks;
    /**
     * 空闲时是否需要重新扫描配方。仓室输入/输出/能量变化、结构变化、
     * 配方重载等事件会置位；没有事件时不再每 tick 扫描。
     */
    private boolean recipeScanPending = true;
    /** 上次看到的配方重载代次。 */
    private long seenRecipeReload = -1L;

    private String lastError = "";

    public MultiblockControllerBlockEntity(BlockEntityType<?> type, BlockPos pos, BlockState state,
                                           MultiblockDefinition definition, MachineLevel level) {
        super(type, pos, state);
        this.definition = definition;
        this.machineLevel = level;
    }

    public MultiblockDefinition definition() {
        return this.definition;
    }

    public MachineLevel level() {
        return this.machineLevel;
    }

    public boolean isFormed() {
        return this.formed;
    }

    /**
     * 当前并行数（未运行时为 1）。
     */
    public int activeParallel() {
        return Math.max(1, this.activeParallel);
    }

    /**
     * 并行上限：结构 JSON 的 {@code parallel}，没写就用等级默认值。
     */
    public int maxParallel() {
        int configured = this.definition.parallel();
        return configured > 0 ? configured : this.machineLevel.parallel();
    }

    /**
     * 当前超频次数。
     */
    public int overclocks() {
        return this.overclocks;
    }

    /**
     * 所有蒸汽仓里的蒸汽总量（供 GUI / Jade 汇总用）。
     */
    public long steamStored() {
        return this.storedSteam();
    }

    /**
     * 所有蒸汽仓的容量总和。
     */
    public long steamCapacity() {
        long total = 0L;
        for (MultiblockPart part : this.parts) {
            if (part instanceof MultiblockPartBlockEntity partEntity
                    && partEntity.partType() == MultiblockPartType.STEAM_INPUT
                    && partEntity.chemicalTank() != null) {
                total += partEntity.chemicalTank().getCapacity();
            }
        }
        return total;
    }

    /**
     * 所有能源仓里的能量总量。
     */
    public long energyStored() {
        return this.storedEnergy();
    }

    /**
     * 所有能源仓的容量总和。
     */
    public long energyCapacity() {
        long total = 0L;
        for (MultiblockPart part : this.parts) {
            if (part instanceof MultiblockPartBlockEntity partEntity
                    && partEntity.partType() == MultiblockPartType.ENERGY_INPUT
                    && partEntity.energyStorage() != null) {
                total += partEntity.energyStorage().getMaxEnergyStored();
            }
        }
        return total;
    }

    /**
     * 通用多方块界面：一个只读信息屏（结构/状态/并行/蒸汽/能量/进度）。
     *
     * <p>焦炉、土高炉这类自带槽位与储罐的控制器会覆盖本方法，打开各自的菜单。</p>
     */
    @Override
    public boolean openControllerGui(net.minecraft.server.level.ServerPlayer player) {
        player.openMenu(new net.minecraft.world.SimpleMenuProvider(
                        (windowId, inventory, p) -> new c_y.meknh_core.common.gui.menu.MultiblockMenu(
                                windowId, inventory, this),
                        this.getBlockState().getBlock().getName()),
                buffer -> buffer.writeBlockPos(this.worldPosition));
        return true;
    }

    /**
     * 当前接入的仓室（未成型时为空）。
     */
    public List<MultiblockPart> parts() {
        return this.parts;
    }

    /**
     * 控制器自己的物品栏（焦炉这种把输入/输出槽放在控制器上的多方块用）。
     *
     * <p>普通控制器的物品都在仓室里，返回 {@code null}。</p>
     */
    @Nullable
    public MachineItemHandler ownItems() {
        return null;
    }

    /**
     * 控制器自己的流体罐（焦炉的杂酚油罐这种）；没有则返回 {@code null}。
     *
     * <p>和 {@link #ownItems()} 一起构成「存储挂在控制器身上」的约定：
     * 这种多方块的仓室只是代理，Jade 要去控制器取内容物。</p>
     */
    @Nullable
    public net.neoforged.neoforge.fluids.capability.templates.FluidTank ownFluidTank() {
        return null;
    }

    /**
     * 所有仓室（以及控制器自己的槽位）的**只读**物品视图。
     *
     * <p>暴露成物品能力只是为了 Jade 这类只读展示：带贴图的物品列表由 Jade 自带的物品组件画，
     * 我们不需要自己实现；插入/抽取一律拒绝，控制器不会因此多出一组接口。</p>
     */
    public IItemHandler itemContentsView() {
        List<MachineItemHandler> handlers = new ArrayList<>();
        MachineItemHandler own = this.ownItems();
        if (own != null) {
            handlers.add(own);
        }
        for (MultiblockPart part : this.parts) {
            if (part instanceof MultiblockPartBlockEntity entity && entity.items() != null) {
                handlers.add(entity.items());
            }
        }
        return handlers.isEmpty() ? EmptyItemHandler.INSTANCE : new CombinedItemHandler(handlers, true);
    }

    public boolean isRunning() {
        return this.running;
    }

    public int progress() {
        return this.progress;
    }

    public int totalTicks() {
        return this.totalTicks;
    }

    public long energyPerTick() {
        return this.energyPerTick;
    }

    public long steamPerTick() {
        return this.steamPerTick;
    }

    public String lastError() {
        return this.lastError;
    }

    private Direction facing() {
        BlockState state = this.getBlockState();
        return state.hasProperty(MultiblockControllerBlock.FACING)
                ? state.getValue(MultiblockControllerBlock.FACING)
                : Direction.NORTH;
    }

    // ------------------------------------------------------------------
    // Tick
    // ------------------------------------------------------------------

    /**
     * 服务端每 tick 调用。
     */
    /**
     * 客户端每 tick 的扩展点；默认无行为，特殊控制器可覆盖。
     */
    public void clientTick() {
    }

    public void serverTick() {
        Level world = this.getLevel();
        if (world == null || world.isClientSide) {
            return;
        }
        long recipeGeneration = MachineRecipeLookup.reloadGeneration();
        if (recipeGeneration != this.seenRecipeReload) {
            this.seenRecipeReload = recipeGeneration;
            this.recipeScanPending = true;
        }

        if (this.checkRequested) {
            this.checkRequested = false;
            if (!this.revalidate()) {
                return;
            }
        }

        if (this.needsValidation) {
            this.needsValidation = false;
            if (!this.revalidate()) {
                return;
            }
        }

        if (!this.formed) {
            if (--this.checkCooldown <= 0) {
                this.checkCooldown = CHECK_INTERVAL;
                this.tryForm();
            }
            return;
        }

        if (--this.validateCooldown <= 0) {
            this.validateCooldown = VALIDATE_INTERVAL;
            if (!this.revalidate()) {
                return;
            }
        }

        this.tickRecipe(world);
    }

    /**
     * 外部通知：结构可能变了，下一 tick 立即复检。
     */
    public void invalidateStructure() {
        this.checkRequested = true;
    }

    /**
     * 仓室内容或能量变化后由仓室调用：请求下一 tick 重新评估配方。
     */
    protected final void requestRecipeScan() {
        this.recipeScanPending = true;
    }

    /**
     * 取出并清除扫描请求；没有事件时返回 {@code false}。
     */
    protected final boolean takeRecipeScanRequest() {
        if (!this.recipeScanPending) {
            return false;
        }
        this.recipeScanPending = false;
        return true;
    }

    /**
     * 方块被移除时调用，断开所有仓室。
     *
     * <p>注意：此时方块正在被替换，不能再调用 {@code setBlock} 改状态，
     * 否则会和移除流程互相覆盖。这里只做内存清理。</p>
     */
    public void onControllerRemoved() {
        MultiblockStructureClaims.release(this.getLevel(), this.worldPosition);
        for (MultiblockPart part : this.parts) {
            part.unlinkController(this.worldPosition);
        }
        this.parts = List.of();
        this.formed = false;
        this.activeRecipe = null;
        this.activeRecipeId = null;
        this.progress = 0;
        this.totalTicks = 0;
        this.activeParallel = 1;
        this.energyPerTick = 0L;
        this.steamPerTick = 0L;
        this.running = false;
        this.setChanged();
    }

    /**
     * 立即做一次“成型则复检、未成型则尝试成型”。
     *
     * @return 复检后是否仍处于成型状态
     */
    private boolean revalidate() {
        Level world = this.getLevel();
        if (world == null || world.isClientSide) {
            return this.formed;
        }
        MultiblockStructure.MatchResult result = this.definition.structure()
                .match(world, this.worldPosition, this.facing());
        if (!result.formed()) {
            this.lastError = result.message();
            if (this.formed) {
                LOGGER.debug("Multiblock {} at {} broke: {}", this.definition.id(), this.worldPosition, this.lastError);
                this.deform();
            }
            return false;
        }
        for (MultiblockPart part : result.parts()) {
            BlockPos owner = part.controllerPos();
            if (owner != null && !owner.equals(this.worldPosition)) {
                this.lastError = "仓室已被另一个多方块占用";
                if (this.formed) {
                    this.deform();
                }
                return false;
            }
        }
        Set<BlockPos> claimedCells = this.claimedCells(world, result.parts());
        if (!MultiblockStructureClaims.canClaim(world, this.worldPosition, this.definition.share(), claimedCells)) {
            this.lastError = "结构方块已被另一个多方块占用";
            if (this.formed) {
                this.deform();
            }
            return false;
        }
        MultiblockStructureClaims.release(world, this.worldPosition);
        MultiblockStructureClaims.claim(world, this.worldPosition, this.definition.share(), claimedCells);
        boolean structureChanged = !this.formed || !sameParts(this.parts, result.parts());
        this.applyParts(result.parts());
        if (structureChanged) {
            // 新成型或换了仓室：按当前仓室内容重新找一次配方。
            this.recipeScanPending = true;
        }
        BlockState controllerState = this.getBlockState();
        if (controllerState.hasProperty(MultiblockControllerBlock.ACTIVE)) {
            // 每轮结构复检都对齐一次燃烧室：即使控制器早就是 active，也能补上没亮的火箱。
            this.setFireboxesActive(controllerState.getValue(MultiblockControllerBlock.ACTIVE));
        }
        if (!this.formed) {
            this.formed = true;
            this.setFormedState(true);
            this.lastError = "";
            LOGGER.debug("Multiblock {} at {} formed with {} part(s)",
                    this.definition.id(), this.worldPosition, this.parts.size());
        }
        return true;
    }

    private boolean tryForm() {
        return this.revalidate();
    }

    /**
     * 仓室列表是否与上一轮相同（按位置、类型与方块实体实例比较）。
     */
    private static boolean sameParts(List<MultiblockPart> previous, List<MultiblockPart> matched) {
        if (previous.size() != matched.size()) {
            return false;
        }
        for (int index = 0; index < previous.size(); index++) {
            MultiblockPart oldPart = previous.get(index);
            MultiblockPart newPart = matched.get(index);
            if (oldPart.self() != newPart.self()
                    || oldPart.partType() != newPart.partType()
                    || !oldPart.self().getBlockPos().equals(newPart.self().getBlockPos())) {
                return false;
            }
        }
        return true;
    }

    private Set<BlockPos> claimedCells(Level world, List<MultiblockPart> matched) {
        Set<BlockPos> partPositions = new HashSet<>();
        for (MultiblockPart part : matched) {
            partPositions.add(part.self().getBlockPos());
        }
        Set<BlockPos> cells = new HashSet<>();
        for (MultiblockStructure.Cell cell : this.definition.structure().cells()) {
            BlockPos pos = MultiblockStructure.offset(this.worldPosition, cell.dx(), cell.dy(), cell.dz(), this.facing());
            if (!partPositions.contains(pos) && !world.getBlockState(pos).isAir()) {
                cells.add(pos);
            }
        }
        return cells;
    }

    private void applyParts(List<MultiblockPart> matched) {
        // 每次复检都重新绑定，避免区块重载后持有失效引用。
        for (MultiblockPart part : this.parts) {
            part.unlinkController(this.worldPosition);
        }
        for (MultiblockPart part : matched) {
            part.linkController(this.worldPosition);
        }
        this.parts = List.copyOf(matched);
        // 成型外观：每个仓室换成「它替换掉的那个方块」的外壳（与格雷一致）。
        for (MultiblockPart part : matched) {
            if (part instanceof MultiblockPartBlockEntity entity) {
                entity.applyFormedCasing(this.cellBaseBlock(entity.getBlockPos()));
            }
        }
    }

    /**
     * 某个仓室占用的结构格子里，原本应该是哪个方块。
     */
    @Nullable
    private ResourceLocation cellBaseBlock(BlockPos pos) {
        for (MultiblockStructure.Cell cell : this.definition.structure().cells()) {
            BlockPos cellPos = MultiblockStructure.offset(this.worldPosition, cell.dx(), cell.dy(), cell.dz(),
                    this.facing());
            if (cellPos.equals(pos)) {
                return MultiblockCasings.baseBlock(cell);
            }
        }
        return null;
    }

    private void deform() {
        MultiblockStructureClaims.release(this.getLevel(), this.worldPosition);
        for (MultiblockPart part : this.parts) {
            part.unlinkController(this.worldPosition);
        }
        this.parts = List.of();
        this.formed = false;
        this.activeRecipe = null;
        this.activeRecipeId = null;
        this.progress = 0;
        this.totalTicks = 0;
        this.overclocks = 0;
        this.activeParallel = 1;
        this.energyPerTick = 0L;
        this.steamPerTick = 0L;
        this.running = false;
        this.idleTicks = 0;
        this.recipeScanPending = true;
        this.setFormedState(false);
        this.setActiveState(false);
        // 兜底：即使控制器的 active 已经是 false，也把结构里的燃烧室熄掉。
        this.setFireboxesActive(false);
        this.setChanged();
    }

    private void setFormedState(boolean formed) {
        Level world = this.getLevel();
        if (world == null || world.isClientSide) {
            return;
        }
        BlockState state = this.getBlockState();
        if (!state.hasProperty(MultiblockControllerBlock.FORMED)) {
            return;
        }
        if (state.getValue(MultiblockControllerBlock.FORMED) == formed) {
            return;
        }
        world.setBlock(this.worldPosition, state.setValue(MultiblockControllerBlock.FORMED, formed),
                Block.UPDATE_CLIENTS);
    }

    protected void setActiveState(boolean active) {
        Level world = this.getLevel();
        if (world == null || world.isClientSide) {
            return;
        }
        BlockState state = this.getBlockState();
        if (!state.hasProperty(MultiblockControllerBlock.ACTIVE)) {
            return;
        }
        if (state.getValue(MultiblockControllerBlock.ACTIVE) == active) {
            return;
        }
        world.setBlock(this.worldPosition, state.setValue(MultiblockControllerBlock.ACTIVE, active),
                Block.UPDATE_CLIENTS);
        // 只有状态真的变化时才扫一遍结构里的燃烧室，避免每 tick 遍历 27 个格子。
        this.setFireboxesActive(active);
    }

    /**
     * 没在干活时的处理：不立刻熄火，连续空闲超过 {@link #IDLE_GRACE_TICKS} 才切回未激活。
     *
     * <p>否则每批配方做完都会有一 tick 的「未激活」，控制器覆盖层与燃烧室会一闪一闪。</p>
     */
    private void markIdle() {
        this.running = false;
        if (this.idleTicks < Integer.MAX_VALUE) {
            this.idleTicks++;
        }
        if (this.idleTicks >= IDLE_GRACE_TICKS) {
            this.setActiveState(false);
        }
    }

    /**
     * 结构里的燃烧室外壳跟着控制器一起点火/熄火（与格雷一致）。
     */
    private void setFireboxesActive(boolean active) {
        Level world = this.getLevel();
        if (world == null || world.isClientSide || (active && !this.formed)) {
            return;
        }
        for (MultiblockStructure.Cell cell : this.definition.structure().cells()) {
            BlockPos pos = MultiblockStructure.offset(this.worldPosition, cell.dx(), cell.dy(), cell.dz(),
                    this.facing());
            BlockState state = world.getBlockState(pos);
            if (state.getBlock() instanceof c_y.meknh_core.common.casing.FireboxCasingBlock) {
                c_y.meknh_core.common.casing.FireboxCasingBlock.setActive(world, pos, active);
            }
            // 仓室占的是会“点火”的外壳（燃烧室）：跟着控制器一起切发光外观，
            // 否则旁边的燃烧室在烧、仓室那一格还是冷的。
            if (state.getBlock() instanceof MultiblockPartBlock partBlock
                    && state.hasProperty(MultiblockPartBlock.ACTIVE)
                    && (partBlock.partType() == MultiblockPartType.STEAM_INPUT
                        || ignitableCasing(state))
                    && state.getValue(MultiblockPartBlock.ACTIVE) != active) {
                world.setBlock(pos, state.setValue(MultiblockPartBlock.ACTIVE, active), Block.UPDATE_ALL);
            }
        }
    }

    /**
     * 该仓室当前替换的外壳是否带运行时发光层（例如燃烧室）。
     */
    private static boolean ignitableCasing(BlockState state) {
        if (!(state.getBlock() instanceof MultiblockPartBlock)
                || !state.hasProperty(MultiblockPartBlock.CASING)) {
            return false;
        }
        MultiblockCasings.Casing casing = MultiblockCasings.byIndex(state.getValue(MultiblockPartBlock.CASING));
        return casing != null && casing.hasEmissive();
    }

    // ------------------------------------------------------------------
    // 配方执行
    // ------------------------------------------------------------------

    protected void tickRecipe(Level world) {
        if (this.activeRecipe == null && this.activeRecipeId != null) {
            this.resolvePendingRecipe(world);
        }
        if (this.activeRecipe == null) {
            if (!this.takeRecipeScanRequest()) {
                // 没有仓室内容/能量变化、结构变化或配方重载：保持待机，不扫描配方。
                this.markIdle();
                return;
            }
            if (!this.startRecipe(world)) {
                this.markIdle();
                return;
            }
        }
        if (!this.consumePower()) {
            this.markIdle();
            return;
        }
        this.progress++;
        this.idleTicks = 0;
        this.running = true;
        this.setActiveState(true);
        if (this.progress >= this.totalTicks) {
            this.finishRecipe(world);
        }
    }

    private boolean startRecipe(Level world) {
        boolean noVoltage = this.definition.noVoltage();
        EnergyBudget.Summary electricBudget = noVoltage || this.machineLevel.isSteam()
                ? new EnergyBudget.Summary(null, 0L) : this.electricEnergyBudget();
        MachineLevel energyLevel = noVoltage ? null
                : (this.machineLevel.isSteam() ? this.steamEnergyLevel()
                : electricBudget.effectiveVoltage() == null ? null
                : MachineLevel.electric(electricBudget.effectiveVoltage()));
        if (!noVoltage && energyLevel == null) {
            // 没有能源仓（电力）或蒸汽仓：结构成型也不能开工。
            return false;
        }
        // 配方等级门槛：电力由最高等级的能源仓决定，蒸汽固定 ULV/LV；
        // 无电压结构不设等级门槛。
        VoltageTier allowedTier = noVoltage
                ? VoltageTier.IV
                : (this.machineLevel.isSteam() ? this.machineLevel.recipeTier() : energyLevel.voltage());

        MachineRecipeInput input = this.recipeInput();
        // 配方族就是多方块 ID；想让多方块跑别的机器的配方，在配方 JSON 里写 extra_type。
        RecipeHolder<MachineRecipe> holder = MachineRecipeLookup.find(world, this.definition.id(),
                allowedTier, input);
        if (holder == null) {
            return false;
        }
        MachineRecipe recipe = holder.value();

        // JSON 的 parallel 优先，未声明时沿用等级的默认并行（蒸汽等级默认 1）。
        int declaredParallel = this.definition.parallel();
        int parallelLimit = noVoltage ? 1
                : (declaredParallel > 0 ? declaredParallel : this.machineLevel.parallel());
        int parallel = Math.min(parallelLimit, input.maxCrafts(recipe));
        if (parallel < 1) {
            return false;
        }
        while (parallel > 1 && !this.canAccept(recipe, parallel)) {
            parallel--;
        }
        if (!this.canAccept(recipe, parallel)) {
            return false;
        }

        int baseTicks = this.definition.resolveTime(recipe);
        int countedOverclocks;
        int countedTicks;
        long countedEnergyPerTick = 0L;
        long countedSteamPerTick = 0L;

        if (noVoltage) {
            // 无电压：不超频、不耗能，按默认时间跑。
            countedOverclocks = 0;
            countedTicks = baseTicks;
        } else {
            double amperage = this.definition.resolveEnergy(recipe);
            // 超频次数由能源仓等级决定，而不是控制器方块等级。
            countedOverclocks = Overclock.count(energyLevel, recipe.level());
            if (this.machineLevel.isSteam()) {
                // 与格雷 SteamParallelMultiblockMachine 对齐：
                // 多方块不分低压/高压，恒 2 mB = 1 FE（CONVERSION_RATE = 2.0）；
                // 时长固定 ×1.5（不是单方块的 ×2 / ×1）；只接受 ≤LV 的配方（见上面的 allowedTier）。
                countedTicks = Math.max(1, (int) Math.round(baseTicks * STEAM_MULTIBLOCK_TIME_MULTIPLIER));
            } else {
                countedTicks = Overclock.ticks(baseTicks, countedOverclocks, this.machineLevel);
            }
            long power = Overclock.energyPerTick(amperage, recipe.level(), countedOverclocks);
            countedEnergyPerTick = this.machineLevel.isSteam() ? 0L : power;
            countedSteamPerTick = this.machineLevel.isSteam() ? power * STEAM_MULTIBLOCK_MB_PER_FE : 0L;
        }

        if (!noVoltage && !this.machineLevel.isSteam()
                && !electricBudget.canSupply(countedEnergyPerTick)) {
            // 额定功率不足：不能靠电池缓存跨过单 tick 的功率上限。
            return false;
        }
        if (!this.canAfford(countedEnergyPerTick, countedSteamPerTick)) {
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
        this.setChanged();
        return true;
    }

    /**
     * 蒸汽多方块必须有至少一个蒸汽仓；等级固定为控制器自己的 ULV/LV。
     */
    @Nullable
    private MachineLevel steamEnergyLevel() {
        for (MultiblockPart part : this.parts) {
            if (part instanceof MultiblockPartBlockEntity partEntity
                    && partEntity.partType() == MultiblockPartType.STEAM_INPUT
                    && partEntity.chemicalTank() != null) {
                return this.machineLevel;
            }
        }
        return null;
    }

    /**
     * 汇总电力多方块的能源仓。
     *
     * <p>总额定功率是各仓室（自身电压 × 自身安培数）之和；等效电压由同等级仓室
     * 两两合成高一级（沿用升压规则）。升压后的等效电压只决定配方门槛与超频次数，
     * 不会放大总额定功率。蒸汽仓不参与电力预算。</p>
     */
    private EnergyBudget.Summary electricEnergyBudget() {
        List<EnergyBudget.Hatch> hatches = new ArrayList<>();
        for (MultiblockPart part : this.parts) {
            if (part instanceof MultiblockPartBlockEntity partEntity
                    && partEntity.partType() == MultiblockPartType.ENERGY_INPUT
                    && partEntity.energyStorage() != null) {
                hatches.add(new EnergyBudget.Hatch(partEntity.level().voltage(), partEntity.amp()));
            }
        }
        return EnergyBudget.summarize(hatches);
    }

    /**
     * 当前电力多方块所有能源仓的总额定输入功率（FE/t）。
     */
    public long energyRatedPower() {
        return this.machineLevel.isSteam() ? 0L : this.electricEnergyBudget().ratedPower();
    }

    private void resolvePendingRecipe(Level world) {
        ResourceLocation recipeId = this.activeRecipeId;
        if (recipeId == null) {
            return;
        }
        var holder = world.getRecipeManager().byKey(recipeId).orElse(null);
        if (holder != null && holder.value() instanceof MachineRecipe recipe) {
            this.activeRecipe = recipe;
            this.activeParallel = Math.max(1, this.activeParallel);
            return;
        }
        // 配方被数据包删掉了：放弃这一批，避免卡进度。
        this.activeRecipeId = null;
        this.progress = 0;
        this.totalTicks = 0;
        this.activeParallel = 1;
        // 配方已被删除：下一 tick 按当前输入重新找一份。
        this.recipeScanPending = true;
    }

    private void finishRecipe(Level world) {
        MachineRecipe recipe = this.activeRecipe;
        if (recipe != null) {
            this.produce(recipe, world.random, this.activeParallel);
        }
        this.activeRecipe = null;
        this.activeRecipeId = null;
        this.progress = 0;
        this.totalTicks = 0;
        this.overclocks = 0;
        this.activeParallel = 1;
        this.energyPerTick = 0L;
        this.steamPerTick = 0L;
        this.running = false;
        // 本批结束后下一批可能直接接着跑。
        this.recipeScanPending = true;
        // 不立刻熄火：下一 tick 若还有料会直接接着跑，避免批次之间闪一下未激活。
        this.setChanged();
    }

    private boolean canAfford(long energy, long steam) {
        if (steam > 0L) {
            return this.storedSteam() >= steam;
        }
        return energy <= 0L || this.storedEnergy() >= energy;
    }

    private boolean consumePower() {
        if (this.definition.noVoltage()) {
            return true;
        }
        if (this.steamPerTick > 0L) {
            return this.consumeSteam(this.steamPerTick);
        }
        if (this.energyPerTick <= 0L) {
            return true;
        }
        if (!this.electricEnergyBudget().canSupply(this.energyPerTick)) {
            return false;
        }
        return this.consumeEnergy(this.energyPerTick);
    }

    private long storedEnergy() {
        long total = 0L;
        for (MultiblockPart part : this.parts) {
            if (part instanceof MultiblockPartBlockEntity partEntity
                    && partEntity.partType() == MultiblockPartType.ENERGY_INPUT
                    && partEntity.energyStorage() != null) {
                total += partEntity.energyStorage().getEnergyStored();
            }
        }
        return total;
    }

    private boolean consumeEnergy(long amount) {
        long remaining = amount;
        for (MultiblockPart part : this.parts) {
            if (remaining <= 0L) {
                break;
            }
            if (part instanceof MultiblockPartBlockEntity partEntity
                    && partEntity.partType() == MultiblockPartType.ENERGY_INPUT
                    && partEntity.energyStorage() != null) {
                long stored = partEntity.energyStorage().getEnergyStored();
                long taken = Math.min(stored, remaining);
                if (taken > 0L && partEntity.energyStorage().consume(taken)) {
                    remaining -= taken;
                }
            }
        }
        return remaining <= 0L;
    }

    private long storedSteam() {
        long total = 0L;
        for (MultiblockPart part : this.parts) {
            if (part instanceof MultiblockPartBlockEntity partEntity
                    && partEntity.partType() == MultiblockPartType.STEAM_INPUT
                    && partEntity.chemicalTank() != null) {
                total += partEntity.chemicalTank().getStored();
            }
        }
        return total;
    }

    private boolean consumeSteam(long amount) {
        long remaining = amount;
        for (MultiblockPart part : this.parts) {
            if (remaining <= 0L) {
                break;
            }
            if (part instanceof MultiblockPartBlockEntity partEntity
                    && partEntity.partType() == MultiblockPartType.STEAM_INPUT
                    && partEntity.chemicalTank() != null) {
                long drained = partEntity.chemicalTank().shrinkStack(remaining, Action.EXECUTE);
                remaining -= drained;
            }
        }
        return remaining <= 0L;
    }

    // ------------------------------------------------------------------
    // 输入 / 输出
    // ------------------------------------------------------------------

    private MachineRecipeInput recipeInput() {
        List<MachineItemHandler> itemInputs = new ArrayList<>();
        List<FluidTank> fluidInputs = new ArrayList<>();
        List<IChemicalTank> chemicalInputs = new ArrayList<>();
        for (MultiblockPart part : this.parts) {
            if (!(part instanceof MultiblockPartBlockEntity partEntity)) {
                continue;
            }
            switch (partEntity.partType()) {
                case ITEM_INPUT, STEAM_ITEM_INPUT -> {
                    if (partEntity.items() != null) {
                        itemInputs.add(partEntity.items());
                    }
                }
                case FLUID_INPUT -> {
                    // MEK 逻辑槽：同一仓室既能提供流体也能提供化学品。
                    if (partEntity.fluidTank() != null) {
                        fluidInputs.add(partEntity.fluidTank());
                    }
                    if (partEntity.chemicalTank() != null) {
                        chemicalInputs.add(partEntity.chemicalTank());
                    }
                }
                default -> {
                }
            }
        }
        IItemHandler items = itemInputs.isEmpty() ? EmptyItemHandler.INSTANCE : new CombinedItemHandler(itemInputs);
        IFluidHandler fluids = fluidInputs.isEmpty() ? null : new CombinedFluidHandler(fluidInputs);
        var chemicals = chemicalInputs.isEmpty() ? null : new CombinedChemicalHandler(chemicalInputs);
        return new MachineRecipeInput(items, fluids, chemicals);
    }

    @Override
    public int insertItem(ItemStack stack, boolean simulate) {
        int remaining = stack.getCount();
        for (MultiblockPart part : this.parts) {
            if (remaining <= 0) {
                break;
            }
            if (part instanceof MultiblockPartBlockEntity partEntity
                    && (partEntity.partType() == MultiblockPartType.ITEM_OUTPUT || partEntity.partType() == MultiblockPartType.STEAM_ITEM_OUTPUT)
                    && partEntity.items() != null) {
                int inserted = partEntity.items().insertOutput(stack.copyWithCount(remaining), simulate);
                remaining -= inserted;
            }
        }
        return stack.getCount() - remaining;
    }

    @Override
    public long insertFluid(FluidStack stack, boolean simulate) {
        long remaining = stack.getAmount();
        IFluidHandler.FluidAction action = simulate
                ? IFluidHandler.FluidAction.SIMULATE
                : IFluidHandler.FluidAction.EXECUTE;
        for (MultiblockPart part : this.parts) {
            if (remaining <= 0L) {
                break;
            }
            if (part instanceof MultiblockPartBlockEntity partEntity
                    && (partEntity.partType() == MultiblockPartType.FLUID_OUTPUT
                    || partEntity.partType() == MultiblockPartType.PUMP_HATCH)
                    && partEntity.fluidTank() != null) {
                int filled = partEntity.fluidTank().fill(
                        stack.copyWithAmount((int) Math.min(Integer.MAX_VALUE, remaining)), action);
                remaining -= filled;
            }
        }
        return stack.getAmount() - remaining;
    }

    @Override
    public long insertChemical(ChemicalStack stack, boolean simulate) {
        long remaining = stack.getAmount();
        Action action = simulate ? Action.SIMULATE : Action.EXECUTE;
        for (MultiblockPart part : this.parts) {
            if (remaining <= 0L) {
                break;
            }
            if (part instanceof MultiblockPartBlockEntity partEntity
                    && partEntity.partType() == MultiblockPartType.FLUID_OUTPUT
                    && partEntity.chemicalTank() != null) {
                ChemicalStack leftover = partEntity.chemicalTank().insert(
                        stack.copyWithAmount(remaining), action, AutomationType.INTERNAL);
                remaining -= stack.copyWithAmount(remaining).getAmount() - leftover.getAmount();
            }
        }
        return stack.getAmount() - remaining;
    }

    // ------------------------------------------------------------------
    // 诊断
    // ------------------------------------------------------------------

    /**
     * 右键控制器时把结构状态打印到聊天栏。
     */
    public void sendStatus(Player player) {
        if (this.formed) {
            player.displayClientMessage(Component.translatable("multiblock.meknh_core.status.formed",
                            this.definition.id().toString(),
                            this.progress + "/" + this.totalTicks,
                            this.activeParallel)
                    .withStyle(ChatFormatting.GREEN), false);
        } else {
            player.displayClientMessage(Component.translatable("multiblock.meknh_core.status.unformed",
                            this.lastError.isEmpty() ? "-" : this.lastError)
                    .withStyle(ChatFormatting.RED), false);
        }
    }

    // ------------------------------------------------------------------
    // 存档
    // ------------------------------------------------------------------

    @Override
    public void setRemoved() {
        MultiblockStructureClaims.release(this.getLevel(), this.worldPosition);
        super.setRemoved();
    }

    /**
     * 同步 owner/安全等级到客户端（客户端要按 owner 判定挖掘进度）。
     */
    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return this.saveWithoutMetadata(registries);
    }

    @Override
    public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket() {
        return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putBoolean("Formed", this.formed);
        this.meknh_core$saveSecurity(tag);
        tag.putInt("Progress", this.progress);
        tag.putInt("TotalTicks", this.totalTicks);
        tag.putInt("Overclocks", this.overclocks);
        tag.putInt("ActiveParallel", this.activeParallel);
        tag.putLong("EnergyPerTick", this.energyPerTick);
        tag.putLong("SteamPerTick", this.steamPerTick);
        if (this.activeRecipeId != null) {
            tag.putString("Recipe", this.activeRecipeId.toString());
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        this.progress = tag.getInt("Progress");
        this.meknh_core$loadSecurity(tag);
        this.totalTicks = tag.getInt("TotalTicks");
        this.overclocks = tag.getInt("Overclocks");
        this.activeParallel = Math.max(1, tag.getInt("ActiveParallel"));
        this.energyPerTick = tag.getLong("EnergyPerTick");
        this.steamPerTick = tag.getLong("SteamPerTick");
        this.activeRecipeId = tag.contains("Recipe") ? ResourceLocation.tryParse(tag.getString("Recipe")) : null;
        this.formed = false;
        this.needsValidation = true;
        this.checkCooldown = 1;
        this.recipeScanPending = true;
    }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    /**
     * 多个物品仓的只读/可抽取视图，供 {@link MachineRecipeInput} 统计与扣除原料。
     */
    private static final class CombinedItemHandler implements IItemHandler {

        private final List<MachineItemHandler> handlers;
        private final int[] offsets;
        private final boolean readOnly;

        private CombinedItemHandler(List<MachineItemHandler> handlers) {
            this(handlers, false);
        }

        private CombinedItemHandler(List<MachineItemHandler> handlers, boolean readOnly) {
            this.handlers = List.copyOf(handlers);
            this.readOnly = readOnly;
            this.offsets = new int[this.handlers.size()];
            int total = 0;
            for (int index = 0; index < this.handlers.size(); index++) {
                this.offsets[index] = total;
                total += this.handlers.get(index).getSlots();
            }
        }

        private int handlerIndex(int slot) {
            for (int index = this.handlers.size() - 1; index >= 0; index--) {
                if (slot >= this.offsets[index]) {
                    return index;
                }
            }
            return -1;
        }

        @Override
        public int getSlots() {
            int total = 0;
            for (MachineItemHandler handler : this.handlers) {
                total += handler.getSlots();
            }
            return total;
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            int index = this.handlerIndex(slot);
            return index < 0 ? ItemStack.EMPTY
                    : this.handlers.get(index).getStackInSlot(slot - this.offsets[index]);
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            return stack;
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            if (this.readOnly) {
                // 只读视图只给 Jade 之类的展示用，不能被管道/漏斗抽走。
                return ItemStack.EMPTY;
            }
            int index = this.handlerIndex(slot);
            return index < 0 ? ItemStack.EMPTY
                    : this.handlers.get(index).extractItem(slot - this.offsets[index], amount, simulate);
        }

        @Override
        public int getSlotLimit(int slot) {
            int index = this.handlerIndex(slot);
            return index < 0 ? 0 : this.handlers.get(index).getSlotLimit(slot - this.offsets[index]);
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return false;
        }
    }

    /**
     * 没有任何输入物品仓时给配方匹配用的空视图。
     */
    private enum EmptyItemHandler implements IItemHandler {
        INSTANCE;

        @Override
        public int getSlots() {
            return 0;
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            return ItemStack.EMPTY;
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            return stack;
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            return ItemStack.EMPTY;
        }

        @Override
        public int getSlotLimit(int slot) {
            return 0;
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return false;
        }
    }
}
