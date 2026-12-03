package c_y.meknh_core.mixin.ctm;

import c_y.meknh_core.client.ctm.CurrentCtmTexture;
import java.util.List;
import net.minecraft.client.renderer.block.model.BakedQuad;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import team.chisel.ctm.api.texture.ITextureContext;

/**
 * 新式 CTM 的连接是懒算的：{@code TextureContextCustomCTM#getCTM(dir)} 直到
 * {@code transformQuad} 里才真正查询邻居，所以在这一段把当前贴图压栈。
 */
@Pseudo
@Mixin(targets = "team.chisel.ctm.client.newctm.TextureCustomCTM", remap = false)
public abstract class TextureCustomCTMMixin {

    @Inject(method = "transformQuad", at = @At("HEAD"), remap = false, require = 0)
    private void meknh_core$pushTexture(BakedQuad quad, ITextureContext context, int tint,
                                        CallbackInfoReturnable<List<BakedQuad>> callback) {
        CurrentCtmTexture.push(this);
    }

    @Inject(method = "transformQuad", at = @At("RETURN"), remap = false, require = 0)
    private void meknh_core$popTexture(BakedQuad quad, ITextureContext context, int tint,
                                       CallbackInfoReturnable<List<BakedQuad>> callback) {
        CurrentCtmTexture.pop();
    }
}
