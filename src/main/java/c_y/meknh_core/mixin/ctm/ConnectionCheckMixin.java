package c_y.meknh_core.mixin.ctm;

import c_y.meknh_core.api.multiblock.MultiblockCasings;
import c_y.meknh_core.api.multiblock.MultiblockPartBlock;
import c_y.meknh_core.client.ctm.CurrentCtmTexture;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import team.chisel.ctm.api.texture.ICTMTexture;
import team.chisel.ctm.client.model.AbstractCTMBakedModel;

/**
 * 连接纹理的判定规则：<b>用同一张 CTM 贴图的两个面就连</b>。
 *
 * <p>CTM 默认只连「同一个方块」，格雷那种「控制器/仓室直接用外壳贴图」的场景就接不上。这里改成按
 * 贴图身份判断，而且不需要任何方块名单：</p>
 *
 * <ul>
 *   <li>当前正在算的是贴图 X（{@link CurrentCtmTexture} 记录）；</li>
 *   <li>邻居方块的模型里也用了 X —— 那么这两面就是同一张贴图，连。</li>
 * </ul>
 *
 * <p>这样自然满足需求，而且自动带上「按面」的精度：燃烧室的顶/底面用外壳贴图，会和外壳方块、
 * 多方块控制器连；正面用炉窗贴图，邻居外壳的模型里没有这张贴图，就不会连。以后新加方块只要模型
 * 里引用了同一张贴图，不用改任何代码。</p>
 *
 * <p>目标类是第三方模组，方法名/描述符按原样匹配（{@code remap = false}）。标了 {@link Pseudo}：
 * 没装 CTM 时 Mixin 会静默跳过，不会因为「找不到目标类」而启动失败。</p>
 */
@Pseudo
@Mixin(targets = "team.chisel.ctm.client.newctm.ConnectionCheck", remap = false)
public abstract class ConnectionCheckMixin {

    /** 方块 → 它模型里用到的所有 CTM 贴图（空表示取不到，不缓存，模型就绪后再试）。 */
    private static final Map<Block, Set<ResourceLocation>> MEKNH_CORE$TEXTURES = new ConcurrentHashMap<>();

    /** 临时诊断：每种「方块 → 邻居」组合只打一行。 */
    private static final Set<String> MEKNH_CORE$LOGGED = ConcurrentHashMap.newKeySet();

    @Inject(method = "stateComparator", at = @At("HEAD"), cancellable = true, remap = false)
    private void meknh_core$connectSameTexture(BlockState state, BlockState neighbour, Direction direction,
                                               CallbackInfoReturnable<Boolean> callback) {
        Set<ResourceLocation> current = meknh_core$currentTextures();
        Boolean decision = null;
        if (!current.isEmpty()) {
            for (ResourceLocation id : meknh_core$texturesOf(neighbour)) {
                if (current.contains(id)) {
                    decision = Boolean.TRUE;
                    break;
                }
            }
        }
        meknh_core$debug(state, neighbour, direction, current, decision);
        if (decision != null) {
            callback.setReturnValue(decision);
        }
    }

    /** 当前这次连接计算对应的贴图（CTM 在构造上下文 / 变换面片时压进来的）。 */
    private static Set<ResourceLocation> meknh_core$currentTextures() {
        Object current = CurrentCtmTexture.get();
        if (current instanceof ICTMTexture<?> texture) {
            return Set.copyOf(texture.getTextures());
        }
        return Set.of();
    }

    /** 方块模型里用到的 CTM 贴图集合。 */
    private static Set<ResourceLocation> meknh_core$texturesOf(BlockState state) {
        Block block = meknh_core$casingBlockOf(state);
        Set<ResourceLocation> cached = MEKNH_CORE$TEXTURES.get(block);
        if (cached != null) {
            return cached;
        }
        Set<ResourceLocation> ids = new LinkedHashSet<>();
        try {
            BakedModel model = Minecraft.getInstance().getBlockRenderer().getBlockModel(block.defaultBlockState());
            if (model instanceof AbstractCTMBakedModel ctm) {
                for (ICTMTexture<?> texture : ctm.getModel().getCTMTextures()) {
                    ids.addAll(texture.getTextures());
                }
            }
        } catch (RuntimeException ignored) {
            // 模型还没烘焙好：不缓存空结果，下次再查。
        }
        if (ids.isEmpty()) {
            return ids;
        }
        Set<ResourceLocation> result = Set.copyOf(ids);
        MEKNH_CORE$TEXTURES.put(block, result);
        return result;
    }

    /** 成型仓室按它替换掉的外壳方块算。 */
    private static Block meknh_core$casingBlockOf(BlockState state) {
        Block block = state.getBlock();
        if (block instanceof MultiblockPartBlock
                && state.hasProperty(MultiblockPartBlock.FORMED)
                && state.getValue(MultiblockPartBlock.FORMED)) {
            int casing = state.getValue(MultiblockPartBlock.CASING);
            var casings = MultiblockCasings.all();
            if (casing >= 1 && casing <= casings.size()) {
                Block casingBlock = BuiltInRegistries.BLOCK.get(casings.get(casing - 1).block());
                if (casingBlock != Blocks.AIR) {
                    return casingBlock;
                }
            }
        }
        return block;
    }

    /** 临时诊断：每种「方块 → 邻居」组合只打一行，用来确认到底用的是哪张贴图。 */
    private static void meknh_core$debug(BlockState state, BlockState neighbour, Direction direction,
                                         Set<ResourceLocation> current, Boolean decision) {
        String key = state.getBlock() + "->" + neighbour.getBlock();
        if (!MEKNH_CORE$LOGGED.add(key) || MEKNH_CORE$LOGGED.size() > 40) {
            return;
        }
        c_y.meknh_core.MekNHCore.LOGGER.info(
                "[ctm] {} -> {} dir={} current={} neighbourTextures={} decision={}",
                BuiltInRegistries.BLOCK.getKey(state.getBlock()),
                BuiltInRegistries.BLOCK.getKey(neighbour.getBlock()),
                direction,
                current,
                meknh_core$texturesOf(neighbour),
                decision);
    }
}
