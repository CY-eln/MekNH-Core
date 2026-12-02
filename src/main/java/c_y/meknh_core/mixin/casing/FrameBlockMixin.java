package c_y.meknh_core.mixin.casing;

import c_y.meknh_core.MekNHCore;
import com.google.common.collect.MapMaker;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 自动给“框架”方块补上攀爬能力：注册名以 {@code _frame} 结尾的本模组方块
 * 自动使用框架碰撞箱（四周留 0.05 的缝隙，玩家能贴进方块体积），并在
 * {@link Block#entityInside} 里套用 GT 框架的爬墙逻辑。
 *
 * <p>新增框架方块时只要名字以 {@code _frame} 结尾即可，不需要手动注册行为。</p>
 */
@Mixin(BlockBehaviour.class)
public abstract class FrameBlockMixin {

    /** GT 框架的碰撞箱：X/Z 各内缩 0.05，玩家贴着墙时会进入方块体积，从而触发 entityInside。 */
    @Unique
    private static final VoxelShape MEKNH$FRAME_COLLISION = Shapes.box(0.05D, 0.0D, 0.05D, 0.95D, 1.0D, 0.95D);

    @Unique
    private static final Map<Block, Boolean> MEKNH$FRAME_CACHE = new MapMaker().weakKeys().makeMap();

    @Inject(method = "getCollisionShape", at = @At("HEAD"), cancellable = true)
    private void meknh$frameCollision(BlockState state, BlockGetter level, BlockPos pos,
                                      CollisionContext context, CallbackInfoReturnable<VoxelShape> cir) {
        if (meknh$isFrame((Block)(Object)this)) {
            cir.setReturnValue(MEKNH$FRAME_COLLISION);
        }
    }

    @Inject(method = "entityInside", at = @At("HEAD"))
    private void meknh$frameClimb(BlockState state, Level level, BlockPos pos, Entity entity, CallbackInfo ci) {
        if (!(entity instanceof LivingEntity living) || !meknh$isFrame((Block)(Object)this)) {
            return;
        }
        double currentAccel = 0.15D * (living.getDeltaMovement().y < 0.3D ? 2.5D : 1.0D);
        Vec3 deltaMovement = living.getDeltaMovement();
        living.resetFallDistance();
        double x = Mth.clamp(deltaMovement.x, -0.15D, 0.15D);
        double z = Mth.clamp(deltaMovement.z, -0.15D, 0.15D);
        double y = Math.max(deltaMovement.y, -0.15D);
        if (y < 0.0D && !living.getInBlockState().isScaffolding(living)
                && living.isSuppressingSlidingDownLadder() && living instanceof Player) {
            y = Math.min(deltaMovement.y + currentAccel, 0.0D);
        }
        if (living.horizontalCollision) {
            y = 0.3D;
        }
        living.setDeltaMovement(x, y, z);
    }

    @Unique
    private static boolean meknh$isFrame(Block block) {
        Boolean cached = MEKNH$FRAME_CACHE.get(block);
        if (cached != null) {
            return cached;
        }
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        boolean frame = id != null && id.getNamespace().equals(MekNHCore.MODID)
                && id.getPath().endsWith("_frame");
        MEKNH$FRAME_CACHE.put(block, frame);
        return frame;
    }
}
