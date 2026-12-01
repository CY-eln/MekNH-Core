package c_y.meknh_core.common.recipe;

import c_y.meknh_core.api.recipe.MachineRecipe;
import org.jetbrains.annotations.Nullable;

/**
 * 配方数值运算：把「配方写了就用配方、没写就用机器/结构默认值」这条规则收在一处，
 * 机器与多方块共用，避免两边各写一份而逐渐走样。
 *
 * <p>这里只管单份配方的时长与电流；超频、并行、蒸汽换算等由调用方（机器/多方块）决定。</p>
 */
public final class RecipeStats {

    private RecipeStats() {
    }

    /**
     * 实际处理时长（tick）。
     *
     * @param recipe         当前配方，{@code null} 时取默认值
     * @param defaultDuration 机器/结构 JSON 的 {@code time}
     */
    public static int duration(@Nullable MachineRecipe recipe, int defaultDuration) {
        return recipe == null || recipe.time() < 0 ? defaultDuration : recipe.time();
    }

    /**
     * 实际电流（A/t）。
     *
     * @param recipe      当前配方，{@code null} 时取默认值
     * @param defaultPower 机器/结构 JSON 的 {@code energy}
     */
    public static double power(@Nullable MachineRecipe recipe, double defaultPower) {
        return recipe == null || recipe.energy() < 0.0D ? defaultPower : recipe.energy();
    }
}
