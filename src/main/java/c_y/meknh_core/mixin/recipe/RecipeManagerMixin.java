package c_y.meknh_core.mixin.recipe;

import c_y.meknh_core.common.recipe.AutoCompression;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * 配方表重建时顺带把「9 合一手搓压缩」换成机器配方：移除手搓条目并补上压缩机配方。
 *
 * <p>服务端加载 / {@code /reload}、客户端收到配方时都会走 {@link RecipeManager#replaceRecipes}，
 * 因此两边的配方表保持一致。</p>
 */
@Mixin(RecipeManager.class)
public abstract class RecipeManagerMixin {

    @ModifyVariable(method = "replaceRecipes", at = @At("HEAD"), argsOnly = true)
    private static Iterable<RecipeHolder<?>> meknh_core$autoCompression(Iterable<RecipeHolder<?>> recipes) {
        return AutoCompression.process(recipes);
    }
}
