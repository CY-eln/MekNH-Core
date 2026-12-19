package c_y.meknh_core.mixin.recipe;

import c_y.meknh_core.common.recipe.AutoCompression;
import c_y.meknh_core.common.recipe.MachineRecipeLookup;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * 配方表重建时接管手搓的压缩/解压配方：命中规则的候选在确认机器配方后从配方表移除。
 *
 * <p>配置的 {@code keep_manual: true} 可以退回“只追加机器配方、保留手搓”。
 * 服务端加载 / {@code /reload} 会走 {@link RecipeManager#replaceRecipes}；配置条目本身
 * 会在服务端处理时被消费掉，不会随配方同步发给客户端，因此客户端的配方表与处理结果一致。</p>
 */
@Mixin(RecipeManager.class)
public abstract class RecipeManagerMixin {

    @ModifyVariable(method = "replaceRecipes", at = @At("HEAD"), argsOnly = true)
    private static Iterable<RecipeHolder<?>> meknh_core$autoCompression(Iterable<RecipeHolder<?>> recipes) {
        // 配方表每次被替换（开服、/reload、客户端同步）都通知空闲机器下一 tick 重扫一次。
        MachineRecipeLookup.onRecipeReload();
        return AutoCompression.process(recipes);
    }
}
