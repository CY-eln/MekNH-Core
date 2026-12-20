package c_y.meknh_core.common.shield;

import c_y.meknh_core.MekNHCore;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityInvulnerabilityCheckEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/**
 * 魔法护盾的进入条件、结束条件、伤害拦截与实体选中拦截。
 */
@EventBusSubscriber(modid = MekNHCore.MODID)
public final class MagicShieldEvents {

    private MagicShieldEvents() {
    }

    // ------------------------------------------------------------------
    // 进入世界 / 重生 / 传送
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MagicShield.activate(player);
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MagicShield.activate(player);
        }
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MagicShield.activate(player);
        }
    }

    @SubscribeEvent
    public static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MagicShield.deactivate(player, false);
        }
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        MagicShield.clearServer();
    }

    // ------------------------------------------------------------------
    // 计时、移动距离与主动中断
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MagicShield.tick(player);
        }
    }

    @SubscribeEvent
    public static void onBreakBlock(BlockEvent.BreakEvent event) {
        if (event.getPlayer() instanceof ServerPlayer player) {
            MagicShield.deactivate(player, true);
        }
    }

    @SubscribeEvent
    public static void onPlaceBlock(BlockEvent.EntityPlaceEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MagicShield.deactivate(player, true);
        }
    }

    @SubscribeEvent
    public static void onAttackEntity(AttackEntityEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer attacker)) {
            return;
        }
        Entity target = event.getTarget();
        if (target instanceof LivingEntity && target != attacker) {
            // 攻击动作本身结束攻击者的护盾；被攻击者的护盾另行阻止这次伤害。
            MagicShield.deactivate(attacker, true);
        }
        if (MagicShield.blocksExternalSelection(target, attacker)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onDealDamage(LivingIncomingDamageEvent event) {
        // 近战已由 AttackEntityEvent 处理；这里覆盖箭、三叉戟等远程攻击命中生物的情况。
        if (event.getSource().getEntity() instanceof ServerPlayer attacker
                && event.getEntity() != attacker
                && event.getEntity() instanceof LivingEntity) {
            MagicShield.deactivate(attacker, true);
        }
        if (event.getEntity() instanceof ServerPlayer victim) {
            if (MagicShield.isActive(victim)) {
                event.setCanceled(true);
            }
        }
    }

    // ------------------------------------------------------------------
    // 不可选中 / 无敌
    // ------------------------------------------------------------------

    @SubscribeEvent
    public static void onInvulnerabilityCheck(EntityInvulnerabilityCheckEvent event) {
        if (MagicShield.isActive(event.getEntity())) {
            // 包括 /kill、虚空等原版会绕过普通无敌标记的伤害。
            event.setInvulnerable(true);
        }
    }

    @SubscribeEvent
    public static void onChangeTarget(LivingChangeTargetEvent event) {
        LivingEntity target = event.getNewAboutToBeSetTarget();
        if (target != null && target != event.getEntity() && MagicShield.isActive(target)) {
            event.setNewAboutToBeSetTarget(null);
        }
    }

    @SubscribeEvent
    public static void onEntityInteract(PlayerInteractEvent.EntityInteract event) {
        if (MagicShield.blocksExternalSelection(event.getTarget(), event.getEntity())) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.PASS);
        }
    }

    @SubscribeEvent
    public static void onEntityInteractSpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        if (MagicShield.blocksExternalSelection(event.getTarget(), event.getEntity())) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.PASS);
        }
    }
}
