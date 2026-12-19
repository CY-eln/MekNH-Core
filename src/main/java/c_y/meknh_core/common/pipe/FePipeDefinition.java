package c_y.meknh_core.common.pipe;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.common.data.voltage.VoltageTier;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.Locale;
import net.minecraft.resources.ResourceLocation;

/**
 * 一根 FE 电缆的数据定义（{@code data/addon/pipe/fe/<id>.json}）。
 *
 * <p>JSON 字段：</p>
 * <pre>{@code
 * {
 *   "id": "copper_cable",      // 可省略；省略时用文件名
 *   "level": "MV",             // 最高可承受电压（ULV/LV/MV/HV/EV/IV）
 *   "Amperage": 2,             // 每 tick 最多几安（1 安 = level 对应的电压那么多 FE）
 *   "loss": 1,                 // 每格线损（FE，每安每格），可省略，默认 1
 *   "textures": "meknh_core:block/pipe/fe/copper_cable" // 可省略，默认按 id 推
 * }
 * }</pre>
 *
 * <p>包模型（对齐格雷）：电缆不存能量，{@code level} 是耐压、{@code Amperage} 是额定电流、
 * {@code loss} 是每格线损。一个能量包 = 电源电压对应的 FE；电源一 tick 最多发
 * {@code Amperage} 个包，沿途每根电缆扣掉自己的线损，剩下的才进机器。</p>
 *
 * @param tier         电缆耐压等级
 * @param amperage     每 tick 最多几安
 * @param lossPerBlock 每格线损（FE / 安 / 格）
 * @param texture      电缆贴图（方块纹理）
 */
public record FePipeDefinition(ResourceLocation id, VoltageTier tier, int amperage, int lossPerBlock,
                               ResourceLocation texture) {

    public static final int DEFAULT_AMPERAGE = 1;
    public static final int DEFAULT_LOSS = 1;
    public static final int MAX_AMPERAGE = 64;
    public static final int MAX_LOSS = 1024;

    public FePipeDefinition {
        if (tier.isSteam()) {
            throw new IllegalArgumentException("FE cable " + id + ": level must not be a steam tier");
        }
        if (amperage < 1 || amperage > MAX_AMPERAGE) {
            throw new IllegalArgumentException("FE cable " + id + ": Amperage must be between 1 and " + MAX_AMPERAGE);
        }
        if (lossPerBlock < 0 || lossPerBlock > MAX_LOSS) {
            throw new IllegalArgumentException("FE cable " + id + ": loss must be between 0 and " + MAX_LOSS);
        }
    }

    public static FePipeDefinition parse(ResourceLocation fileId, JsonObject json) {
        ResourceLocation id = fileId;
        if (json.has("id") && json.get("id").isJsonPrimitive()) {
            String raw = json.get("id").getAsString().trim();
            ResourceLocation parsed = raw.contains(":")
                    ? ResourceLocation.tryParse(raw)
                    : ResourceLocation.tryBuild(fileId.getNamespace(), raw);
            if (parsed == null) {
                throw new IllegalArgumentException("FE cable " + fileId + ": invalid 'id' value '" + raw + "'");
            }
            id = parsed;
        }

        JsonElement levelElement = json.get("level");
        if (levelElement == null || !levelElement.isJsonPrimitive()) {
            throw new IllegalArgumentException("FE cable " + id + ": missing 'level'");
        }
        String levelName = levelElement.getAsString().trim().toUpperCase(Locale.ROOT);
        VoltageTier tier = VoltageTier.find(levelName.toLowerCase(Locale.ROOT));
        if (tier == null) {
            tier = VoltageTier.find(levelName);
        }
        if (tier == null) {
            throw new IllegalArgumentException("FE cable " + id + ": unknown level '" + levelName + "'");
        }

        int amperage = DEFAULT_AMPERAGE;
        JsonElement ampElement = json.has("Amperage") ? json.get("Amperage")
                : json.get("amperage");
        if (ampElement != null && ampElement.isJsonPrimitive()) {
            amperage = ampElement.getAsInt();
        }

        int lossPerBlock = DEFAULT_LOSS;
        JsonElement lossElement = json.has("loss") ? json.get("loss") : json.get("Loss");
        if (lossElement != null && lossElement.isJsonPrimitive()) {
            lossPerBlock = lossElement.getAsInt();
        }

        ResourceLocation texture = id.withPath("block/pipe/fe/" + id.getPath());
        if (json.has("textures") && json.get("textures").isJsonPrimitive()) {
            String raw = json.get("textures").getAsString().trim();
            if (!raw.isEmpty()) {
                ResourceLocation parsed = raw.contains(":")
                        ? ResourceLocation.tryParse(raw)
                        : ResourceLocation.tryBuild(MekNHCore.MODID, raw);
                if (parsed == null) {
                    throw new IllegalArgumentException("FE cable " + id + ": invalid textures value '" + raw + "'");
                }
                texture = parsed;
            }
        }
        return new FePipeDefinition(id, tier, amperage, lossPerBlock, texture);
    }
}
