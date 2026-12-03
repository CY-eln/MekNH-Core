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
import team.chisel.ctm.api.texture.ICTMTexture;
import team.chisel.ctm.client.newctm.ICTMLogic;
import team.chisel.ctm.client.newctm.TextureContextCustomCTM;

/**
 * 新式 CTM（{@code ctm:optifine_full} 等）的上下文构造；连接是懒算的，这里压栈作为兜底，
 * 真正的路径由 {@link TextureCustomCTMMixin} 的 {@code transformQuad} 覆盖。
 *
 * <p>构造函数 {@code HEAD} 位于 {@code super()} 之前，处理方法必须是 static。</p>
 */
@Pseudo
@Mixin(targets = "team.chisel.ctm.client.newctm.TextureContextCustomCTM", remap = false)
public abstract class TextureContextCustomCTMMixin {

    @Inject(method = "<init>", at = @At("HEAD"), remap = false, require = 0)
    private static void meknh_core$pushTexture(BlockState state, BlockAndTintGetter world, BlockPos pos,
                                               ICTMTexture<?> texture, ICTMLogic logic, CallbackInfo callback) {
        CurrentCtmTexture.push(texture);
    }

    @Inject(method = "<init>", at = @At("RETURN"), remap = false, require = 0)
    private void meknh_core$popTexture(BlockState state, BlockAndTintGetter world, BlockPos pos,
                                       ICTMTexture<?> texture, ICTMLogic logic, CallbackInfo callback) {
        CurrentCtmTexture.pop();
    }
}
