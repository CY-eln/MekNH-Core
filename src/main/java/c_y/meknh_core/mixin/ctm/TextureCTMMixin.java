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
 * 老式 CTM 的 {@code transformQuad}：上下文构造之外如果还有晚算的连接，这里把当前贴图压栈兜住。
 */
@Pseudo
@Mixin(targets = "team.chisel.ctm.client.texture.render.TextureCTM", remap = false)
public abstract class TextureCTMMixin {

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
