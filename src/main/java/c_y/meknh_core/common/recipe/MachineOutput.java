package c_y.meknh_core.common.recipe;

import c_y.meknh_core.api.recipe.MachineProduct;
import c_y.meknh_core.api.recipe.MachineRecipe;
import mekanism.api.chemical.ChemicalStack;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.fluids.FluidStack;

/**
 * 机器配方的产物入口，也是概率产出的运算层。方块实体实现本接口，把产物写进输出槽/输出罐。
 *
 * <p>所有插入方法都带 {@code simulate} 参数，机器在开始处理前会先模拟一次，
 * 确认输出空间足够，避免产物卡在进度条上。产物本身（{@link MachineProduct}）只描述字段。</p>
 */
public interface MachineOutput {

    /**
     * 尝试插入物品，返回实际插入数量。
     */
    int insertItem(ItemStack stack, boolean simulate);

    /**
     * 尝试插入流体，返回实际插入量（mB）。
     */
    long insertFluid(FluidStack stack, boolean simulate);

    /**
     * 尝试插入化学品，返回实际插入量（mB）。
     */
    long insertChemical(ChemicalStack stack, boolean simulate);

    /**
     * 模拟插入一份产物（{@code multiplier} 份并行），确认必定的产物放得下。
     *
     * <p>概率产物永远返回 {@code true}：抽不中就不产出，不该卡住机器。</p>
     */
    default boolean canAccept(MachineProduct product, int multiplier) {
        if (product.chance() < 1.0D || multiplier <= 0) {
            return true;
        }
        return switch (product) {
            case MachineProduct.ItemProduct item -> {
                ItemStack stack = item.stack(item.count() * multiplier);
                yield !stack.isEmpty() && this.insertItem(stack, true) >= stack.getCount();
            }
            case MachineProduct.FluidProduct fluid -> {
                FluidStack stack = fluid.stack(fluid.amount() * multiplier);
                yield !stack.isEmpty() && this.insertFluid(stack, true) >= stack.getAmount();
            }
            case MachineProduct.GasProduct gas -> {
                ChemicalStack stack = gas.stack(gas.amount() * multiplier);
                yield !stack.isEmpty() && this.insertChemical(stack, true) >= stack.getAmount();
            }
            case MachineProduct.TagProduct tag -> throw unexpanded(tag);
        };
    }

    /**
     * 确认输出空间足够放下整条配方的必定产出。
     */
    default boolean canAccept(MachineRecipe recipe, int multiplier) {
        for (MachineProduct product : recipe.outputs()) {
            if (!this.canAccept(product, multiplier)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 产出整条配方的产物（含概率判定）。
     */
    default void produce(MachineRecipe recipe, RandomSource random, int multiplier) {
        for (MachineProduct product : recipe.outputs()) {
            this.produce(product, random, multiplier);
        }
    }

    /**
     * 产出单条产物：必定产出的一次插入全部并行份数，概率产物逐份独立判定。
     */
    default void produce(MachineProduct product, RandomSource random, int multiplier) {
        if (multiplier <= 0) {
            return;
        }
        boolean guaranteed = product.chance() >= 1.0D;
        int rolls = guaranteed ? 1 : multiplier;
        for (int roll = 0; roll < rolls; roll++) {
            if (!guaranteed && random.nextDouble() >= product.chance()) {
                continue;
            }
            int amount = guaranteed ? multiplier : 1;
            switch (product) {
                case MachineProduct.ItemProduct item -> {
                    ItemStack stack = item.stack(item.count() * amount);
                    if (!stack.isEmpty()) {
                        this.insertItem(stack, false);
                    }
                }
                case MachineProduct.FluidProduct fluid -> {
                    FluidStack stack = fluid.stack(fluid.amount() * amount);
                    if (!stack.isEmpty()) {
                        this.insertFluid(stack, false);
                    }
                }
                case MachineProduct.GasProduct gas -> {
                    ChemicalStack stack = gas.stack(gas.amount() * amount);
                    if (!stack.isEmpty()) {
                        this.insertChemical(stack, false);
                    }
                }
                case MachineProduct.TagProduct tag -> throw unexpanded(tag);
            }
        }
    }

    /**
     * 标签产物只能出现在 {@code "auto": true} 的模板里，运行时应当已经被展开成具体物品。
     */
    private static IllegalStateException unexpanded(MachineProduct.TagProduct tag) {
        return new IllegalStateException("Tag product #" + tag.tag()
                + " reached a running machine; it is only valid in an \"auto\": true recipe template");
    }
}
