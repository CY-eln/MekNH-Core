package c_y.meknh_core.mixin.ctm;

import c_y.meknh_core.api.multiblock.MultiblockCasings;
import c_y.meknh_core.api.multiblock.MultiblockPartBlock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 让「贴图相同」的不同方块之间也能连接纹理（格雷的做法）。
 *
 * <p>格雷的多方块控制器/仓室并不使用自己的外壳：它们直接按「外观方块」的模型烘面片，
 * 再由 LDLib 的 {@code CustomBakedModel.reBakeCustomQuads(...)} 在渲染时按<b>贴图</b>重算连接。
 * 也就是说，判断「要不要连」看的是贴图，不是方块身份。</p>
 *
 * <p>Chisel 的 CTM 默认只连接同一个方块（{@code BlockState} 实例相等），所以这里把默认比较器换成
 * 「两个方块的粒子贴图相同就相连」。成型后的仓室按 {@link MultiblockCasings} 解析成它替换掉的那个
 * 外壳方块，再取该方块的贴图比较——与它隔壁的外壳方块自然一致。</p>
 *
 * <p>目标类是第三方模组，方法名/描述符按原样匹配（{@code remap = false}）。标了 {@link Pseudo}：
 * 没装 CTM 时 Mixin 会静默跳过，不会因为「找不到目标类」而启动失败。</p>
 */
@Pseudo
@Mixin(targets = "team.chisel.ctm.client.newctm.ConnectionCheck", remap = false)
public abstract class ConnectionCheckMixin {

    /**
     * 方块 → 粒子贴图名（{@code ""} 表示取不到，缓存下来避免反复查询）。
     */
    private static final Map<Block, String> MEKNH_CORE$TEXTURES = new ConcurrentHashMap<>();

    @Inject(method = "stateComparator", at = @At("HEAD"), cancellable = true, remap = false)
    private void meknh_core$connectSameTexture(BlockState state, BlockState neighbour, Direction direction,
                                               CallbackInfoReturnable<Boolean> callback) {
        String self = meknh_core$textureOf(state);
        if (self == null) {
            return;
        }
        if (self.equals(meknh_core$textureOf(neighbour))) {
            callback.setReturnValue(Boolean.TRUE);
        }
    }

    @Nullable
    private static String meknh_core$textureOf(BlockState state) {
        // 成型仓室：用「它替换掉的那个外壳方块」的贴图做身份。
        Block block = state.getBlock();
        if (block instanceof MultiblockPartBlock
                && state.hasProperty(MultiblockPartBlock.FORMED)
                && state.getValue(MultiblockPartBlock.FORMED)) {
            int casing = state.getValue(MultiblockPartBlock.CASING);
            var casings = MultiblockCasings.all();
            if (casing >= 1 && casing <= casings.size()) {
                Block casingBlock = BuiltInRegistries.BLOCK.get(casings.get(casing - 1).block());
                if (casingBlock != Blocks.AIR) {
                    block = casingBlock;
                }
            }
        }
        return meknh_core$blockTexture(block);
    }

    @Nullable
    private static String meknh_core$blockTexture(Block block) {
        String cached = MEKNH_CORE$TEXTURES.get(block);
        if (cached != null) {
            return cached.isEmpty() ? null : cached;
        }
        String name = "";
        try {
            BlockRenderDispatcher dispatcher = Minecraft.getInstance().getBlockRenderer();
            BakedModel model = dispatcher.getBlockModel(block.defaultBlockState());
            TextureAtlasSprite sprite = model.getParticleIcon(ModelData.EMPTY);
            if (sprite != null) {
                ResourceLocation location = sprite.contents().name();
                if (location != null && !"minecraft:missingno".equals(location.toString())) {
                    name = location.toString();
                }
            }
        } catch (RuntimeException ignored) {
            // 模型还没加载好之类的边角情况：当作「取不到」，不影响其它方块。
        }
        MEKNH_CORE$TEXTURES.put(block, name);
        return name.isEmpty() ? null : name;
    }
}
