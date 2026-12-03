package c_y.meknh_core.mixin.ctm;

import c_y.meknh_core.client.ctm.CurrentCtmTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import team.chisel.ctm.client.texture.render.TextureCTM;

/**
 * 老式 CTM（{@code type: "ctm"}）在 {@code TextureContextCTM} 构造里就把 6 个方向的连接算完，
 * 所以在构造期间把当前贴图压栈，{@code ConnectionCheck} 的比较器就能按贴图区分面的用途。
 *
 * <p>注意：构造函数的 {@code HEAD} 位于 {@code super()} 之前，这种注入的处理方法<b>必须是 static</b>，
 * 否则 Mixin 会以 {@code InvalidInjectionException: handler before super() invocation must be static}
 * 直接让启动失败。</p>
 */
@Pseudo
@Mixin(targets = "team.chisel.ctm.client.texture.ctx.TextureContextCTM", remap = false)
public abstract class TextureContextCTMMixin {

    @Inject(method = "<init>", at = @At("HEAD"), remap = false, require = 0)
    private static void meknh_core$pushTexture(BlockState state, BlockAndTintGetter world, BlockPos pos,
                                               TextureCTM<?> texture, CallbackInfo callback) {
        CurrentCtmTexture.push(texture);
    }

    @Inject(method = "<init>", at = @At("RETURN"), remap = false, require = 0)
    private void meknh_core$popTexture(BlockState state, BlockAndTintGetter world, BlockPos pos,
                                       TextureCTM<?> texture, CallbackInfo callback) {
        CurrentCtmTexture.pop();
    }
}
