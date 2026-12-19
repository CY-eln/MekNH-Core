package c_y.meknh_core.common.pipe;

import c_y.meknh_core.api.pipe.PipeConnections;
import c_y.meknh_core.common.data.voltage.VoltageTier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;
import org.jetbrains.annotations.Nullable;

/**
 * GT 式 FE 电网。
 *
 * <p>和旧实现的区别：</p>
 * <ul>
 *     <li>电缆只是导线，<b>不参与传输</b>；{@link FePipeDefinition} 里的容量只是「耐压 × 额定安培」。
 *         唯一的例外是每根电缆一个<b>一包大小的入口缓存</b>，用来接住别人（其它模组 / Mek 严格能量）
 *         推进电缆的 FE，下次结算就按电缆等级折算成安培发出去；</li>
 *     <li>包电压由<b>电源</b>决定（{@link FeEnergyEndpoint#outputVoltage()}，入口缓存用电缆等级），
 *         沿途每格扣 {@link FePipeDefinition#lossPerBlock()}；</li>
 *     <li>一个 tick 内完成「源 → 路径 → 汇」，源只取出汇实际收下的安培；</li>
 *     <li>源电压超过线缆耐压会升温，达到熔点烧成火；超过汇的输入电压会炸汇。</li>
 * </ul>
 *
 * <p>外来 FE（其它模组的 {@code IEnergyStorage} / Mek 严格能量）有两条入口：相邻电缆每 tick
 * 主动拉一次，或者对方直接推进电缆的入口缓存；两条路都按<b>相邻电缆的等级</b>折算：
 * {@code 电压 = 电缆等级电压}，{@code 安培 = 可用 FE / 电压}，再按同样的规则传输。</p>
 */
public final class FeEnergyNet {

    /**
     * 电缆默认温度（K），和格雷一致。
     */
    public static final int DEFAULT_TEMPERATURE = 293;

    /**
     * 电缆熔点（K），到温后烧成火。
     */
    public static final int MELT_TEMPERATURE = 3000;

    /**
     * 1 FE = 2.5 J，Mek 严格能量与 FE 的唯一换算点。
     */
    public static final double JOULE_PER_FE = 2.5D;

    private static final int MAX_CABLES = 4096;
    private static final Map<ServerLevel, TickState> STATE = new WeakHashMap<>();

    private FeEnergyNet() {
    }

    /**
     * 每 tick 由电缆方块实体调用；同一条网络每 tick 只会结算一次。
     */
    public static void tick(ServerLevel level, BlockPos start) {
        TickState state = STATE.computeIfAbsent(level, ignored -> new TickState());
        long now = level.getGameTime();
        if (state.time != now) {
            state.time = now;
            state.done.clear();
        }
        if (!state.done.add(start)) {
            return;
        }
        List<Cable> cables = collect(level, start, state.done);
        if (!cables.isEmpty()) {
            new Network(level, cables).tick();
        }
    }

    private static List<Cable> collect(ServerLevel level, BlockPos start, Set<BlockPos> done) {
        List<Cable> cables = new ArrayList<>();
        Set<BlockPos> visited = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        visited.add(start);
        queue.add(start);
        while (!queue.isEmpty() && cables.size() < MAX_CABLES) {
            BlockPos pos = queue.poll();
            BlockEntity cableEntity = level.getBlockEntity(pos);
            if (!(cableEntity instanceof FeCableAccess access)) {
                continue;
            }
            FePipeDefinition definition = access.meknh_core$feDefinition();
            if (definition == null) {
                continue;
            }
            cables.add(new Cable(pos.immutable(), definition, access));
            done.add(pos.immutable());
            for (Direction side : Direction.values()) {
                if (!PipeConnections.isConnectionEnabled(cableEntity, side)) {
                    continue;
                }
                BlockPos next = pos.relative(side);
                BlockEntity neighbor = level.getBlockEntity(next);
                if (neighbor instanceof FeCableAccess
                        && PipeConnections.isConnectionEnabled(neighbor, side.getOpposite())
                        && visited.add(next)) {
                    queue.add(next);
                }
            }
        }
        return cables;
    }

    /**
     * 线缆等级序号，和 {@link VoltageTier#level()} 对齐：ULV=0、LV=1……
     */
    public static int tierIndex(long voltage) {
        int index = 0;
        for (VoltageTier tier : VoltageTier.values()) {
            if (tier.voltage() <= voltage) {
                index = Math.max(index, tier.level());
            }
        }
        return index;
    }

    /**
     * 格雷的过压升温公式：每差一级加 {@code ln(diff) * 45 + 36.5} K。
     *
     * @return 这次过压要加的温度；包电压没有超过线缆耐压时返回 0
     */
    public static int overvoltageHeat(long packetVoltage, long cableVoltage) {
        int difference = tierIndex(packetVoltage) - tierIndex(cableVoltage);
        if (difference <= 0) {
            return 0;
        }
        return (int) (Math.log(difference) * 45.0D + 36.5D);
    }

    private record Cable(BlockPos pos, FePipeDefinition definition, FeCableAccess access) {
    }

    private record Sink(BlockPos cablePos, FeEnergyEndpoint endpoint) {
    }

    private record Route(long loss, List<BlockPos> path) {
    }

    private record Entry(BlockPos pos, long loss) {
    }

    private interface Source {

        BlockPos cablePos();

        long voltage();

        long amperage();

        long availableAmps();

        long extract(long amperage);

        @Nullable
        FeEnergyEndpoint endpoint();
    }

    /**
     * 本模组机器 / 能源仓：电压由端点自己给出。
     */
    private record EndpointSource(BlockPos cablePos, FeEnergyEndpoint endpoint) implements Source {

        @Override
        public long voltage() {
            return this.endpoint.outputVoltage();
        }

        @Override
        public long amperage() {
            return this.endpoint.outputAmperage();
        }

        @Override
        public long availableAmps() {
            long voltage = this.voltage();
            return voltage <= 0L ? 0L : this.endpoint.storedFe() / voltage;
        }

        @Override
        public long extract(long amperage) {
            return this.endpoint.extractFe(this.voltage(), amperage);
        }
    }

    /**
     * 外来 FE / Mek 严格能量：电压按相邻电缆的等级折算。
     */
    private record ForeignSource(BlockPos cablePos, @Nullable IEnergyStorage fe,
                                 @Nullable mekanism.api.energy.IStrictEnergyHandler strict,
                                 long voltage, long amperage) implements Source {

        @Override
        public long availableAmps() {
            long budget = this.voltage * this.amperage;
            if (this.fe != null) {
                int got = this.fe.extractEnergy((int) Math.min(Integer.MAX_VALUE, budget), true);
                return got / this.voltage;
            }
            long joules = Math.round(budget * JOULE_PER_FE);
            long got = this.strict.extractEnergy(0, joules, mekanism.api.Action.SIMULATE);
            return Math.round(got / JOULE_PER_FE) / this.voltage;
        }

        @Override
        public long extract(long amperage) {
            long budget = this.voltage * amperage;
            if (this.fe != null) {
                int got = this.fe.extractEnergy((int) Math.min(Integer.MAX_VALUE, budget), false);
                return got / this.voltage;
            }
            long joules = Math.round(budget * JOULE_PER_FE);
            long got = this.strict.extractEnergy(0, joules, mekanism.api.Action.EXECUTE);
            return Math.round(got / JOULE_PER_FE) / this.voltage;
        }

        @Override
        public @Nullable FeEnergyEndpoint endpoint() {
            return null;
        }
    }

    /**
     * 电缆入口缓存：别人推进来的 FE / J，按当前电缆等级折算成安培。
     */
    private record InboxSource(BlockPos cablePos, FeCableAccess access, FePipeDefinition definition,
                               long amperage) implements Source {

        @Override
        public long voltage() {
            return this.definition.tier().voltage();
        }

        @Override
        public long availableAmps() {
            long voltage = this.voltage();
            return voltage <= 0L ? 0L : this.access.meknh_core$inbox() / voltage;
        }

        @Override
        public long extract(long amperage) {
            long voltage = this.voltage();
            long budget = Math.min(this.access.meknh_core$inbox(), voltage * amperage);
            long used = budget / voltage;
            if (used > 0L) {
                this.access.meknh_core$setInbox(this.access.meknh_core$inbox() - used * voltage);
            }
            return used;
        }

        @Override
        public @Nullable FeEnergyEndpoint endpoint() {
            return null;
        }
    }

    private static final class TickState {

        private long time = Long.MIN_VALUE;
        private final Set<BlockPos> done = new HashSet<>();
    }

    private static final class Network {

        private final ServerLevel level;
        private final List<Cable> cables;
        private final Map<BlockPos, Cable> byPos = new HashMap<>();
        private final List<Source> sources = new ArrayList<>();
        private final List<Sink> sinks = new ArrayList<>();
        private final Set<BlockEntity> sinkSeen = new HashSet<>();
        private final Set<BlockEntity> sourceSeen = new HashSet<>();
        private long wireVoltage = Long.MAX_VALUE;
        private int wireAmperage = Integer.MAX_VALUE;

        private Network(ServerLevel level, List<Cable> cables) {
            this.level = level;
            this.cables = cables;
            for (Cable cable : cables) {
                this.byPos.put(cable.pos(), cable);
                this.wireVoltage = Math.min(this.wireVoltage, cable.definition().tier().voltage());
                this.wireAmperage = Math.min(this.wireAmperage, cable.definition().amperage());
            }
        }

        private void tick() {
            if (this.wireVoltage == Long.MAX_VALUE) {
                return;
            }
            this.scanEndpoints();
            this.collectInboxes();
            this.cool();
            for (Source source : this.sources) {
                this.push(source);
            }
        }

        /**
         * 外来 FE / Mek 严格能量推进电缆入口的缓存：按电缆等级折算成安培，和机器源一起发出去。
         */
        private void collectInboxes() {
            for (Cable cable : this.cables) {
                if (cable.access().meknh_core$inbox() <= 0L) {
                    continue;
                }
                this.sources.add(new InboxSource(cable.pos(), cable.access(), cable.definition(),
                        Math.min(cable.definition().amperage(), this.wireAmperage)));
            }
        }

        private void scanEndpoints() {
            for (Cable cable : this.cables) {
                BlockEntity cableEntity = this.level.getBlockEntity(cable.pos());
                if (cableEntity == null) {
                    continue;
                }
                for (Direction side : Direction.values()) {
                    if (!PipeConnections.isConnectionEnabled(cableEntity, side)) {
                        continue;
                    }
                    BlockPos target = cable.pos().relative(side);
                    if (this.byPos.containsKey(target)) {
                        continue;
                    }
                    Direction face = side.getOpposite();
                    BlockEntity blockEntity = this.level.getBlockEntity(target);
                    if (blockEntity instanceof FeCableAccess) {
                        continue;
                    }
                    if (blockEntity instanceof FeEnergyEndpoint endpoint) {
                        if (endpoint.acceptsFeFrom(face) && this.sinkSeen.add(blockEntity)) {
                            this.sinks.add(new Sink(cable.pos(), endpoint));
                        }
                        if (endpoint.outputsFeTo(face) && endpoint.storedFe() > 0L
                                && this.sourceSeen.add(blockEntity)) {
                            this.sources.add(new EndpointSource(cable.pos(), endpoint));
                        }
                        continue;
                    }
                    if (blockEntity != null) {
                        this.scanForeignSource(cable, target, face, blockEntity);
                    }
                }
            }
        }

        /**
         * 外来 FE / Mek 严格能量：和格雷一样，电缆只「拉」相邻储能，不要求对方支持插入。
         */
        private void scanForeignSource(Cable cable, BlockPos target, Direction face, BlockEntity blockEntity) {
            if (!this.sourceSeen.add(blockEntity)) {
                return;
            }
            long voltage = cable.definition().tier().voltage();
            int amperage = Math.min(cable.definition().amperage(), this.wireAmperage);
            IEnergyStorage fe = this.level.getCapability(Capabilities.EnergyStorage.BLOCK, target, face);
            if (fe != null && fe.canExtract()) {
                this.sources.add(new ForeignSource(cable.pos(), fe, null, voltage, amperage));
                return;
            }
            mekanism.api.energy.IStrictEnergyHandler strict = this.level.getCapability(
                    mekanism.common.capabilities.Capabilities.STRICT_ENERGY.block(), target, face);
            if (strict != null) {
                this.sources.add(new ForeignSource(cable.pos(), null, strict, voltage, amperage));
                return;
            }
            this.sourceSeen.remove(blockEntity);
        }

        private void push(Source source) {
            long voltage = source.voltage();
            if (voltage <= 0L) {
                return;
            }
            long maxAmps = Math.min(source.amperage(), this.wireAmperage);
            if (maxAmps <= 0L) {
                return;
            }
            Map<BlockPos, Route> routes = this.routes(source.cablePos());
            if (routes.isEmpty()) {
                return;
            }
            List<Sink> ordered = new ArrayList<>(this.sinks);
            ordered.sort(Comparator.comparingLong(sink -> {
                Route route = routes.get(sink.cablePos());
                return route == null ? Long.MAX_VALUE : route.loss();
            }));
            long used = 0L;
            for (Sink sink : ordered) {
                if (used >= maxAmps) {
                    break;
                }
                if (sink.endpoint() == source.endpoint()) {
                    continue;
                }
                Route route = routes.get(sink.cablePos());
                if (route == null || !this.pathExists(route)) {
                    continue;
                }
                long pathVoltage = voltage - route.loss();
                if (pathVoltage <= 0L) {
                    continue;
                }
                long cableRating = this.checkCableRating(route, voltage);
                if (cableRating <= 0L) {
                    continue;
                }
                pathVoltage = Math.min(pathVoltage, cableRating);
                long affordable = Math.min(maxAmps - used, source.availableAmps());
                long want = Math.min(affordable, sink.endpoint().inputAmperage());
                if (want <= 0L) {
                    continue;
                }
                long accepted = sink.endpoint().acceptFe(pathVoltage, want);
                if (accepted <= 0L) {
                    continue;
                }
                long extracted = source.extract(accepted);
                if (extracted <= 0L) {
                    break;
                }
                used += accepted;
            }
        }

        /**
         * 路径上任一根线缆耐压不够就升温；到熔点就烧掉，这条路作废。
         *
         * @return 这条路上允许的包电压；{@code 0} 表示路已断
         */
        private long checkCableRating(Route route, long voltage) {
            long rating = Long.MAX_VALUE;
            boolean any = false;
            for (BlockPos pos : route.path()) {
                Cable cable = this.byPos.get(pos);
                if (cable == null) {
                    return 0L;
                }
                any = true;
                long cableVoltage = cable.definition().tier().voltage();
                if (voltage > cableVoltage) {
                    this.applyHeat(cable, voltage);
                    if (cable.access().meknh_core$temperature() >= MELT_TEMPERATURE) {
                        this.burn(cable);
                        return 0L;
                    }
                    rating = Math.min(rating, cableVoltage);
                }
            }
            return any ? rating : 0L;
        }

        private boolean pathExists(Route route) {
            for (BlockPos pos : route.path()) {
                if (!this.byPos.containsKey(pos)) {
                    return false;
                }
            }
            return true;
        }

        /**
         * 格雷的过压升温公式：每差一级加 {@code ln(diff) * 45 + 36.5} K。
         */
        private void applyHeat(Cable cable, long voltage) {
            int heat = overvoltageHeat(voltage, cable.definition().tier().voltage());
            if (heat <= 0) {
                return;
            }
            cable.access().meknh_core$setTemperature(cable.access().meknh_core$temperature() + heat);
        }

        private void burn(Cable cable) {
            this.level.setBlockAndUpdate(cable.pos(), Blocks.FIRE.defaultBlockState());
            this.byPos.remove(cable.pos());
        }

        private void cool() {
            for (Cable cable : this.cables) {
                if (!this.byPos.containsKey(cable.pos())) {
                    continue;
                }
                int temperature = cable.access().meknh_core$temperature();
                if (temperature <= DEFAULT_TEMPERATURE) {
                    continue;
                }
                if (temperature >= MELT_TEMPERATURE) {
                    this.burn(cable);
                    continue;
                }
                int cooled = temperature
                        - (int) Math.max(1.0D, Math.pow(temperature - DEFAULT_TEMPERATURE, 0.35D));
                cable.access().meknh_core$setTemperature(Math.max(DEFAULT_TEMPERATURE, cooled));
            }
        }

        /**
         * 从源所在的电缆出发，按「进入每根电缆付它的线损」找最省路径。
         */
        private Map<BlockPos, Route> routes(BlockPos start) {
            Cable startCable = this.byPos.get(start);
            if (startCable == null) {
                return Map.of();
            }
            Map<BlockPos, Long> best = new HashMap<>();
            Map<BlockPos, BlockPos> parent = new HashMap<>();
            PriorityQueue<Entry> queue = new PriorityQueue<>(Comparator.comparingLong(Entry::loss));
            long startLoss = startCable.definition().lossPerBlock();
            best.put(start, startLoss);
            queue.add(new Entry(start, startLoss));
            while (!queue.isEmpty()) {
                Entry entry = queue.poll();
                if (entry.loss() > best.getOrDefault(entry.pos(), Long.MAX_VALUE)) {
                    continue;
                }
                for (Direction side : Direction.values()) {
                    BlockPos next = entry.pos().relative(side);
                    Cable cable = this.byPos.get(next);
                    if (cable == null) {
                        continue;
                    }
                    long loss = entry.loss() + cable.definition().lossPerBlock();
                    if (loss >= best.getOrDefault(next, Long.MAX_VALUE)) {
                        continue;
                    }
                    best.put(next, loss);
                    parent.put(next, entry.pos());
                    queue.add(new Entry(next, loss));
                }
            }
            Map<BlockPos, Route> result = new HashMap<>(best.size());
            for (Map.Entry<BlockPos, Long> entry : best.entrySet()) {
                List<BlockPos> path = new ArrayList<>();
                BlockPos current = entry.getKey();
                while (current != null) {
                    path.add(current);
                    current = parent.get(current);
                }
                Collections.reverse(path);
                result.put(entry.getKey(), new Route(entry.getValue(), path));
            }
            return result;
        }
    }
}
