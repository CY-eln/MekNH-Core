package c_y.meknh_core.common.event;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.api.generator.boiler.BoilerDefinition;
import c_y.meknh_core.api.tool.ToolGrid;
import c_y.meknh_core.api.wrench.WrenchDismantle;
import c_y.meknh_core.common.generator.boiler.BoilerBlockEntity;
import c_y.meknh_core.common.machine.config.MachineConfigType;
import c_y.meknh_core.common.machine.config.SideMode;
import c_y.meknh_core.common.security.SecurityInteractions;
import mekanism.common.item.ItemConfigurator.ConfiguratorMode;
import mekanism.common.lib.transmitter.ConnectionType;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

/**
 * 配置器 / 扳手的右键交互统一入口。
 *
 * <p>为什么不写在方块 {@code useItemOn} 里：NeoForge 的
 * {@code ServerPlayerGameMode#useItemOn} 有这段判断——</p>
 *
 * <pre>
 * flag1 = 潜行 &amp;&amp; 手上有物品 &amp;&amp; !(主手 bypass &amp;&amp; 副手 bypass)
 * if (useBlock.isTrue() || (useBlock.isDefault() &amp;&amp; !flag1)) { 调用 BlockState.useItemOn }
 * </pre>
 *
 * <p>只有「扳手模式」的配置器 {@code doesSneakBypassUse} 返回 true；配置模式返回 false，
 * 于是潜行时 {@code flag1} 为真，<b>方块交互被整个跳过</b>，请求直接落到物品上——
 * 所以换覆盖面永远轮不到方块。放到 {@link PlayerInteractEvent.RightClickBlock} 里
 * 就在物品/方块分流之前，换面与拆卸都能稳定触发。</p>
 *
 * <p>工具九宫格只在主手拿着 Mekanism 配置器时生效：</p>
 * <ul>
 *     <li>旋转模式：按命中九宫格代表的相对面设置方块朝向（不要求潜行）；</li>
 *     <li>配置模式：把该面的对应传输配置切到下一个状态（不要求潜行），并显示结果；</li>
 *     <li>本项目管道：配置模式（物品/流体/化学品/能量/热）均可使用；Shift+右键在
 *     NORMAL/NONE 之间切换，普通右键在 PULL/PUSH 之间切换；</li>
 *     <li>单方块蒸汽机器 + 扳手模式：普通右键设置排气面，Shift+右键仍由后面的拆卸逻辑处理。</li>
 * </ul>
 */
@EventBusSubscriber(modid = MekNHCore.MODID)
public final class WrenchInteractions {

    private WrenchInteractions() {
    }

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        Level level = event.getLevel();
        Player player = event.getEntity();
        ItemStack stack = event.getItemStack();
        BlockPos pos = event.getPos();
        BlockState state = level.getBlockState(pos);

        // 0) Mekanism 配置器 + 工具九宫格。
        if (ToolGrid.isConfigurator(stack)
                && handleToolGrid(event, level, player, stack, state, pos)) {
            return;
        }

        // 1) 扳手 + 潜行：拆进背包。
        if (WrenchDismantle.canDismantle(stack, player) && WrenchDismantle.isDismantlable(state.getBlock())) {
            if (!level.isClientSide && !WrenchDismantle.canDismantleAt(level, pos, player)) {
                event.setCanceled(true);
                return;
            }
            WrenchDismantle.tryDismantle(level, pos, player, stack);
            consumeOnServer(event);
        }
    }

    /**
     * 处理配置器的九宫格交互。
     *
     * @return 本次右键是否由九宫格接管
     */
    private static boolean handleToolGrid(PlayerInteractEvent.RightClickBlock event, Level level, Player player,
                                          ItemStack stack, BlockState state, BlockPos pos) {
        ConfiguratorMode configuratorMode = ToolGrid.configuratorMode(stack);
        BlockEntity blockEntity = level.getBlockEntity(pos);
        Direction gridSide = ToolGrid.gridSide(event.getHitVec());

        // 管道只绑定配置模式（物品/流体/化学品/能量/热）；旋转/扳手/清空模式不接管。
        if (ToolGrid.isPipe(blockEntity)) {
            if (!ToolGrid.supportsPipeGrid(configuratorMode)) {
                return false;
            }
            if (!level.isClientSide) {
                if (!SecurityInteractions.checkAccess(level, pos, player)) {
                    consumeOnServer(event);
                    return true;
                }
                ToolGrid.togglePipeConnection(blockEntity, gridSide, player.isShiftKeyDown());
                ConnectionType current = ToolGrid.pipeRawConnection(blockEntity, gridSide);
                Component modeText = Component.translatable(
                        "gui.meknh_core.pipe.mode." + current.name().toLowerCase(Locale.ROOT));
                player.displayClientMessage(Component.translatable("gui.meknh_core.pipe.mode.set",
                        Component.translatable("gui.meknh_core.side.face." + gridSide.getName()),
                        modeText), true);
                level.playSound(null, pos, SoundEvents.UI_BUTTON_CLICK.value(),
                        SoundSource.BLOCKS, 0.5F, 1.0F);
            }
            consumeOnServer(event);
            return true;
        }

        if (configuratorMode == ConfiguratorMode.ROTATE) {
            if (!ToolGrid.canRotate(state)) {
                return false;
            }
            if (!level.isClientSide) {
                if (!SecurityInteractions.checkAccess(level, pos, player)) {
                    consumeOnServer(event);
                    return true;
                }
                if (!ToolGrid.canRotateTo(state, gridSide)) {
                    player.displayClientMessage(Component.translatable("gui.meknh_core.tool_grid.cannot_rotate",
                            Component.translatable("gui.meknh_core.side.face." + gridSide.getName())), true);
                } else {
                    if (ToolGrid.rotateBlock(level, pos, state, gridSide)) {
                        level.playSound(null, pos, SoundEvents.ITEM_FRAME_ROTATE_ITEM,
                                SoundSource.BLOCKS, 1.0F, 1.0F);
                    }
                    player.displayClientMessage(Component.translatable("gui.meknh_core.tool_grid.facing",
                            Component.translatable("gui.meknh_core.side.face." + gridSide.getName())), true);
                }
            }
            consumeOnServer(event);
            return true;
        }

        // 单方块蒸汽机器和锅炉：扳手模式普通右键设置排气面；Shift 留给拆卸逻辑。
        if (configuratorMode == ConfiguratorMode.WRENCH && !player.isShiftKeyDown()
                && ToolGrid.supportsExhaust(blockEntity)) {
            if (!level.isClientSide) {
                if (!SecurityInteractions.checkAccess(level, pos, player)) {
                    consumeOnServer(event);
                    return true;
                }
                if (!ToolGrid.canSetExhaustSide(blockEntity, gridSide)) {
                    String messageKey = "gui.meknh_core.tool_grid.exhaust_front";
                    if (blockEntity instanceof BoilerBlockEntity boiler) {
                        messageKey = boiler.definition().type() == BoilerDefinition.Type.SOLAR
                                ? "gui.meknh_core.tool_grid.exhaust_solar_top"
                                : "gui.meknh_core.tool_grid.exhaust_boiler_front";
                    }
                    player.displayClientMessage(Component.translatable(messageKey), true);
                } else {
                    ToolGrid.setExhaustSide(blockEntity, gridSide);
                    player.displayClientMessage(Component.translatable("gui.meknh_core.tool_grid.exhaust",
                            Component.translatable("gui.meknh_core.side.face." + gridSide.getName())), true);
                    level.playSound(null, pos, SoundEvents.UI_BUTTON_CLICK.value(),
                            SoundSource.BLOCKS, 0.5F, 1.0F);
                }
            }
            consumeOnServer(event);
            return true;
        }

        MachineConfigType type = ToolGrid.configType(configuratorMode);
        if (type == null) {
            return false;
        }
        if (!ToolGrid.supportsSideConfig(blockEntity, type)) {
            return false;
        }
        if (!level.isClientSide) {
            if (!SecurityInteractions.checkAccess(level, pos, player)) {
                consumeOnServer(event);
                return true;
            }
            ToolGrid.cycleSideMode(blockEntity, type, gridSide, false);
            SideMode current = ToolGrid.sideMode(blockEntity, type, gridSide);
            player.displayClientMessage(Component.translatable("gui.meknh_core.side.tooltip",
                    Component.translatable("gui.meknh_core.side.face." + gridSide.getName()),
                    current.displayName()), true);
            level.playSound(null, pos, SoundEvents.UI_BUTTON_CLICK.value(),
                    SoundSource.BLOCKS, 0.5F, 1.0F);
        }
        consumeOnServer(event);
        return true;
    }

    /**
     * 只在服务端吞掉这次右键（客户端必须放行，否则 {@code ServerboundUseItemOnPacket} 根本不会发出去）。
     */
    private static void consumeOnServer(PlayerInteractEvent.RightClickBlock event) {
        if (!event.getLevel().isClientSide) {
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
        }
    }
}
