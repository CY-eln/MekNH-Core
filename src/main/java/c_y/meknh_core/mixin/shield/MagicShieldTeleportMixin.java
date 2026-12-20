package c_y.meknh_core.mixin.shield;

import c_y.meknh_core.common.shield.MagicShield;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.RelativeMovement;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 捕获原版玩家的同维度与跨维度传送。跨维度事件和这里可能在同一 tick 重复触发，
 * {@link MagicShield#activate(ServerPlayer)} 已做同 tick 去重，不会刷两条出现提示。
 */
@Mixin(ServerPlayer.class)
public abstract class MagicShieldTeleportMixin {

    @Inject(method = "teleportTo(DDD)V", at = @At("TAIL"))
    private void meknh_core$shieldAfterPositionTeleport(double x, double y, double z, CallbackInfo ci) {
        MagicShield.activate((ServerPlayer) (Object) this);
    }

    @Inject(method = "teleportRelative(DDD)V", at = @At("TAIL"))
    private void meknh_core$shieldAfterRelativeTeleport(double dx, double dy, double dz, CallbackInfo ci) {
        MagicShield.activate((ServerPlayer) (Object) this);
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FF)Z",
            at = @At("TAIL"))
    private void meknh_core$shieldAfterLevelTeleport(ServerLevel level, double x, double y, double z,
                                                     Set<RelativeMovement> relativeMovements,
                                                     float yaw, float pitch,
                                                     CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValue()) {
            MagicShield.activate((ServerPlayer) (Object) this);
        }
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDFF)V", at = @At("TAIL"))
    private void meknh_core$shieldAfterLegacyLevelTeleport(ServerLevel level, double x, double y, double z,
                                                           float yaw, float pitch, CallbackInfo ci) {
        MagicShield.activate((ServerPlayer) (Object) this);
    }
}
