package c_y.meknh_core.api.multiblock;

import c_y.meknh_core.common.data.voltage.VoltageTier;
import org.jetbrains.annotations.Nullable;

/**
 * 多方块能源仓的额定功率汇总。
 *
 * <p>每个能源仓只能提供自身电压 × 自身安培数的功率；多个仓室的额定功率相加。
 * 用于配方门槛与超频的等效电压仍由同等级能源仓两两合成高一级得到
 * （例如两个 LV 仓等效为 MV），但合成得到的高一级不会凭空变出更多额定功率：
 * 两个 LV 仓合计仍是 2 × 2A × LV，而不是一个 MV 仓的 2A × MV。</p>
 *
 * <p>这里的额定功率是每 tick 的瞬时预算；控制器用它比较已经包含既有超频倍率的需求功率，
 * 不是储能容量，也不能用储能缓存跨过一个不足的 tick。</p>
 */
public final class EnergyBudget {

    private EnergyBudget() {
    }

    /**
     * 一个能源仓的额定参数。
     */
    public record Hatch(VoltageTier voltage, int amperage) {

        public Hatch {
            if (voltage == null) {
                throw new IllegalArgumentException("Energy hatch requires a voltage tier");
            }
            if (amperage <= 0) {
                throw new IllegalArgumentException("Energy hatch amperage must be positive");
            }
        }

        public long ratedPower() {
            return EnergyBudget.ratedPower(this.voltage, this.amperage);
        }
    }

    /**
     * 一组能源仓的汇总结果。
     *
     * @param effectiveVoltage 同等级仓室按升压规则合并后的等效电压；没有能源仓时为 {@code null}
     * @param ratedPower       所有仓室额定功率之和（FE/t）
     */
    public record Summary(@Nullable VoltageTier effectiveVoltage, long ratedPower) {

        public boolean hasEnergyHatch() {
            return this.effectiveVoltage != null;
        }

        public boolean canSupply(long requiredPower) {
            return requiredPower >= 0L && this.effectiveVoltage != null && requiredPower <= this.ratedPower;
        }
    }

    /**
     * 单个能源仓的额定功率：电压 × 安培数。
     */
    public static long ratedPower(VoltageTier voltage, int amperage) {
        if (voltage == null) {
            throw new IllegalArgumentException("Energy hatch requires a voltage tier");
        }
        int amps = Math.max(1, amperage);
        return voltage.voltage() * (long) amps;
    }

    /**
     * 本 tick 额定功率还剩多少安培可用。
     *
     * <p>能量包电压可能因线路损耗低于仓室电压，所以按实际包电压折算可用安培；
     * 这样多个来源在同一 tick 依次送入同一个能源仓时，累计功率也不会超过额定值。</p>
     */
    public static long availableAmps(long ratedPower, long alreadyUsedPower,
                                     long packetVoltage, long requestedAmps) {
        if (packetVoltage <= 0L || requestedAmps <= 0L || alreadyUsedPower >= ratedPower) {
            return 0L;
        }
        long remainingPower = Math.max(0L, ratedPower - alreadyUsedPower);
        return Math.min(requestedAmps, remainingPower / packetVoltage);
    }

    /**
     * 汇总能源仓：总额定功率按实际仓室相加，等效电压按“两个同级合成高一级”计算。
     */
    public static Summary summarize(Iterable<Hatch> hatches) {
        int[] counts = new int[VoltageTier.values().length];
        long total = 0L;
        for (Hatch hatch : hatches) {
            if (hatch == null) {
                continue;
            }
            counts[hatch.voltage().level()]++;
            long power = hatch.ratedPower();
            total = Long.MAX_VALUE - total < power ? Long.MAX_VALUE : total + power;
        }
        // 两个同级合成一个高一级：4 个同级自然升两级。
        for (int level = 0; level < counts.length - 1; level++) {
            int pairs = counts[level] / 2;
            if (pairs > 0) {
                counts[level] -= pairs * 2;
                counts[level + 1] += pairs;
            }
        }
        VoltageTier effectiveVoltage = null;
        for (int level = counts.length - 1; level >= 0; level--) {
            if (counts[level] > 0) {
                effectiveVoltage = VoltageTier.values()[level];
                break;
            }
        }
        return new Summary(effectiveVoltage, total);
    }

}
