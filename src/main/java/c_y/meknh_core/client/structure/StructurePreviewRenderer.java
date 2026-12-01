package c_y.meknh_core.client.structure;

import com.lowdragmc.lowdraglib2.utils.data.BlockInfo;
import com.lowdragmc.lowdraglib2.utils.virtuallevel.TrackedDummyWorld;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import javax.annotation.Nullable;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.RenderTypeHelper;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.lwjgl.opengl.GL11;

/**
 * JEI 缩略图里的结构渲染。
 *
 * <p>关键点：必须让方块模型拿到「带世界和坐标的 {@link ModelData}」，否则 CTM 之类
 * 需要查邻居的模型只能按孤立方块出图。</p>
 *
 * <p>旧实现走的是 {@code BlockRenderDispatcher#renderSingleBlock(...)} 的 5 参重载，它等价于
 * {@code renderSingleBlock(..., ModelData.EMPTY, null)}：CTM 的 {@code CTM_CONTEXT} 为 null，
 * {@code TextureCTM#transformQuad} 直接返回未切割的孤立方块贴图，所以 JEI 外层预览没有连接纹理，
 * 而进入内层（LDLib {@code WorldSceneRenderer}，会先 {@code model.getModelData(world, pos, ...)}）
 * 又是正常的。这里对齐 LDLib / 世界内预览的做法：用一个不落地的 {@link TrackedDummyWorld}
 * 承载整座结构，逐格取模型数据后走 {@code ModelBlockRenderer#tesselateBlock}。</p>
 */
public final class StructurePreviewRenderer {

    /** 假世界与逐格模型数据：结构不变，JEI 每帧重画也不必重复计算连接信息。 */
    private static final Map<StructurePreview, Scene> SCENES = new WeakHashMap<>();
    /** 预览缩略图固定全亮：假世界没有光照数据，靠这个避免整体发黑。 */
    private static final int FULL_BRIGHT = 0xF000F0;

    private StructurePreviewRenderer() {}

    public static void render(GuiGraphics graphics, StructurePreview preview, StructureViewState view,
                             int x, int y, int width, int height) {
        render(graphics, preview, view, x, y, width, height, null);
    }

    public static void render(GuiGraphics graphics, StructurePreview preview, StructureViewState view,
                              int x, int y, int width, int height,
                              @Nullable StructurePreviewPicking.Selection selection) {
        graphics.flush();
        boolean depth = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
        boolean blend = GL11.glIsEnabled(GL11.GL_BLEND);
        boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        var pose = graphics.pose();
        // MC 1.21.1 scissor coordinates do not follow the pose (JEI translates it).
        var viewport = StructureViewportBounds.transform(pose.last().pose(), x, y, width, height);
        graphics.enableScissor(viewport.left(), viewport.top(), viewport.right(), viewport.bottom());
        pose.pushPose();
        try (ByteBufferBuilder memory = new ByteBufferBuilder(262144)) {
            RenderSystem.enableDepthTest();
            Lighting.setupFor3DItems();
            var cells = preview.structure().cells();
            int minX = cells.stream().mapToInt(c -> c.dx()).min().orElse(0);
            int maxX = cells.stream().mapToInt(c -> c.dx()).max().orElse(0);
            int minY = cells.stream().mapToInt(c -> c.dy()).min().orElse(0);
            int maxY = cells.stream().mapToInt(c -> c.dy()).max().orElse(0);
            int minZ = cells.stream().mapToInt(c -> c.dz()).min().orElse(0);
            int maxZ = cells.stream().mapToInt(c -> c.dz()).max().orElse(0);
            float extent = Math.max(maxX-minX+1, Math.max(maxY-minY+1, maxZ-minZ+1));
            float scale = Math.min(width, height) * 0.55F / extent * view.zoom();
            pose.translate(x + width / 2F, y + height / 2F, 180);
            pose.mulPose(StructurePreviewTransform.apply(new org.joml.Matrix4f(), scale, view.pitch(), view.yaw()));
            pose.translate(-(minX+maxX+1)/2F, -(minY+maxY+1)/2F, -(minZ+maxZ+1)/2F);
            var buffer = MultiBufferSource.immediate(memory);
            var dispatcher = Minecraft.getInstance().getBlockRenderer();
            var scene = scene(preview);
            var random = RandomSource.create();
            var states = new HashMap<c_y.meknh_core.api.multiblock.MultiblockMatcher, BlockState>();
            for (var cell : cells) {
                if (view.layer() >= 0 && cell.dy() - minY != view.layer()) continue;
                var state = states.computeIfAbsent(cell.matcher(), preview::state);
                if (state.isAir()) continue;
                var pos = new BlockPos(cell.dx(), cell.dy(), cell.dz());
                // Match structure coordinates, never BlockState: repeated materials are distinct cells.
                boolean selected = selection != null && selection.x() == cell.dx()
                        && selection.y() == cell.dy() && selection.z() == cell.dz();
                int overlay = selected ? OverlayTexture.pack(0.30F, false) : OverlayTexture.NO_OVERLAY;
                random.setSeed(state.getSeed(pos));
                renderCell(dispatcher, scene, pos, state, random, overlay,
                        pose, buffer, cell.dx(), cell.dy(), cell.dz());
            }
            buffer.endBatch();
        } finally {
            pose.popPose();
            graphics.disableScissor();
            Lighting.setupFor3DItems();
            if (depth) RenderSystem.enableDepthTest(); else RenderSystem.disableDepthTest();
            if (blend) RenderSystem.enableBlend(); else RenderSystem.disableBlend();
            if (cull) RenderSystem.enableCull(); else RenderSystem.disableCull();
        }
    }

    private static void renderCell(BlockRenderDispatcher dispatcher, Scene scene, BlockPos pos, BlockState state,
                                   RandomSource random, int overlay, com.mojang.blaze3d.vertex.PoseStack pose,
                                   MultiBufferSource buffer, int dx, int dy, int dz) {
        if (state.getRenderShape() == net.minecraft.world.level.block.RenderShape.INVISIBLE) {
            return;
        }
        BakedModel model = dispatcher.getBlockModel(state);
        // CTM 等需要邻居的模型在这一步拿到 world + pos；用 ModelData.EMPTY 会退化成孤立方块。
        ModelData data = model.getModelData(scene.world, pos, state, scene.world.getModelData(pos));
        pose.pushPose();
        try {
            pose.translate(dx, dy, dz);
            for (RenderType layer : model.getRenderTypes(state, random, data)) {
                // 与 renderSingleBlock 一致：按 chunk 层筛 quad，写进对应的实体层缓冲。
                VertexConsumer consumer = new ConstantBrightness(
                        buffer.getBuffer(RenderTypeHelper.getEntityRenderType(layer, false)));
                dispatcher.getModelRenderer().tesselateBlock(scene.world, model, state, pos, pose, consumer,
                        false, random, state.getSeed(pos), overlay, data, layer);
            }
        } finally {
            pose.popPose();
        }
    }

    /** 一座结构的假世界：只保证模型查邻居时有正确的方块，不参与 tick / 光照。 */
    private static final class Scene {
        private final TrackedDummyWorld world = new TrackedDummyWorld();
    }

    private static Scene scene(StructurePreview preview) {
        return SCENES.computeIfAbsent(preview, ignored -> {
            Scene created = new Scene();
            for (var cell : preview.structure().cells()) {
                BlockState state = preview.state(cell.matcher());
                if (!state.isAir()) {
                    created.world.addBlock(new BlockPos(cell.dx(), cell.dy(), cell.dz()), new BlockInfo(state));
                }
            }
            return created;
        });
    }

    /**
     * 缩略图恒定亮度：抹掉「面朝向明暗 + 环境光遮蔽 + 实时光照」，只保留贴图本身与透明度。
     *
     * <p>关键在法线：方块模型的 quad 没有法线，顶点里 {@code Normal} 恒为 (0,0,0)。
     * 实体着色器的 {@code minecraft_mix_light} 是
     * {@code min(1, (dot0 + dot1) * 0.6 + 0.4)}，法线为零时只剩 0.4 的环境项 ——
     * 这就是"外层 JEI 预览明显偏暗"的真正原因（实测截图亮度只有贴图的 0.39 倍）。
     * 这里给每个顶点写一条固定的 (0,1,0)：与 GUI 的两盏灯点乘后合计 ≥ 1，mix 结果被夹到 1，
     * 于是整座结构亮度恒定且等于贴图原色。</p>
     */
    private record ConstantBrightness(VertexConsumer delegate) implements VertexConsumer {
        /** 恒定亮度系数：255 = 贴图原色；要整体调暗就改这一个数。 */
        private static final int SHADE = 255;
        /** 与 {@code Lighting.setupFor3DItems()} 的两盏灯都同向，保证 lightAccum 夹到 1。 */
        private static final float NORMAL_Y = 1.0F;

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            this.delegate.addVertex(x, y, z);
            // 每个顶点一开头就补上法线：模型渲染器自己不会写 Normal。
            this.delegate.setNormal(0.0F, NORMAL_Y, 0.0F);
            return this;
        }

        @Override public VertexConsumer setColor(int red, int green, int blue, int alpha) {
            this.delegate.setColor(SHADE, SHADE, SHADE, alpha);
            return this;
        }

        @Override public VertexConsumer setUv(float u, float v) {
            this.delegate.setUv(u, v);
            return this;
        }

        @Override public VertexConsumer setUv1(int u, int v) {
            this.delegate.setUv1(u, v);
            return this;
        }

        @Override public VertexConsumer setUv2(int u, int v) {
            this.delegate.setUv2(FULL_BRIGHT & 0xFFFF, FULL_BRIGHT >> 16);
            return this;
        }

        @Override public VertexConsumer setNormal(float x, float y, float z) {
            // 模型若自带法线也一律覆盖成常量，避免个别模型又暗回去。
            this.delegate.setNormal(0.0F, NORMAL_Y, 0.0F);
            return this;
        }
    }
}
