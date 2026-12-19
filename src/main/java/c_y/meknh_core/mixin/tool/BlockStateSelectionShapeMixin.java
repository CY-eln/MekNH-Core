package c_y.meknh_core.mixin.tool;

import c_y.meknh_core.api.tool.ToolGrid;
import mekanism.common.item.ItemConfigurator.ConfiguratorMode;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 拿着配置器进入旋转模式时，把可旋转方块的选择形状临时扩大为完整方块。
 *
 * <p>漏斗、营火、讲台等方块的碰撞/选择形状小于完整方块，九宫格的边缘/角落格子
 * 会因为射线打不到而无法选中。这里只拦截客户端带玩家上下文的选择形状查询；
 * 物理碰撞和实际方块形状不变。输出只影响 {@code ROTATE} 模式。</p>
 */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class BlockStateSelectionShapeMixin {

    @Inject(method = "getShape(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;"
            + "Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
            at = @At("HEAD"), cancellable = true)
    private void meknh_core$expandRotateSelection(BlockGetter level, BlockPos pos, CollisionContext context,
                                                  CallbackInfoReturnable<VoxelShape> cir) {
        if (!(context instanceof EntityCollisionContext entityContext)) {
            return;
        }
        Entity entity = entityContext.getEntity();
        if (!(entity instanceof Player player)) {
            return;
        }
        ItemStack held = player.getMainHandItem();
        if (!ToolGrid.isConfigurator(held)
                || ToolGrid.configuratorMode(held) != ConfiguratorMode.ROTATE) {
            return;
        }
        BlockState state = (BlockState) (Object) this;
        if (ToolGrid.canRotate(state)) {
            cir.setReturnValue(Shapes.block());
        }
    }
}
