package c_y.meknh_core.common.network;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.common.shield.MagicShield;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * 把某个玩家的魔法护盾开关同步给所有客户端，供 {@code Entity#isPickable} 做射线过滤。
 */
public record MagicShieldPayload(UUID playerId, boolean active) implements CustomPacketPayload {

    public static final Type<MagicShieldPayload> TYPE = new Type<>(MekNHCore.rl("magic_shield"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MagicShieldPayload> STREAM_CODEC =
            StreamCodec.composite(
                    UUIDUtil.STREAM_CODEC, MagicShieldPayload::playerId,
                    ByteBufCodecs.BOOL, MagicShieldPayload::active,
                    MagicShieldPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(MagicShieldPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> MagicShield.setClientActive(payload.playerId(), payload.active()));
    }
}
