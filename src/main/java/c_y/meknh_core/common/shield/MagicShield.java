package c_y.meknh_core.common.shield;

import c_y.meknh_core.common.network.MagicShieldPayload;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 玩家进入世界、重生或传送后获得的五分钟魔法护盾。
 *
 * <p>护盾期间服务端拒绝所有伤害，并在客户端与服务端同时把玩家从实体选择中隐藏：
 * 其他玩家无法用准星射线选中他，也无法通过左右键攻击或交互；生物不能把护盾玩家作为目标。
 * 碰撞箱、移动、挖掘、放置与攻击动作本身不受限制。</p>
 *
 * <p>服务端状态是唯一权威；客户端只保存同步过来的 UUID 集合，用于射线追踪的快速过滤。
 * 主动移动 20 格、破坏/放置方块、攻击其他生物或五分钟到期后护盾结束。</p>
 */
public final class MagicShield {

    /**
     * 护盾持续时间：5 分钟 = 6000 tick。
     */
    public static final int DURATION_TICKS = 5 * 60 * 20;

    /**
     * 护盾会在主动移动累计达到这个距离（方块）时结束。
     */
    public static final double MOVE_DISTANCE = 20.0D;

    private static final Map<UUID, State> SERVER_ACTIVE = new HashMap<>();
    private static final java.util.Set<UUID> CLIENT_ACTIVE = ConcurrentHashMap.newKeySet();

    private MagicShield() {
    }

    private static final class State {

        private int remainingTicks;
        private double lastX;
        private double lastY;
        private double lastZ;
        private double travelled;
        private final boolean originallyInvulnerable;
        private long lastActivationTick;

        private State(int remainingTicks, double x, double y, double z,
                      boolean originallyInvulnerable, long lastActivationTick) {
            this.remainingTicks = remainingTicks;
            this.lastX = x;
            this.lastY = y;
            this.lastZ = z;
            this.originallyInvulnerable = originallyInvulnerable;
            this.lastActivationTick = lastActivationTick;
        }
    }

    /**
     * 该实体当前是否拥有护盾。服务端查权威状态，客户端查同步状态。
     */
    public static boolean isActive(Entity entity) {
        if (!(entity instanceof Player player) || player.level() == null) {
            return false;
        }
        return player.level().isClientSide
                ? CLIENT_ACTIVE.contains(player.getUUID())
                : SERVER_ACTIVE.containsKey(player.getUUID());
    }

    /**
     * 客户端是否收到过该玩家“护盾开启”的同步。
     */
    public static boolean isClientActive(UUID playerId) {
        return playerId != null && CLIENT_ACTIVE.contains(playerId);
    }

    /**
     * 客户端处理同步包：记录/移除某个 UUID 的不可选中状态。
     */
    public static void setClientActive(UUID playerId, boolean active) {
        if (playerId == null) {
            return;
        }
        if (active) {
            CLIENT_ACTIVE.add(playerId);
        } else {
            CLIENT_ACTIVE.remove(playerId);
        }
    }

    /**
     * 断开连接时清空客户端缓存，避免新世界里的实体 ID/UUID 继承旧状态。
     */
    public static void clearClient() {
        CLIENT_ACTIVE.clear();
    }

    /**
     * 服务端关闭时清空内存状态。
     */
    public static void clearServer() {
        SERVER_ACTIVE.clear();
    }

    /**
     * 进入世界、重生、传送或跨维度后重新给予/刷新五分钟护盾。
     */
    public static void activate(ServerPlayer player) {
        if (player == null) {
            return;
        }
        long now = player.serverLevel().getGameTime();
        State previous = SERVER_ACTIVE.get(player.getUUID());
        boolean originallyInvulnerable = previous == null
                ? player.isInvulnerable() : previous.originallyInvulnerable;
        boolean repeatedSameTick = previous != null && previous.lastActivationTick == now;

        SERVER_ACTIVE.put(player.getUUID(),
                new State(DURATION_TICKS, player.getX(), player.getY(), player.getZ(),
                        originallyInvulnerable, now));
        // 使用实体自身的无敌标记；不改碰撞箱、不改玩家能力，关闭时恢复进入护盾前的值。
        player.setInvulnerable(true);

        if (repeatedSameTick) {
            return;
        }
        PacketDistributor.sendToAllPlayers(new MagicShieldPayload(player.getUUID(), true));
        player.displayClientMessage(
                Component.translatable("message.meknh_core.shield.appear")
                        .withStyle(ChatFormatting.LIGHT_PURPLE), false);
        evictMobTargets(player);
    }

    /**
     * 结束护盾；{@code announce} 为 {@code true} 时向该玩家发送红色消失提示。
     */
    public static void deactivate(ServerPlayer player, boolean announce) {
        if (player == null) {
            return;
        }
        State state = SERVER_ACTIVE.remove(player.getUUID());
        if (state == null) {
            return;
        }
        player.setInvulnerable(state.originallyInvulnerable);
        PacketDistributor.sendToAllPlayers(new MagicShieldPayload(player.getUUID(), false));
        if (announce) {
            player.displayClientMessage(
                    Component.translatable("message.meknh_core.shield.disappear")
                            .withStyle(ChatFormatting.RED), false);
        }
    }

    /**
     * 服务端每 tick 推进护盾计时与移动距离。
     */
    public static void tick(ServerPlayer player) {
        State state = SERVER_ACTIVE.get(player.getUUID());
        if (state == null) {
            return;
        }
        if (player.isDeadOrDying()) {
            deactivate(player, false);
            return;
        }
        if (--state.remainingTicks <= 0) {
            deactivate(player, true);
            return;
        }

        double dx = player.getX() - state.lastX;
        double dy = player.getY() - state.lastY;
        double dz = player.getZ() - state.lastZ;
        state.lastX = player.getX();
        state.lastY = player.getY();
        state.lastZ = player.getZ();
        state.travelled += Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (reachedMovementLimit(state.travelled)) {
            deactivate(player, true);
        }
    }

    /**
     * 累计移动是否已达到结束护盾的距离。
     */
    public static boolean reachedMovementLimit(double travelled) {
        return travelled >= MOVE_DISTANCE;
    }

    /**
     * 清掉已经以该玩家为目标的生物，防止进入世界/传送前就锁定的目标继续追踪。
     */
    private static void evictMobTargets(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        for (Entity entity : level.getAllEntities()) {
            if (!(entity instanceof Mob mob)) {
                continue;
            }
            if (mob.getTarget() == player) {
                mob.setTarget(null);
            }
            mob.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET)
                    .filter(target -> target == player)
                    .ifPresent(target -> mob.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET));
            if (mob.getLastHurtByMob() == player) {
                mob.setLastHurtByMob(null);
            }
        }
    }

    /**
     * 供统一拦截层判断：实体是否为“对其他选择者不可选中”的护盾玩家。
     */
    public static boolean blocksExternalSelection(Entity target, Entity selector) {
        return target != selector && target instanceof LivingEntity && isActive(target);
    }
}
