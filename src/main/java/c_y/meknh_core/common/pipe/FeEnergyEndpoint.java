package c_y.meknh_core.common.pipe;

import net.minecraft.core.Direction;

/**
 * GT 式能量端点：一个方块能按「电压 × 安培」接收或输出能量包。
 *
 * <p>{@code 1 安} 就是 {@link #inputVoltage()}（或 {@link #outputVoltage()}）那么多 FE，
 * 一 tick 最多 {@link #inputAmperage()} / {@link #outputAmperage()} 安。电缆只负责把包送到，
 * 不存能量；端点自己决定收几安、发几安。</p>
 *
 * <p>和格雷的 {@code IEnergyContainer} 对应关系：</p>
 * <ul>
 *     <li>{@code getInputVoltage()/getInputAmperage()} → {@link #inputVoltage()}/{@link #inputAmperage()}；</li>
 *     <li>{@code getOutputVoltage()/getOutputAmperage()} → {@link #outputVoltage()}/{@link #outputAmperage()}；</li>
 *     <li>{@code acceptEnergyFromNetwork()} → {@link #acceptFe(long, long)}；</li>
 *     <li>{@code getEnergyStored()/getEnergyCapacity()} → {@link #storedFe()}/{@link #capacityFe()}。</li>
 * </ul>
 */
public interface FeEnergyEndpoint {

    /**
     * 可接收的包电压（V）；高于这个值的包会让方块爆炸。
     */
    long inputVoltage();

    /**
     * 每 tick 最多接收几安；0 表示不接收。
     */
    long inputAmperage();

    /**
     * 输出包电压（V）；0 表示不输出。
     */
    long outputVoltage();

    /**
     * 每 tick 最多输出几安；0 表示不输出。
     */
    long outputAmperage();

    /**
     * 内部缓存的 FE。
     */
    long storedFe();

    /**
     * 内部缓存上限（FE）。
     */
    long capacityFe();

    /**
     * 接收一个能量包，返回实际用掉的安培数。
     *
     * @param packetVoltage 到达时的包电压（已经扣过线损）
     * @param amperage      最多几安
     */
    long acceptFe(long packetVoltage, long amperage);

    /**
     * 从内部缓存里取出能量包，返回实际取出的安培数。
     *
     * @param packetVoltage 输出包电压
     * @param amperage      最多几安
     */
    long extractFe(long packetVoltage, long amperage);

    /**
     * 贴在电缆上的这个面能不能收包。
     */
    boolean acceptsFeFrom(Direction face);

    /**
     * 贴在电缆上的这个面能不能发包。
     */
    boolean outputsFeTo(Direction face);

    /**
     * 收到超过额定电压的包时爆炸。
     */
    void overvoltageExplode();
}
