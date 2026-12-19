package c_y.meknh_core.client.render;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.api.machine.MachineBlockEntity;
import c_y.meknh_core.api.tool.ToolGrid;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;

/**
 * 单方块蒸汽机器排气口的常驻贴图叠加层。
 *
 * <p>贴图与 GTCEu 的蒸汽机器排气口覆盖层一致：{@code GTMachineModels.VENT_OVERLAY}
 * 使用 {@code overlay_steam_vent}，由 {@code SimpleSteamMachine} 的
 * {@code VENT_DIRECTION} 渲染状态按相对方向旋转。见 {@code LICENSE-GREGTECH}。
 * 这里只画在机器当前的排气面上，不改变机器模型或方块状态。</p>
 */
public final class MachineVentRenderer implements BlockEntityRenderer<MachineBlockEntity> {

    private static final ResourceLocation VENT_TEXTURE =
            MekNHCore.rl("textures/block/overlay/machine/overlay_steam_vent.png");
    private static final float SURFACE_OFFSET = 0.002F;

    public MachineVentRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public void render(MachineBlockEntity machine, float partialTick, PoseStack poseStack,
                       MultiBufferSource buffers, int light, int overlay) {
        if (!machine.machineLevel().isSteam()) {
            return;
        }
        Direction exhaust = machine.exhaustSide();
        if (exhaust == null) {
            return;
        }
        // 方块模型的面光照采样的是面外侧邻格，而不是不透明方块自身中心；
        // BER 传入的 light 是方块位置的光照，直接使用会让排气口在白天也发黑。
        int faceLight = light;
        if (machine.getLevel() != null) {
            faceLight = LevelRenderer.getLightColor(machine.getLevel(), machine.getBlockPos().relative(exhaust));
        }
        VertexConsumer vertices = buffers.getBuffer(RenderType.entityCutoutNoCull(VENT_TEXTURE));
        PoseStack.Pose pose = poseStack.last();
        // entityCutoutNoCull 不做背面剔除，绕序可以统一按正面排列。
        addVertex(vertices, pose, exhaust, 0.0F, 0.0F, 0.0F, 1.0F, faceLight, overlay);
        addVertex(vertices, pose, exhaust, 1.0F, 0.0F, 1.0F, 1.0F, faceLight, overlay);
        addVertex(vertices, pose, exhaust, 1.0F, 1.0F, 1.0F, 0.0F, faceLight, overlay);
        addVertex(vertices, pose, exhaust, 0.0F, 1.0F, 0.0F, 0.0F, faceLight, overlay);
    }

    private static void addVertex(VertexConsumer vertices, PoseStack.Pose pose, Direction face,
                                  float u, float v, float textureU, float textureV, int light, int overlay) {
        float x = ToolGrid.faceX(BlockPos.ZERO, face, u, v, SURFACE_OFFSET);
        float y = ToolGrid.faceY(BlockPos.ZERO, face, u, v, SURFACE_OFFSET);
        float z = ToolGrid.faceZ(BlockPos.ZERO, face, u, v, SURFACE_OFFSET);
        vertices.addVertex(pose, x, y, z)
                .setColor(0xFFFFFFFF)
                .setUv(textureU, textureV)
                .setOverlay(overlay)
                .setLight(light)
                .setNormal(pose, face.getStepX(), face.getStepY(), face.getStepZ());
    }
}
