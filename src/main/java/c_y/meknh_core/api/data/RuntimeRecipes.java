package c_y.meknh_core.api.data;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.api.multiblock.MultiblockPartType;
import c_y.meknh_core.api.multiblock.MultiblockRegistration;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;

/**
 * 运行时生成仓室的「输入 ↔ 输出」无序转换配方。
 *
 * <p>仓室是「功能 × 等级」批量注册出来的，逐个手写转换配方必漏；这里在运行时按注册结果
 * 直接生成 {@code data/meknh_core/recipe/convert/...}，和工作台里其它配方一样生效。</p>
 *
 * <p>转换规则（1 个物品 → 1 个物品，无序合成）：</p>
 * <ul>
 *     <li><b>只认同一种仓室</b>：物品总线 ↔ 物品总线、流体仓 ↔ 流体仓、能源仓 ↔ 能源仓、
 *     蒸汽总线 ↔ 蒸汽总线；不同功能之间不互转（避免「一个物品总线便宜就全用物品总线」的白嫖）；</li>
 *     <li><b>只认同一个等级</b>：ULV 只和 ULV 转，LV 只和 LV 转，不跨级；</li>
 *     <li>4A / 16A 能源仓不参与：它们是同级加粗版本，混进来就等于 2A 白嫖 16A。</li>
 * </ul>
 */
public final class RuntimeRecipes {

    private static final Logger LOGGER = LogUtils.getLogger();

    /**
     * 基础能源仓的安培数；其它安培是加粗版本，不参与转换。
     */
    private static final int BASE_AMP = 2;

    private RuntimeRecipes() {
    }

    /**
     * 生成全部转换配方。
     *
     * @return 资源路径 → 文件内容
     */
    public static Map<ResourceLocation, byte[]> build() {
        // 分组键："<电压>/<功能族>"，例如 "lv/item"、"ulv/steam_item"。
        Map<String, List<MultiblockRegistration.PartBlockInfo>> groups = new LinkedHashMap<>();
        for (MultiblockRegistration.PartBlockInfo part : MultiblockRegistration.partBlockInfos()) {
            if (part.amp() != BASE_AMP) {
                continue;
            }
            String family = family(part.type());
            if (family == null) {
                continue;
            }
            if (!BuiltInRegistries.ITEM.containsKey(part.id())) {
                continue;
            }
            String key = part.level().voltage().getSerializedName() + "/" + family;
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(part);
        }

        Map<ResourceLocation, byte[]> resources = new LinkedHashMap<>();
        int count = 0;
        for (Map.Entry<String, List<MultiblockRegistration.PartBlockInfo>> entry : groups.entrySet()) {
            List<MultiblockRegistration.PartBlockInfo> members = entry.getValue();
            // 一个功能族在同一等级只有输入/输出两个成员；只有一个就没什么可转的。
            if (members.size() < 2) {
                continue;
            }
            for (MultiblockRegistration.PartBlockInfo from : members) {
                for (MultiblockRegistration.PartBlockInfo to : members) {
                    if (from.id().equals(to.id())) {
                        continue;
                    }
                    String path = "recipe/convert/" + entry.getKey() + "/"
                            + from.id().getPath() + "_to_" + to.id().getPath();
                    resources.put(MekNHCore.rl(path), conversion(from.id(), to.id()).toString()
                            .getBytes(StandardCharsets.UTF_8));
                    count++;
                }
            }
        }
        if (count > 0) {
            LOGGER.info("Generated {} hatch conversion recipe(s)", count);
        }
        return resources;
    }

    /**
     * 仓室功能族：只有同族之间才允许输入/输出互转。
     *
     * @return 族名；不参与转换的类型返回 {@code null}
     */
    private static String family(MultiblockPartType type) {
        return switch (type) {
            case ITEM_INPUT, ITEM_OUTPUT -> "item_bus";
            case FLUID_INPUT, FLUID_OUTPUT -> "fluid_hatch";
            case ENERGY_INPUT, ENERGY_OUTPUT -> "energy_hatch";
            case STEAM_ITEM_INPUT, STEAM_ITEM_OUTPUT -> "steam_item_bus";
            // 蒸汽输入仓是蒸汽多方块唯一的能源仓，没有对应的「输出」版本。
            case STEAM_INPUT, PUMP_HATCH, COKE_OVEN_HATCH -> null;
        };
    }

    /**
     * 一条「A → B」的无序转换配方。
     */
    private static JsonObject conversion(ResourceLocation from, ResourceLocation to) {
        JsonObject root = new JsonObject();
        root.addProperty("type", "minecraft:crafting_shapeless");
        root.addProperty("category", "misc");
        // 配方书里归到一组，避免把书翻成几十页。
        root.addProperty("group", MekNHCore.MODID + ":hatch_conversion");
        JsonArray ingredients = new JsonArray();
        JsonObject ingredient = new JsonObject();
        ingredient.addProperty("item", from.toString());
        ingredients.add(ingredient);
        root.add("ingredients", ingredients);
        JsonObject result = new JsonObject();
        result.addProperty("id", to.toString());
        result.addProperty("count", 1);
        root.add("result", result);
        return root;
    }
}
