package c_y.meknh_core.mixin.shield;

import c_y.meknh_core.common.shield.MagicShield;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 护盾玩家不能被其他实体/玩家的射线选中（客户端准星与弹射物共用 isPickable 过滤）。
 * 只改可选中性，不碰碰撞箱、isPushable 或 canBeCollidedWith。
 */
@Mixin(LivingEntity.class)
public abstract class MagicShieldPickableMixin {

    @Inject(method = "isPickable()Z", at = @At("HEAD"), cancellable = true)
    private void meknh_core$shieldBlocksPick(CallbackInfoReturnable<Boolean> cir) {
        if (MagicShield.isActive((LivingEntity) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
