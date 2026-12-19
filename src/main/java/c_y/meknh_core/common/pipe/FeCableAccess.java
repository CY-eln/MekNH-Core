package c_y.meknh_core.common.pipe;

/**
 * 通过 Mixin 实现在 Mek 通用线缆方块实体上，暴露我们的电缆定义与温度。
 *
 * <p>电缆不存能量：容量只由 {@link FePipeDefinition} 描述（耐压、额定安培、每格线损），
 * 能量包在 {@link FeEnergyNet} 里一 tick 内从源送到汇。</p>
 */
public interface FeCableAccess {

    /**
     * 对应电缆 JSON 的定义；不是本模组电缆时返回 {@code null}。
     */
    FePipeDefinition meknh_core$feDefinition();

    /**
     * 电缆温度（K），过压会升温，达到熔点会烧毁。
     */
    int meknh_core$temperature();

    void meknh_core$setTemperature(int temperature);

    /**
     * 外来 FE / Mek 严格能量的入口缓存（FE），最多一包。
     *
     * <p>电缆本身不参与传输，这个缓存只用来接住「别人往电缆里推」的能量，
     * 下次结算时按电缆等级折算成安培发出去。</p>
     */
    long meknh_core$inbox();

    void meknh_core$setInbox(long fe);
}
