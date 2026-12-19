package c_y.meknh_core.client;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.api.tool.ToolGrid;
import c_y.meknh_core.common.gui.layout.MekGuiTextures;
import c_y.meknh_core.common.machine.config.MachineConfigType;
import c_y.meknh_core.common.machine.config.SideMode;
import c_y.meknh_core.common.security.SecureBlockEntity;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.List;
import mekanism.common.item.ItemConfigurator.ConfiguratorMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderHighlightEvent;
import org.jetbrains.annotations.Nullable;

/**
 * 格雷风格工具九宫格的客户端渲染。
 *
 * <p>只在主手拿着 Mekanism 配置器、且对准本模组可配置方块时绘制。九宫格直接贴在
 * 被瞄准的面上：25% / 50% / 25% 的切分与格雷工具网格一致，中心是正面，四边是
 * 相邻方向，四角是背面。右侧的颜色/图标随配置器模式变化：</p>
 * <ul>
 *     <li>{@code ROTATE}：当前朝向高亮为绿色，有效目标为浅蓝，无效目标（例如水平
 *     朝向机器的上下）变暗；</li>
 *     <li>{@code CONFIGURATE_*}：每个格子的底色表示该面当前状态
 *     （NONE=灰、INPUT=红、OUTPUT=蓝、BOTH=紫），图标表示传输类型。</li>
 *     <li>本项目管道（配置模式）：每格底色表示该面的连接类型（NONE=灰、NORMAL=橙、PUSH=绿、PULL=黄）；</li>
 *     <li>单方块蒸汽机器/锅炉 + {@code WRENCH}：当前排气面为绿色，其余可选面为浅蓝。</li>
 * </ul>
 */
@EventBusSubscriber(modid = MekNHCore.MODID, value = Dist.CLIENT)
public final class ToolGridOverlay {

    /** 3×3 格子在面内的中心点（0..1）。 */
    private static final float[] CELL_CENTERS = {0.125F, 0.5F, 0.875F};
    /** 3×3 格子在面内的边界。 */
    private static final float[] CELL_BOUNDS = {0.0F, 0.25F, 0.75F, 1.0F};
    /** 图标固定为 4/16 个方块大小，放在每个格子中心。 */
    private static final float ICON_SIZE = 0.25F;

    private static final float BACKGROUND_OFFSET = 0.004F;
    private static final float LINE_OFFSET = 0.006F;
    private static final float ICON_OFFSET = 0.008F;
    private static final float GRID_LINE_WIDTH = 0.05F;

    private static final ResourceLocation ICON_ROTATE =
            ResourceLocation.fromNamespaceAndPath("mekanism", "gui/radial/rotate.png");
    private static final ResourceLocation ICON_BACK =
            ResourceLocation.fromNamespaceAndPath("mekanism", "gui/radial/back.png");
    private static final ResourceLocation ICON_UP =
            ResourceLocation.fromNamespaceAndPath("mekanism", "gui/button/up.png");
    private static final ResourceLocation ICON_DOWN =
            ResourceLocation.fromNamespaceAndPath("mekanism", "gui/button/down.png");
    private static final ResourceLocation ICON_LEFT =
            ResourceLocation.fromNamespaceAndPath("mekanism", "gui/button/left.png");
    private static final ResourceLocation ICON_RIGHT =
            ResourceLocation.fromNamespaceAndPath("mekanism", "gui/button/right.png");
    private static final ResourceLocation ICON_PIPE =
            ResourceLocation.fromNamespaceAndPath("mekanism", "gui/transporter_config.png");
    private static final ResourceLocation ICON_VENT =
            MekNHCore.rl("textures/block/overlay/machine/overlay_steam_vent.png");

    private static final List<ResourceLocation> ICON_TEXTURES = List.of(
            ICON_ROTATE, ICON_BACK, ICON_UP, ICON_DOWN, ICON_LEFT, ICON_RIGHT,
            ICON_PIPE, ICON_VENT,
            MekGuiTextures.CONFIG_ITEM, MekGuiTextures.CONFIG_FLUID,
            MekGuiTextures.CONFIG_CHEMICAL, MekGuiTextures.CONFIG_ENERGY);

    private static final int[] ORDER_NORMAL = {0, 1, 2, 3};
    private static final int[] ORDER_FLIPPED = {0, 3, 2, 1};
    private static final int[] CORNERS = {0, 2};

    /**
     * 不按距离排序的半透明面片层：格子和网格线必须按绘制顺序（底色→网格线）叠放。
     * 不写深度，避免盖住方块描边和图标。
     */
    private static final RenderType GRID_QUADS = RenderType.create(
            "meknh_core_tool_grid",
            DefaultVertexFormat.POSITION_COLOR,
            VertexFormat.Mode.QUADS,
            1536,
            false,
            false,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                    .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                    .setCullState(RenderStateShard.NO_CULL)
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .createCompositeState(false));

    private static boolean texturesPreloaded;

    private ToolGridOverlay() {
    }

    @SubscribeEvent
    public static void onRenderHighlight(RenderHighlightEvent.Block event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || minecraft.level == null || minecraft.player == null) {
            return;
        }
        LocalPlayer player = minecraft.player;
        ItemStack held = player.getMainHandItem();
        if (!ToolGrid.isConfigurator(held)) {
            return;
        }
        ConfiguratorMode configuratorMode = ToolGrid.configuratorMode(held);
        MachineConfigType configType = ToolGrid.configType(configuratorMode);

        BlockHitResult hit = event.getTarget();
        Level level = minecraft.level;
        BlockPos pos = hit.getBlockPos();
        BlockState state = level.getBlockState(pos);
        BlockEntity blockEntity = level.getBlockEntity(pos);
        boolean pipeTarget = ToolGrid.isPipe(blockEntity);
        boolean pipeGrid = pipeTarget && ToolGrid.supportsPipeGrid(configuratorMode);
        boolean exhaustGrid = configuratorMode == ConfiguratorMode.WRENCH && !player.isShiftKeyDown()
                && !pipeTarget && ToolGrid.supportsExhaust(blockEntity);
        boolean rotateGrid = configuratorMode == ConfiguratorMode.ROTATE && !pipeTarget
                && ToolGrid.canRotate(state);
        boolean configGrid = configType != null && !pipeTarget
                && ToolGrid.supportsSideConfig(blockEntity, configType);
        if (!pipeGrid && !exhaustGrid && !rotateGrid && !configGrid) {
            return;
        }
        if (blockEntity instanceof SecureBlockEntity secure && !secure.meknh_core$canAccess(player)) {
            return;
        }

        preloadTextures(minecraft);

        Direction face = hit.getDirection();
        Direction currentFacing = ToolGrid.facing(state);
        Direction[][] cellSides = new Direction[3][3];
        for (int column = 0; column < 3; column++) {
            for (int row = 0; row < 3; row++) {
                cellSides[column][row] = ToolGrid.gridDirection(face, CELL_CENTERS[column], CELL_CENTERS[row]);
            }
        }

        PoseStack poseStack = event.getPoseStack();
        Vec3 camera = event.getCamera().getPosition();
        poseStack.pushPose();
        poseStack.translate(-camera.x, -camera.y, -camera.z);

        MultiBufferSource bufferSource = event.getMultiBufferSource();
        VertexConsumer quads = bufferSource.getBuffer(GRID_QUADS);
        for (int column = 0; column < 3; column++) {
            for (int row = 0; row < 3; row++) {
                Direction side = cellSides[column][row];
                int color;
                if (pipeGrid) {
                    color = pipeCellColor(blockEntity, side);
                } else if (exhaustGrid) {
                    color = exhaustCellColor(blockEntity, side);
                } else if (rotateGrid) {
                    color = rotateCellColor(state, currentFacing, side);
                } else {
                    color = configCellColor(blockEntity, configType, side);
                }
                addSolidQuad(quads, poseStack, pos, face,
                        CELL_BOUNDS[column], CELL_BOUNDS[row],
                        CELL_BOUNDS[column + 1], CELL_BOUNDS[row + 1],
                        color, BACKGROUND_OFFSET);
            }
        }
        int lineColor = pipeGrid ? 0xD066CCFF
                : exhaustGrid ? 0xD0CFCFCF
                : gridLineColor(rotateGrid, configType);
        addGridLines(quads, poseStack, pos, face, lineColor);

        if (pipeGrid) {
            VertexConsumer icons = bufferSource.getBuffer(RenderType.text(ICON_PIPE));
            for (int column = 0; column < 3; column++) {
                for (int row = 0; row < 3; row++) {
                    addIcon(icons, poseStack, pos, face, column, row, 0xFFFFFFFF);
                }
            }
        } else if (exhaustGrid) {
            VertexConsumer icons = bufferSource.getBuffer(RenderType.text(ICON_VENT));
            for (int column = 0; column < 3; column++) {
                for (int row = 0; row < 3; row++) {
                    Direction side = cellSides[column][row];
                    int color = ToolGrid.canSetExhaustSide(blockEntity, side) ? 0xFFFFFFFF : 0x66FFFFFF;
                    addIcon(icons, poseStack, pos, face, column, row, color);
                }
            }
        } else if (rotateGrid) {
            drawRotateIcons(bufferSource, poseStack, pos, face, state, cellSides);
        } else {
            VertexConsumer icons = bufferSource.getBuffer(RenderType.text(typeIcon(configType)));
            for (int column = 0; column < 3; column++) {
                for (int row = 0; row < 3; row++) {
                    addIcon(icons, poseStack, pos, face, column, row, 0xFFFFFFFF);
                }
            }
        }
        poseStack.popPose();
    }

    /**
     * 旋转模式的图标：四角共用背面图标，中心和四边各一个。按贴图分组绘制，
     * 避免每个格子都切换一次 RenderType 导致共享缓冲被反复 flush。
     */
    private static void drawRotateIcons(MultiBufferSource bufferSource, PoseStack poseStack, BlockPos pos,
                                        Direction face, BlockState state, Direction[][] cellSides) {
        VertexConsumer back = bufferSource.getBuffer(RenderType.text(ICON_BACK));
        for (int column : CORNERS) {
            for (int row : CORNERS) {
                addIcon(back, poseStack, pos, face, column, row, rotateIconColor(state, cellSides[column][row]));
            }
        }
        addIcon(bufferSource.getBuffer(RenderType.text(ICON_ROTATE)), poseStack, pos, face,
                1, 1, rotateIconColor(state, cellSides[1][1]));
        addIcon(bufferSource.getBuffer(RenderType.text(ICON_UP)), poseStack, pos, face,
                1, 2, rotateIconColor(state, cellSides[1][2]));
        addIcon(bufferSource.getBuffer(RenderType.text(ICON_DOWN)), poseStack, pos, face,
                1, 0, rotateIconColor(state, cellSides[1][0]));
        addIcon(bufferSource.getBuffer(RenderType.text(ICON_LEFT)), poseStack, pos, face,
                0, 1, rotateIconColor(state, cellSides[0][1]));
        addIcon(bufferSource.getBuffer(RenderType.text(ICON_RIGHT)), poseStack, pos, face,
                2, 1, rotateIconColor(state, cellSides[2][1]));
    }

    private static int rotateIconColor(BlockState state, Direction side) {
        return ToolGrid.canRotateTo(state, side) ? 0xFFFFFFFF : 0x66FFFFFF;
    }

    private static void addIcon(VertexConsumer icons, PoseStack poseStack, BlockPos pos, Direction face,
                                int column, int row, int color) {
        float iconU = CELL_CENTERS[column] - ICON_SIZE / 2.0F;
        float iconV = CELL_CENTERS[row] - ICON_SIZE / 2.0F;
        addTexturedQuad(icons, poseStack, pos, face, iconU, iconV, iconU + ICON_SIZE, iconV + ICON_SIZE,
                color, ICON_OFFSET, 0.0F, 0.0F, 1.0F, 1.0F);
    }

    private static void preloadTextures(Minecraft minecraft) {
        if (texturesPreloaded) {
            return;
        }
        texturesPreloaded = true;
        for (ResourceLocation icon : ICON_TEXTURES) {
            minecraft.getTextureManager().getTexture(icon);
        }
    }

    private static int rotateCellColor(BlockState state, @Nullable Direction currentFacing, Direction side) {
        if (!ToolGrid.canRotateTo(state, side)) {
            return 0x40202020;
        }
        if (currentFacing == side) {
            return 0xAA8CFF8C;
        }
        return 0x80C8D8FF;
    }

    private static int configCellColor(@Nullable BlockEntity blockEntity, MachineConfigType type, Direction side) {
        return switch (ToolGrid.sideMode(blockEntity, type, side)) {
            case INPUT -> 0xAAFF8A8A;
            case OUTPUT -> 0xAA8AAEFF;
            case BOTH -> 0xAAC58CFF;
            case NONE -> 0x66888888;
        };
    }

    private static int pipeCellColor(@Nullable BlockEntity blockEntity, Direction side) {
        return switch (ToolGrid.pipeConnection(blockEntity, side)) {
            case NONE -> 0x66888888;
            case NORMAL -> 0xAAFFB45A;
            case PUSH -> 0xAA7CFF7C;
            case PULL -> 0xAAFFE066;
        };
    }

    private static int exhaustCellColor(@Nullable BlockEntity blockEntity, Direction side) {
        if (ToolGrid.exhaustSide(blockEntity) == side) {
            return 0xAA8CFF8C;
        }
        return ToolGrid.canSetExhaustSide(blockEntity, side) ? 0x80C8D8FF : 0x40202020;
    }

    private static ResourceLocation typeIcon(MachineConfigType type) {
        return switch (type) {
            case ITEM -> MekGuiTextures.CONFIG_ITEM;
            case FLUID -> MekGuiTextures.CONFIG_FLUID;
            case CHEMICAL -> MekGuiTextures.CONFIG_CHEMICAL;
            case ENERGY -> MekGuiTextures.CONFIG_ENERGY;
        };
    }

    private static int gridLineColor(boolean rotateMode, @Nullable MachineConfigType type) {
        if (rotateMode || type == null) {
            return 0xD066CCFF;
        }
        return switch (type) {
            case ITEM -> 0xD0CFCFCF;
            case FLUID -> 0xD0366BD0;
            case CHEMICAL -> 0xD0FFDD4F;
            case ENERGY -> 0xD059C15F;
        };
    }

    private static void addGridLines(VertexConsumer consumer, PoseStack poseStack, BlockPos pos, Direction face,
                                     int color) {
        float low = ToolGrid.splitLow();
        float high = ToolGrid.splitHigh();
        float half = GRID_LINE_WIDTH / 2.0F;
        addSolidQuad(consumer, poseStack, pos, face, low - half, 0.0F, low + half, 1.0F,
                color, LINE_OFFSET);
        addSolidQuad(consumer, poseStack, pos, face, high - half, 0.0F, high + half, 1.0F,
                color, LINE_OFFSET);
        addSolidQuad(consumer, poseStack, pos, face, 0.0F, low - half, 1.0F, low + half,
                color, LINE_OFFSET);
        addSolidQuad(consumer, poseStack, pos, face, 0.0F, high - half, 1.0F, high + half,
                color, LINE_OFFSET);
    }

    /**
     * 画一个不带贴图的四边形（底色 / 网格线）。{@link #GRID_QUADS}
     * 不做背面剔除且不写深度，适合贴在方块表面的半透明覆盖层。
     */
    private static void addSolidQuad(VertexConsumer consumer, PoseStack poseStack, BlockPos pos, Direction face,
                                     float u0, float v0, float u1, float v1, int color, float offset) {
        int[] order = flipWinding(face) ? ORDER_FLIPPED : ORDER_NORMAL;
        PoseStack.Pose pose = poseStack.last();
        for (int index : order) {
            float u = quadU(index, u0, u1);
            float v = quadV(index, v0, v1);
            consumer.addVertex(pose, ToolGrid.faceX(pos, face, u, v, offset),
                    ToolGrid.faceY(pos, face, u, v, offset), ToolGrid.faceZ(pos, face, u, v, offset)).setColor(color);
        }
    }

    /**
     * 画一个带贴图的四边形（类型图标 / 方向箭头）。
     *
     * <p>{@code RenderType.text} 默认开启背面剔除，所以按命中面选择顶点绕序；
     * 贴图 v=0 对齐格子的上方，v=1 对齐下方。</p>
     */
    private static void addTexturedQuad(VertexConsumer consumer, PoseStack poseStack, BlockPos pos, Direction face,
                                        float u0, float v0, float u1, float v1, int color, float offset,
                                        float s0, float t0, float s1, float t1) {
        int[] order = flipWinding(face) ? ORDER_FLIPPED : ORDER_NORMAL;
        PoseStack.Pose pose = poseStack.last();
        for (int index : order) {
            float u = quadU(index, u0, u1);
            float v = quadV(index, v0, v1);
            consumer.addVertex(pose, ToolGrid.faceX(pos, face, u, v, offset),
                    ToolGrid.faceY(pos, face, u, v, offset), ToolGrid.faceZ(pos, face, u, v, offset))
                    .setColor(color)
                    .setUv(quadS(index, s0, s1), quadT(index, t0, t1))
                    .setLight(LightTexture.FULL_BRIGHT);
        }
    }

    private static boolean flipWinding(Direction face) {
        return face == Direction.NORTH || face == Direction.UP || face == Direction.EAST;
    }

    private static float quadU(int index, float u0, float u1) {
        return index == 1 || index == 2 ? u1 : u0;
    }

    private static float quadV(int index, float v0, float v1) {
        return index == 2 || index == 3 ? v1 : v0;
    }

    private static float quadS(int index, float s0, float s1) {
        return index == 1 || index == 2 ? s1 : s0;
    }

    private static float quadT(int index, float t0, float t1) {
        return index == 0 || index == 1 ? t1 : t0;
    }

}
