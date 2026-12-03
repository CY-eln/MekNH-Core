package c_y.meknh_core.common.recipe;

import c_y.meknh_core.api.recipe.MachineIngredient;
import c_y.meknh_core.api.recipe.MachineProduct;
import c_y.meknh_core.api.recipe.MachineRecipe;
import c_y.meknh_core.common.data.voltage.VoltageTier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;

/**
 * {@code "auto": true} 配方的展开器：把「标签 → 标签」模板按材料批量生成具体配方。
 *
 * <p>以铁砧锤为例，模板写 {@code c:ingots → c:plates}：</p>
 * <ol>
 *     <li>扫一遍物品注册表，收集所有形如 {@code c:ingots/<材料>} 的标签（只有真的挂着物品的才算）；</li>
 *     <li>为每个材料找 {@code c:plates/<材料>} 标签，标签不存在或为空就跳过（「不存在的物品跳过」）；</li>
 *     <li>生成一条配方：输入 {@code c:ingots/<材料>} 里的任一物品 × 数量，输出该材料板 × 数量。</li>
 * </ol>
 *
 * <p>输出标签里有多个物品时（多个模组都往同一个标签塞板），按注册名排序取第一个，
 * 保证客户端与服务端、不同存档之间结果一致。</p>
 *
 * <p>模板还可以按材料标签做筛选和单标签覆盖：{@code whitelist}（非空时只展开列出的标签）、
 * {@code blacklist}（跳过列出的标签）、{@code tag_energy}（单个材料标签的时长/电流/电压）。</p>
 *
 * <p>结果按 {@link net.minecraft.world.item.crafting.RecipeManager} 缓存，{@code /reload} 后重建。</p>
 */
public final class AutoRecipeGenerator {

    private AutoRecipeGenerator() {
    }

    /**
     * 展开一条自动配方模板；不是模板时返回空列表。
     *
     * @param templateId 模板自身的配方 ID（用于给生成配方取唯一 ID；同一台机器可以有多条模板）
     */
    public static List<RecipeHolder<MachineRecipe>> expand(ResourceLocation templateId, MachineRecipe template) {
        if (!template.auto()) {
            return List.of();
        }
        // 构造阶段已经校验过：自动配方有且只有一个标签输入、一个标签输出。
        MachineIngredient.Tag input = (MachineIngredient.Tag)template.inputs().get(0);
        MachineProduct.TagProduct output = (MachineProduct.TagProduct)template.outputs().get(0);

        List<RecipeHolder<MachineRecipe>> generated = new ArrayList<>();
        // 黑名单既可以是材料标签（c:gems/quartz），也可以是物品 id 或物品标签（#ae2:all_quartz）。
        // 后两种按“从材料物品集合里剔除”处理，剔空就不生成配方。
        Set<Item> excludedItems = excludedItems(template.blacklist());
        for (Map.Entry<String, TagKey<Item>> entry : inputMaterials(input.tagKey()).entrySet()) {
            String material = entry.getKey();
            ResourceLocation materialTag = entry.getValue().location();
            // 黑白名单按材料标签（c:ingots/iron 这种）筛选。
            if (!template.whitelist().isEmpty() && !template.whitelist().contains(materialTag)) {
                continue;
            }
            if (template.blacklist().contains(materialTag)) {
                continue;
            }
            List<Item> ingredients = itemsOf(entry.getValue());
            if (ingredients.isEmpty()) {
                continue;
            }
            if (!excludedItems.isEmpty()) {
                List<Item> filtered = new ArrayList<>(ingredients);
                filtered.removeIf(excludedItems::contains);
                if (filtered.isEmpty()) {
                    // 这个材料的物品被黑名单剔空了，整条材料跳过。
                    continue;
                }
                ingredients = filtered;
            }
            Item result = firstItemOfSibling(output.tagKey(), material);
            if (result == null) {
                // 这个材料没有对应的板：跳过，不生成空配方。
                continue;
            }
            Ingredient ingredient = Ingredient.of(ingredients.stream()
                    .map(item -> new ItemStack(item, 1))
                    .toArray(ItemStack[]::new));
            // 单个材料标签可以覆盖时长、电流与电压等级，没写的沿用模板值（energy 为 -1 表示用机器默认值）。
            MachineRecipe.TagEnergy override = template.tagEnergy().get(materialTag);
            double energy = override == null || override.energy() < 0.0D ? template.energy() : override.energy();
            VoltageTier level = override == null || override.level() == null ? template.level() : override.level();
            int time = override == null || override.time() < 0 ? template.time() : override.time();
            MachineRecipe recipe = new MachineRecipe(
                    template.machine(),
                    level,
                    time,
                    energy,
                    List.of(new MachineIngredient.Item(ingredient, input.count())),
                    List.of(new MachineProduct.ItemProduct(BuiltInRegistries.ITEM.getKey(result), output.count(), output.chance())),
                    template.extraTypes()
            );
            generated.add(new RecipeHolder<>(recipeId(templateId, material), recipe));
        }
        return generated;
    }

    /**
     * 输入标签下的具体材料标签：{@code c:ingots} → {@code iron → c:ingots/iron, tin → c:ingots/tin, ...}。
     *
     * <p>直接扫物品反查标签，比枚举全部标签更省事，而且天然只包含「真的挂着物品」的标签。
     * 如果声明的标签本身就是一个具体标签（没有子标签），把它自己当作唯一材料。</p>
     */
    private static Map<String, TagKey<Item>> inputMaterials(TagKey<Item> prefix) {
        ResourceLocation prefixId = prefix.location();
        String namespace = prefixId.getNamespace();
        String path = prefixId.getPath();
        Map<String, TagKey<Item>> found = new TreeMap<>();
        for (Item item : BuiltInRegistries.ITEM) {
            for (TagKey<Item> tag : BuiltInRegistries.ITEM.wrapAsHolder(item).tags().toList()) {
                ResourceLocation id = tag.location();
                if (!id.getNamespace().equals(namespace) || !id.getPath().startsWith(path + "/")) {
                    continue;
                }
                found.putIfAbsent(id.getPath().substring(path.length() + 1), tag);
            }
        }
        if (found.isEmpty()) {
            found.put(path.substring(path.lastIndexOf('/') + 1), prefix);
        }
        return found;
    }

    /**
     * 把黑名单里的「物品 id」和「物品标签」展开成物品集合；材料标签形式的条目由调用处直接比较。
     */
    private static Set<Item> excludedItems(List<ResourceLocation> blacklist) {
        if (blacklist.isEmpty()) {
            return Set.of();
        }
        Set<Item> excluded = new HashSet<>();
        for (ResourceLocation id : blacklist) {
            Item item = BuiltInRegistries.ITEM.get(id);
            if (item != null && item != Items.AIR) {
                excluded.add(item);
            }
            BuiltInRegistries.ITEM.getTag(TagKey.create(Registries.ITEM, id)).ifPresent(holders -> {
                for (Holder<Item> holder : holders) {
                    excluded.add(holder.value());
                }
            });
        }
        return excluded;
    }

    /**
     * 输出标签里属于指定材料的物品，按注册名排序（保证确定性）。
     */
    private static List<Item> itemsOf(TagKey<Item> tag) {
        return BuiltInRegistries.ITEM.getTag(tag)
                .map(holders -> {
                    List<Item> items = new ArrayList<>();
                    for (Holder<Item> holder : holders) {
                        Item item = holder.value();
                        if (!items.contains(item)) {
                            items.add(item);
                        }
                    }
                    items.sort(Comparator.comparing(item -> BuiltInRegistries.ITEM.getKey(item).toString()));
                    return items;
                })
                .orElse(List.of());
    }

    /**
     * 输出总标签（{@code c:plates}）+ 材料名 → 具体标签（{@code c:plates/iron}）+ 第一个物品。
     */
    private static Item firstItemOfSibling(TagKey<Item> outputPrefix, String material) {
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(
                outputPrefix.location().getNamespace(),
                outputPrefix.location().getPath() + "/" + material
        );
        List<Item> items = itemsOf(TagKey.create(Registries.ITEM, id));
        return items.isEmpty() ? null : items.get(0);
    }

    /**
     * 生成配方的注册 ID：模板路径 + 材料名，例如模板
     * {@code meknh_core:forge_hammer/plate/auto_plate} → {@code meknh_core:forge_hammer/plate/auto_plate/iron}。
     *
     * <p>用模板路径而不是机器 ID，保证同一台机器有多条 auto 模板（锤子：块→锭 / 锭→板）时 ID 不冲突。</p>
     */
    private static ResourceLocation recipeId(ResourceLocation templateId, String material) {
        return ResourceLocation.fromNamespaceAndPath(
                templateId.getNamespace(), templateId.getPath() + "/" + material.replace('/', '_'));
    }
}
