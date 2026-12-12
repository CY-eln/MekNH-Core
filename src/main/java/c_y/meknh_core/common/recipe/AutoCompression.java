package c_y.meknh_core.common.recipe;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.api.recipe.AutoCompressionRecipe;
import c_y.meknh_core.api.recipe.MachineIngredient;
import c_y.meknh_core.api.recipe.MachineProduct;
import c_y.meknh_core.api.recipe.MachineRecipe;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CraftingRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;

/**
 * 把手搓的「4/9 合 1 压缩」和「1 拆 4/9 解压」配方自动换成机器配方。
 *
 * <p>哪些规模、交给哪台机器、电耗/时间、黑白名单，全部由
 * {@link AutoCompressionRecipe}（{@code meknh_core:auto_compression} 配置 JSON）决定：</p>
 *
 * <ul>
 *     <li>{@code counts} + {@code machine}：压缩方向（4 = 2×2，9 = 3×3）；</li>
 *     <li>{@code decompress}：解压规则列表，{@code output} 命中（物品 id 或标签）就交给对应机器，
 *         例如 {@code #c:ingots} → 锻造锤、{@code #c:nuggets} → 研磨机；</li>
 *     <li>黑白名单按方向 + 输入/输出分成四组：{@code input}（压缩的材料）、{@code output}（压出的方块）、
 *         {@code decompress_input}（被拆的方块）、{@code decompress_output}（拆出的材料）；</li>
 *     <li>机器已有同样输入输出的配方时只移除手搓，没有就按配置参数合成一条。</li>
 * </ul>
 */
public final class AutoCompression {

    private AutoCompression() {
    }

    public static List<RecipeHolder<?>> process(Iterable<RecipeHolder<?>> recipes) {
        List<RecipeHolder<?>> input = new ArrayList<>();
        for (RecipeHolder<?> holder : recipes) {
            input.add(holder);
        }
        List<AutoCompressionRecipe> configs = new ArrayList<>();
        for (RecipeHolder<?> holder : input) {
            if (holder.value() instanceof AutoCompressionRecipe config) {
                configs.add(config);
            }
        }
        if (configs.isEmpty()) {
            return input;
        }

        Set<ResourceLocation> usedIds = new HashSet<>();
        Map<ResourceLocation, List<MachineRecipe>> machineRecipes = new HashMap<>();
        // 反向配方（1 个块 → 4/9 个材料）用于确认压缩目标，避免误伤 2×2 工作台这类功能配方
        Map<Item, Set<Item>> decompression = new HashMap<>();

        for (RecipeHolder<?> holder : input) {
            usedIds.add(holder.id());
            if (holder.value() instanceof AutoCompressionRecipe) {
                continue;
            }
            if (holder.value() instanceof MachineRecipe machine) {
                if (machine.auto()) {
                    for (RecipeHolder<MachineRecipe> expanded : AutoRecipeGenerator.expand(holder.id(), machine)) {
                        machineRecipes.computeIfAbsent(expanded.value().machine(), key -> new ArrayList<>())
                                .add(expanded.value());
                    }
                } else {
                    machineRecipes.computeIfAbsent(machine.machine(), key -> new ArrayList<>()).add(machine);
                }
            }
            if (holder.value() instanceof ShapelessRecipe shapeless && shapeless.getIngredients().size() == 1) {
                ItemStack out = shapeless.getResultItem(RegistryAccess.EMPTY);
                if (out.getCount() == 4 || out.getCount() == 9) {
                    Set<Item> from = new HashSet<>();
                    for (ItemStack stack : shapeless.getIngredients().get(0).getItems()) {
                        from.add(stack.getItem());
                    }
                    decompression.computeIfAbsent(out.getItem(), key -> new HashSet<>()).addAll(from);
                }
            }
        }

        List<RecipeHolder<?>> kept = new ArrayList<>();
        int disabled = 0;
        int decompressedDisabled = 0;
        int synthesized = 0;

        // 先识别所有压缩配方，用来判断某条解压配方是不是它的逆配方（避免把原木→木板当成解压）
        Map<RecipeHolder<?>, Compression> compressionByHolder = new HashMap<>();
        Map<Item, Set<Item>> reverseBlocks = new HashMap<>();
        for (RecipeHolder<?> holder : input) {
            if (holder.value() instanceof AutoCompressionRecipe || holder.value() instanceof MachineRecipe) {
                continue;
            }
            Compression compression = detectCompression(holder, decompression);
            if (compression != null) {
                compressionByHolder.put(holder, compression);
                for (Item item : compression.items()) {
                    reverseBlocks.computeIfAbsent(item, key -> new HashSet<>()).add(compression.result().getItem());
                }
            }
        }

        // 由压缩关系补全机器解压配方：即使没有对应的手搓反配方（石英块、紫水晶块等），也能在机器里拆
        for (Compression compression : compressionByHolder.values()) {
            AppliedDecompress applied = applyDecompressForCompression(configs, compression);
            if (applied == null || applied.inputItems().isEmpty()) {
                continue;
            }
            Item block = compression.result().getItem();
            Item material = applied.inputItems().get(0);
            if (coveredPair(machineRecipes, applied.rule().machine(), List.of(block), material)) {
                continue;
            }
            ResourceLocation id = decompressionId(applied.rule().machine(), material, usedIds);
            usedIds.add(id);
            MachineRecipe recipe = new MachineRecipe(
                    applied.rule().machine(),
                    applied.rule().level(),
                    applied.rule().time(),
                    applied.rule().energy(),
                    List.of(new MachineIngredient.Item(Ingredient.of(block), 1)),
                    List.of(new MachineProduct.ItemProduct(
                            BuiltInRegistries.ITEM.getKey(material), compression.count(), 1.0D)),
                    List.of()
            );
            kept.add(new RecipeHolder<>(id, recipe));
            machineRecipes.computeIfAbsent(recipe.machine(), key -> new ArrayList<>()).add(recipe);
            synthesized++;
        }

        for (RecipeHolder<?> holder : input) {
            if (holder.value() instanceof AutoCompressionRecipe) {
                // 配置文件本身不是可合成配方，消费掉不再留在配方表里
                continue;
            }
            Decompress decompress = detectDecompress(holder);
            if (decompress != null) {
                AppliedDecompress applied = applyDecompress(configs, decompress, reverseBlocks);
                if (applied == null) {
                    // 黑名单只拦机器配方：手搓解压照旧保留（能手动压，就该能手动拆）。
                    kept.add(holder);
                    continue;
                }
                disabled++;
                decompressedDisabled++;
                if (!coveredPair(machineRecipes, applied.rule().machine(), applied.inputItems(),
                        decompress.result().getItem())) {
                    ResourceLocation id = decompressionId(applied.rule().machine(),
                            decompress.result().getItem(), usedIds);
                    usedIds.add(id);
                    MachineRecipe recipe = synthesizeDecompress(applied);
                    kept.add(new RecipeHolder<>(id, recipe));
                    machineRecipes.computeIfAbsent(recipe.machine(), key -> new ArrayList<>()).add(recipe);
                    synthesized++;
                }
                continue;
            }

            Compression compression = compressionByHolder.get(holder);
            if (compression == null) {
                kept.add(holder);
                continue;
            }
            AppliedCompression applied = applyCompression(configs, compression);
            if (applied == null) {
                kept.add(holder);
                continue;
            }
            disabled++;
            if (coveredOutput(machineRecipes, applied.config().machine(), compression.result().getItem())) {
                continue;
            }
            ResourceLocation id = compressionId(compression, usedIds);
            usedIds.add(id);
            MachineRecipe recipe = synthesizeCompression(applied, compression);
            kept.add(new RecipeHolder<>(id, recipe));
            machineRecipes.computeIfAbsent(recipe.machine(), key -> new ArrayList<>()).add(recipe);
            synthesized++;
        }

        if (disabled > 0) {
            MekNHCore.LOGGER.info(
                    "Auto compression: disabled {} handcraft recipe(s) ({} decompression), synthesized {} machine recipe(s)",
                    disabled, decompressedDisabled, synthesized);
        }
        return kept;
    }

    // ------------------------------------------------------------------ 压缩

    private static AppliedCompression applyCompression(List<AutoCompressionRecipe> configs, Compression compression) {
        for (AutoCompressionRecipe config : configs) {
            if (!config.counts().contains(compression.count())) {
                continue;
            }
            // 压缩方向：input = 送进去的材料，output = 压出来的方块。
            if (filterAllowed(config.output().blacklist(), List.of(compression.result().getItem())).isEmpty()) {
                // 产物被 output 黑名单排除
                continue;
            }
            List<Item> allowed = filterAllowed(config.input().blacklist(), compression.items());
            if (allowed.isEmpty()) {
                continue;
            }
            if (!whitelistMatches(config.input().whitelist(), compression.items())) {
                continue;
            }
            if (!whitelistMatches(config.output().whitelist(), List.of(compression.result().getItem()))) {
                continue;
            }
            if (config.input().whitelist().isEmpty() && config.output().whitelist().isEmpty()
                    && !compression.storageLike()) {
                // 两份白名单都没写时才用“存储块/可拆回/建筑分类”兜底，避免误伤工作台这类 2×2 配方
                continue;
            }
            return new AppliedCompression(config, ingredientOf(allowed, compression), allowed);
        }
        return null;
    }

    private static Compression detectCompression(RecipeHolder<?> holder, Map<Item, Set<Item>> decompression) {
        if (holder.value().getType() != RecipeType.CRAFTING) {
            return null;
        }
        Ingredient ingredient;
        ItemStack result;
        int count;
        if (holder.value() instanceof ShapedRecipe shaped) {
            if (shaped.getWidth() != shaped.getHeight() || (shaped.getWidth() != 2 && shaped.getWidth() != 3)) {
                return null;
            }
            count = shaped.getWidth() * shaped.getHeight();
            List<Ingredient> ingredients = shaped.getIngredients();
            if (ingredients.size() != count || !sameIngredients(ingredients)) {
                return null;
            }
            ingredient = ingredients.get(0);
            result = shaped.getResultItem(RegistryAccess.EMPTY);
        } else if (holder.value() instanceof ShapelessRecipe shapeless) {
            List<Ingredient> ingredients = shapeless.getIngredients();
            count = ingredients.size();
            if ((count != 4 && count != 9) || !sameIngredients(ingredients)) {
                return null;
            }
            ingredient = ingredients.get(0);
            result = shapeless.getResultItem(RegistryAccess.EMPTY);
        } else {
            return null;
        }
        ItemStack[] stacks = ingredient.getItems();
        if (stacks.length == 0 || result.isEmpty() || result.getCount() != 1) {
            return null;
        }
        Set<Item> items = new LinkedHashSet<>();
        for (ItemStack stack : stacks) {
            items.add(stack.getItem());
        }
        if (items.contains(result.getItem())) {
            return null;
        }
        boolean building = holder.value() instanceof CraftingRecipe crafting
                && crafting.category() == CraftingBookCategory.BUILDING;
        boolean storageLike = building || isCompressionTarget(result.getItem(), items, decompression);
        return new Compression(ingredient, List.copyOf(items), result, count, storageLike);
    }

    private static MachineRecipe synthesizeCompression(AppliedCompression applied, Compression compression) {
        AutoCompressionRecipe config = applied.config();
        return new MachineRecipe(
                config.machine(),
                config.level(),
                config.time(),
                config.energy(),
                List.of(new MachineIngredient.Item(applied.ingredient(), compression.count())),
                List.of(new MachineProduct.ItemProduct(
                        BuiltInRegistries.ITEM.getKey(compression.result().getItem()), 1, 1.0D)),
                List.of()
        );
    }

    // ------------------------------------------------------------------ 解压

    private static Decompress detectDecompress(RecipeHolder<?> holder) {
        if (holder.value().getType() != RecipeType.CRAFTING
                || !(holder.value() instanceof ShapelessRecipe shapeless)
                || shapeless.getIngredients().size() != 1) {
            return null;
        }
        ItemStack result = shapeless.getResultItem(RegistryAccess.EMPTY);
        if (result.isEmpty() || (result.getCount() != 4 && result.getCount() != 9)) {
            return null;
        }
        Set<Item> inputs = new LinkedHashSet<>();
        for (ItemStack stack : shapeless.getIngredients().get(0).getItems()) {
            inputs.add(stack.getItem());
        }
        if (inputs.isEmpty() || inputs.contains(result.getItem())) {
            return null;
        }
        return new Decompress(shapeless.getIngredients().get(0), List.copyOf(inputs), result);
    }

    private static AppliedDecompress applyDecompress(List<AutoCompressionRecipe> configs, Decompress decompress,
                                                     Map<Item, Set<Item>> reverseBlocks) {
        for (AutoCompressionRecipe config : configs) {
            if (!config.counts().contains(decompress.result().getCount())) {
                // 4 合一的解压配置不接管 9 合一的解压，反之亦然
                continue;
            }
            for (AutoCompressionRecipe.DecompressRule rule : config.decompress()) {
                if (!matchesOutput(rule.output(), decompress.result().getItem())) {
                    continue;
                }
                if (isWildcard(rule.output()) && !isReverseOfCompression(decompress, reverseBlocks)) {
                    // 通配规则只接管“确实是某条压缩配方逆配方”的解压，避免原木→木板之类被误删
                    continue;
                }
                // 解压方向：input = 被拆的方块，output = 拆出来的材料。
                List<Item> material = List.of(decompress.result().getItem());
                // 材料被压缩黑名单点名 → 机器侧也不接管（手搓解压照旧保留）。
                if (filterAllowed(config.input().blacklist(), material).isEmpty()) {
                    continue;
                }
                if (filterAllowed(config.decompressOutput().blacklist(), material).isEmpty()) {
                    continue;
                }
                if (!whitelistMatches(config.decompressOutput().whitelist(), material)) {
                    continue;
                }
                List<Item> allowed = filterAllowed(config.decompressInput().blacklist(), decompress.items());
                if (allowed.isEmpty()) {
                    continue;
                }
                if (!whitelistMatches(config.decompressInput().whitelist(), decompress.items())) {
                    continue;
                }
                return new AppliedDecompress(rule, config, allowed, decompress.result());
            }
        }
        return null;
    }

    private static boolean isReverseOfCompression(Decompress decompress, Map<Item, Set<Item>> reverseBlocks) {
        Set<Item> blocks = reverseBlocks.get(decompress.result().getItem());
        if (blocks == null) {
            return false;
        }
        for (Item input : decompress.items()) {
            if (blocks.contains(input)) {
                return true;
            }
        }
        return false;
    }

    private static MachineRecipe synthesizeDecompress(AppliedDecompress applied) {
        AutoCompressionRecipe.DecompressRule rule = applied.rule();
        ItemStack result = applied.result();
        return new MachineRecipe(
                rule.machine(),
                rule.level(),
                rule.time(),
                rule.energy(),
                List.of(new MachineIngredient.Item(ingredientOf(applied.inputItems()), 1)),
                List.of(new MachineProduct.ItemProduct(
                        BuiltInRegistries.ITEM.getKey(result.getItem()), result.getCount(), 1.0D)),
                List.of()
        );
    }

    // ------------------------------------------------------------------ 工具

    private static boolean matchesOutput(ResourceLocation output, Item item) {
        if (isWildcard(output)) {
            return true;
        }
        if (output.equals(BuiltInRegistries.ITEM.getKey(item))) {
            return true;
        }
        for (TagKey<Item> tag : BuiltInRegistries.ITEM.wrapAsHolder(item).tags().toList()) {
            if (tag.location().equals(output)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isWildcard(ResourceLocation output) {
        // 配置里写 "output": "meknh_core:any" 表示任意输出（只接管压缩配方的逆配方）
        return output.equals(MekNHCore.rl("any"));
    }

    private static boolean isCompressionTarget(Item result, Set<Item> inputs, Map<Item, Set<Item>> decompression) {
        for (TagKey<Item> tag : BuiltInRegistries.ITEM.wrapAsHolder(result).tags().toList()) {
            if (tag.location().getPath().startsWith("storage_blocks")) {
                return true;
            }
        }
        Set<Item> from = decompression.get(result);
        if (from == null) {
            return false;
        }
        for (Item input : inputs) {
            if (from.contains(input)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 九个格子算不算「同一种材料」。
     *
     * <p>严格相等不够用：Mekanism 自己的粒→锭配方写成「8 格 {@code #c:nuggets/steel} + 1 格
     * {@code mekanism:nugget_steel}」，一旦该材料标签里收了第二个模组的粒（本整合包里钢、银都是
     * 这样），中间那格就和其它格子的物品集合不同，配方会被漏掉。这里放宽成「互相包含」：
     * 标签和它的某个成员视为同一种材料，但两个不相关的物品集合仍然不匹配。</p>
     */
    private static boolean sameIngredients(List<Ingredient> ingredients) {
        Set<Item> first = null;
        for (Ingredient ingredient : ingredients) {
            Set<Item> items = itemsOf(ingredient);
            if (items.isEmpty()) {
                return false;
            }
            if (first == null) {
                first = items;
            } else if (!items.equals(first) && !items.containsAll(first) && !first.containsAll(items)) {
                return false;
            }
        }
        return first != null;
    }

    private static Set<Item> itemsOf(Ingredient ingredient) {
        Set<Item> items = new HashSet<>();
        for (ItemStack stack : ingredient.getItems()) {
            items.add(stack.getItem());
        }
        return items;
    }

    private static List<Item> filterAllowed(List<ResourceLocation> blacklist, List<Item> items) {
        Set<Item> excluded = filterItems(blacklist);
        List<Item> allowed = new ArrayList<>();
        for (Item item : items) {
            if (!excluded.contains(item)) {
                allowed.add(item);
            }
        }
        return allowed;
    }

    private static boolean whitelistMatches(List<ResourceLocation> whitelistIds, List<Item> items) {
        if (whitelistIds.isEmpty()) {
            return true;
        }
        Set<Item> whitelist = filterItems(whitelistIds);
        for (Item item : items) {
            if (whitelist.contains(item)) {
                return true;
            }
        }
        return false;
    }

    private static Ingredient ingredientOf(List<Item> items) {
        return Ingredient.of(items.stream().map(item -> new ItemStack(item, 1)).toArray(ItemStack[]::new));
    }

    private static Ingredient ingredientOf(List<Item> items, Compression compression) {
        if (items.size() == compression.items().size()) {
            return compression.ingredient();
        }
        return ingredientOf(items);
    }

    private static Set<Item> filterItems(List<ResourceLocation> ids) {
        if (ids.isEmpty()) {
            return Set.of();
        }
        Set<Item> items = new HashSet<>();
        for (ResourceLocation id : ids) {
            Item item = BuiltInRegistries.ITEM.get(id);
            if (item != null) {
                items.add(item);
            }
            BuiltInRegistries.ITEM.getTag(TagKey.create(Registries.ITEM, id)).ifPresent(holders -> {
                for (var holder : holders) {
                    items.add(holder.value());
                }
            });
        }
        return items;
    }

    private static boolean coveredOutput(Map<ResourceLocation, List<MachineRecipe>> recipes, ResourceLocation machine,
                                         Item output) {
        for (MachineRecipe recipe : recipes.getOrDefault(machine, List.of())) {
            for (MachineProduct product : recipe.outputs()) {
                if (product instanceof MachineProduct.ItemProduct item
                        && item.id().equals(BuiltInRegistries.ITEM.getKey(output))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean coveredPair(Map<ResourceLocation, List<MachineRecipe>> recipes, ResourceLocation machine,
                                       List<Item> inputs, Item output) {
        for (MachineRecipe recipe : recipes.getOrDefault(machine, List.of())) {
            if (!outputs(recipe, output)) {
                continue;
            }
            for (MachineIngredient ingredient : recipe.inputs()) {
                if (ingredient instanceof MachineIngredient.Item item) {
                    for (ItemStack stack : item.ingredient().getItems()) {
                        if (inputs.contains(stack.getItem())) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static boolean outputs(MachineRecipe recipe, Item output) {
        ResourceLocation id = BuiltInRegistries.ITEM.getKey(output);
        for (MachineProduct product : recipe.outputs()) {
            if (product instanceof MachineProduct.ItemProduct item && item.id().equals(id)) {
                return true;
            }
        }
        return false;
    }

    private static ResourceLocation compressionId(Compression compression, Set<ResourceLocation> usedIds) {
        String base = "machine/compressor/auto_compression/" + inputName(compression.items());
        return uniqueId(base, usedIds);
    }

    /**
     * 没有手搓反配方时，直接按压缩关系找一条解压规则（石英块→4 石英这种）。
     */
    private static AppliedDecompress applyDecompressForCompression(List<AutoCompressionRecipe> configs,
                                                                   Compression compression) {
        for (AutoCompressionRecipe config : configs) {
            if (!config.counts().contains(compression.count())) {
                continue;
            }
            // 先确认这份配置真的接管了这个材料（input 名单）：被排除的材料不该再有反向解压，
            // 否则「压缩被禁了、解压却还在」看起来就像黑名单没生效。
            if (filterAllowed(config.input().blacklist(), compression.items()).isEmpty()) {
                continue;
            }
            if (!whitelistMatches(config.input().whitelist(), compression.items())) {
                continue;
            }
            // 没有手搓反配方时，直接用压缩关系补机器解压：input 是被拆的方块，output 是拆出来的材料。
            if (filterAllowed(config.decompressInput().blacklist(),
                    List.of(compression.result().getItem())).isEmpty()) {
                continue;
            }
            if (!whitelistMatches(config.decompressInput().whitelist(),
                    List.of(compression.result().getItem()))) {
                continue;
            }
            if (filterAllowed(config.decompressOutput().blacklist(), compression.items()).isEmpty()) {
                continue;
            }
            if (!whitelistMatches(config.decompressOutput().whitelist(), compression.items())) {
                continue;
            }
            for (AutoCompressionRecipe.DecompressRule rule : config.decompress()) {
                boolean matches = false;
                for (Item item : compression.items()) {
                    if (matchesOutput(rule.output(), item)) {
                        matches = true;
                        break;
                    }
                }
                if (matches) {
                    // 这里 inputItems 存的是「拆出来的材料」，方块由 result 带出（与上面的合成逻辑一致）。
                    return new AppliedDecompress(rule, config,
                            filterAllowed(config.decompressOutput().blacklist(), compression.items()),
                            compression.result());
                }
            }
        }
        return null;
    }

    private static ResourceLocation decompressionId(ResourceLocation machine, Item result,
                                                    Set<ResourceLocation> usedIds) {
        ResourceLocation item = BuiltInRegistries.ITEM.getKey(result);
        return uniqueId("machine/" + machine.getPath() + "/auto_decompression/" + item.getPath(), usedIds);
    }

    private static ResourceLocation uniqueId(String base, Set<ResourceLocation> usedIds) {
        ResourceLocation id = MekNHCore.rl(base);
        int suffix = 2;
        while (usedIds.contains(id)) {
            id = MekNHCore.rl(base + "_" + suffix++);
        }
        return id;
    }

    private static String inputName(List<Item> items) {
        TreeMap<String, Item> names = new TreeMap<>();
        for (Item item : items) {
            names.putIfAbsent(BuiltInRegistries.ITEM.getKey(item).getPath(), item);
        }
        return names.isEmpty() ? "unknown" : names.firstKey();
    }

    private record Compression(Ingredient ingredient, List<Item> items, ItemStack result, int count,
                               boolean storageLike) {
    }

    private record Decompress(Ingredient ingredient, List<Item> items, ItemStack result) {
    }

    private record AppliedCompression(AutoCompressionRecipe config, Ingredient ingredient, List<Item> items) {
    }

    private record AppliedDecompress(AutoCompressionRecipe.DecompressRule rule, AutoCompressionRecipe config,
                                     List<Item> inputItems, ItemStack result) {
    }
}
