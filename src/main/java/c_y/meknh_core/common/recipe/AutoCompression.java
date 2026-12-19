package c_y.meknh_core.common.recipe;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.api.machine.MachineRegistration;
import c_y.meknh_core.api.multiblock.MultiblockDefinition;
import c_y.meknh_core.api.multiblock.MultiblockRegistration;
import c_y.meknh_core.api.recipe.AutoCompressionRecipe;
import c_y.meknh_core.api.recipe.AutoCompressionRecipe.Direction;
import c_y.meknh_core.api.recipe.MachineIngredient;
import c_y.meknh_core.api.recipe.MachineProduct;
import c_y.meknh_core.api.recipe.MachineRecipe;
import c_y.meknh_core.common.data.voltage.VoltageTier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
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
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;

/**
 * 自动压缩/解压的机器接管。
 *
 * <p>流程：扫描手搓配方得到压缩/解压候选 → 用 {@link AutoCompressionRecipe} 的规则决定交给哪台机器、
 * 用什么电压/时间/能耗 → 确保目标机器有对应配方（已有则复用，没有则按规则合成）→ 删除手搓配方。</p>
 *
 * <p>不变量：只有确认机器侧存在（或能合成）同输入输出的配方时，才会删除手搓配方；
 * 否则保持手搓并记录告警。配置里的 {@code keep_manual: true} 可以整体退回“只追加、保留手搓”。</p>
 */
public final class AutoCompression {

    private static final int REMOVED = 0;
    private static final int ADDED = 1;
    private static final int SKIPPED = 2;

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

        boolean keepManual = false;
        List<AutoCompressionRecipe.Rule> rawRules = new ArrayList<>();
        for (AutoCompressionRecipe config : configs) {
            keepManual |= config.keepManual();
            rawRules.addAll(config.rules());
        }
        Compiled compiled = Compiled.of(rawRules);

        Set<ResourceLocation> usedIds = new HashSet<>();
        Map<ResourceLocation, List<MachineRecipe>> machineRecipes = new HashMap<>();
        List<MachineRecipe> allMachineRecipes = new ArrayList<>();
        // 手搓反向配方（1 个方块 → 4/9 个材料），用于判断压缩产物是不是“可拆回的存储方块”
        Map<Item, Set<Item>> decompression = new HashMap<>();

        for (RecipeHolder<?> holder : input) {
            usedIds.add(holder.id());
            if (holder.value() instanceof AutoCompressionRecipe) {
                continue;
            }
            if (holder.value() instanceof MachineRecipe machine) {
                if (machine.auto()) {
                    for (RecipeHolder<MachineRecipe> expanded : AutoRecipeGenerator.expand(holder.id(), machine)) {
                        usedIds.add(expanded.id());
                        indexMachineRecipe(machineRecipes, allMachineRecipes, expanded.value());
                    }
                } else {
                    indexMachineRecipe(machineRecipes, allMachineRecipes, machine);
                }
                continue;
            }
            Decompress decompress = detectDecompress(holder);
            if (decompress != null) {
                decompression.computeIfAbsent(decompress.result().getItem(), key -> new HashSet<>())
                        .addAll(decompress.items());
            }
        }

        // 识别压缩候选，并只从“存储方块类”压缩建立反向关系（无白名单时用来避免误伤工作台/羊毛/砂岩等）
        Map<RecipeHolder<?>, Compression> compressions = new HashMap<>();
        Map<Item, Set<Item>> storageReverseBlocks = new HashMap<>();
        for (RecipeHolder<?> holder : input) {
            if (holder.value() instanceof AutoCompressionRecipe || holder.value() instanceof MachineRecipe) {
                continue;
            }
            Compression compression = detectCompression(holder, decompression);
            if (compression == null) {
                continue;
            }
            compressions.put(holder, compression);
            if (compression.storageLike()) {
                for (Item item : compression.items()) {
                    storageReverseBlocks.computeIfAbsent(item, key -> new HashSet<>())
                            .add(compression.result().getItem());
                }
            }
        }

        List<RecipeHolder<?>> kept = new ArrayList<>();
        List<RecipeHolder<?>> synthesized = new ArrayList<>();
        int[] counters = new int[3];
        AutoCompressionRecipe.Direction compress = Direction.COMPRESS;
        AutoCompressionRecipe.Direction decompressDir = Direction.DECOMPRESS;

        // 1. 由压缩关系补全机器解压配方：即使没有手搓反配方（石英块、紫水晶块等），机器也能拆
        List<Map.Entry<RecipeHolder<?>, Compression>> compressionEntries = new ArrayList<>(compressions.entrySet());
        compressionEntries.sort(Comparator.comparing(entry -> entry.getKey().id()));
        for (Map.Entry<RecipeHolder<?>, Compression> entry : compressionEntries) {
            Compression compression = entry.getValue();
            Item block = compression.result().getItem();
            Item material = firstItem(compression.items());
            if (material == null) {
                continue;
            }
            tryTakeover(decompressDir, compression.count(), Ingredient.of(block), List.of(block), 1,
                    material, compression.count(), !compression.storageLike(), false, keepManual, compiled,
                    allMachineRecipes, machineRecipes, synthesized, usedIds, counters);
        }

        // 2. 处理手搓配方：配置条目消费掉；命中的候选在确认机器配方后移除手搓
        for (RecipeHolder<?> holder : input) {
            if (holder.value() instanceof AutoCompressionRecipe) {
                continue;
            }
            Decompress decompress = detectDecompress(holder);
            if (decompress != null) {
                boolean restricted = !isReverseOfCompression(decompress, storageReverseBlocks);
                boolean removed = tryTakeover(decompressDir, decompress.result().getCount(), decompress.ingredient(),
                        decompress.items(), 1, decompress.result().getItem(), decompress.result().getCount(),
                        restricted, true, keepManual, compiled, allMachineRecipes, machineRecipes, synthesized,
                        usedIds, counters);
                if (!removed) {
                    kept.add(holder);
                }
                continue;
            }

            Compression compression = compressions.get(holder);
            if (compression == null) {
                kept.add(holder);
                continue;
            }
            boolean removed = tryTakeover(compress, compression.count(), compression.ingredient(),
                    compression.items(), compression.count(), compression.result().getItem(), 1,
                    !compression.storageLike(), true, keepManual, compiled, allMachineRecipes, machineRecipes,
                    synthesized, usedIds, counters);
            if (!removed) {
                kept.add(holder);
            }
        }

        kept.addAll(synthesized);
        if (counters[REMOVED] > 0 || counters[ADDED] > 0 || counters[SKIPPED] > 0) {
            MekNHCore.LOGGER.info(
                    "Auto compression: removed {} handcraft recipe(s), added {} machine recipe(s), skipped {} (no machine recipe){}",
                    counters[REMOVED], counters[ADDED], counters[SKIPPED],
                    keepManual ? " [keep_manual=true]" : "");
        }
        return kept;
    }

    /**
     * 尝试按规则接管一个候选。
     *
     * @param direction  压缩 / 解压
     * @param count      用于匹配 {@code counts} 的规模（压缩为原料数，解压为产物数）
     * @param ingredient 机器配方的原料（压缩用原手搓原料，解压用被拆的方块）
     * @param inputItems 候选原料侧物品集合（用于匹配名单与覆盖检查）
     * @param inputCount 机器配方输入数量
     * @param outputItem 产物物品
     * @param outputCount 产物数量
     * @param restricted 规则没有白名单时是否要求候选落在“存储方块关系”内
     * @param removeHand 是否允许删除手搓配方（补全机器解压配方时为 false）
     * @param keepManual 配置要求保留手搓
     * @return 是否应该移除这条手搓配方
     */
    private static boolean tryTakeover(Direction direction, int count, Ingredient ingredient, List<Item> inputItems,
                                       int inputCount, Item outputItem, int outputCount, boolean restricted,
                                       boolean removeHand, boolean keepManual, Compiled compiled,
                                       List<MachineRecipe> allMachineRecipes,
                                       Map<ResourceLocation, List<MachineRecipe>> machineRecipes,
                                       List<RecipeHolder<?>> synthesized, Set<ResourceLocation> usedIds,
                                       int[] counters) {
        Set<Item> sides = new HashSet<>(inputItems);
        sides.add(outputItem);
        if (compiled.isBlacklisted(direction, sides)) {
            return false;
        }
        CompiledRule rule = compiled.match(direction, count, sides, restricted);
        if (rule == null) {
            return false;
        }
        boolean covered = rule.machine() == null
                ? coveredByAny(allMachineRecipes, inputItems, inputCount, outputItem, outputCount)
                : coveredByMachine(machineRecipes, rule.machine(), inputItems, inputCount, outputItem, outputCount);
        if (rule.machine() == null) {
            if (!covered) {
                counters[SKIPPED]++;
                return false;
            }
            if (removeHand && !keepManual) {
                counters[REMOVED]++;
                return true;
            }
            return false;
        }
        if (!covered) {
            ResourceLocation id = synthesizedId(rule, direction, inputItems, outputItem, usedIds);
            usedIds.add(id);
            MachineRecipe recipe = synthesize(rule, ingredient, inputCount, outputItem, outputCount);
            synthesized.add(new RecipeHolder<>(id, recipe));
            indexMachineRecipe(machineRecipes, allMachineRecipes, recipe);
            counters[ADDED]++;
        }
        if (removeHand && !keepManual) {
            counters[REMOVED]++;
            return true;
        }
        return false;
    }

    private static MachineRecipe synthesize(CompiledRule rule, Ingredient ingredient, int inputCount,
                                            Item outputItem, int outputCount) {
        return new MachineRecipe(
                rule.machine(),
                rule.level(),
                rule.time(),
                rule.energy(),
                List.of(new MachineIngredient.Item(ingredient, inputCount)),
                List.of(new MachineProduct.ItemProduct(
                        BuiltInRegistries.ITEM.getKey(outputItem), outputCount, 1.0D)),
                List.of()
        );
    }

    private static ResourceLocation synthesizedId(CompiledRule rule, Direction direction, List<Item> inputItems,
                                                  Item outputItem, Set<ResourceLocation> usedIds) {
        String base;
        if (direction == Direction.COMPRESS) {
            base = "machine/" + rule.machine().getPath() + "/auto_compression/" + inputName(inputItems);
        } else {
            base = "machine/" + rule.machine().getPath() + "/auto_decompression/"
                    + BuiltInRegistries.ITEM.getKey(outputItem).getPath();
        }
        return uniqueId(base, usedIds);
    }

    // ------------------------------------------------------------------ 候选识别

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
        boolean storageLike = isCompressionTarget(result.getItem(), items, decompression);
        return new Compression(ingredient, List.copyOf(items), result, count, storageLike);
    }

    private static Decompress detectDecompress(RecipeHolder<?> holder) {
        if (holder.value().getType() != RecipeType.CRAFTING) {
            return null;
        }
        Ingredient ingredient;
        ItemStack result;
        if (holder.value() instanceof ShapelessRecipe shapeless) {
            List<Ingredient> ingredients = shapeless.getIngredients();
            if (ingredients.size() != 1) {
                return null;
            }
            ingredient = ingredients.get(0);
            result = shapeless.getResultItem(RegistryAccess.EMPTY);
        } else if (holder.value() instanceof ShapedRecipe shaped) {
            // 有些模组把 1 拆 4/9 写成有序 1×1 单格
            if (shaped.getWidth() != 1 || shaped.getHeight() != 1) {
                return null;
            }
            List<Ingredient> ingredients = shaped.getIngredients();
            if (ingredients.size() != 1) {
                return null;
            }
            ingredient = ingredients.get(0);
            result = shaped.getResultItem(RegistryAccess.EMPTY);
        } else {
            return null;
        }
        if (result.isEmpty() || (result.getCount() != 4 && result.getCount() != 9)) {
            return null;
        }
        Set<Item> inputs = new LinkedHashSet<>();
        for (ItemStack stack : ingredient.getItems()) {
            inputs.add(stack.getItem());
        }
        if (inputs.isEmpty() || inputs.contains(result.getItem())) {
            return null;
        }
        return new Decompress(ingredient, List.copyOf(inputs), result);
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

    /**
     * 九个格子算不算「同一种材料」。
     *
     * <p>Mekanism 的粒→锭配方写成「8 格 {@code #c:nuggets/steel} + 1 格 {@code mekanism:nugget_steel}」，
     * 标签里收了多个模组的粒时格子物品集合会不同。这里放宽成「互相包含」：
     * 标签和它的成员视为同一种材料，两个不相关的物品集合仍然不匹配。</p>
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

    // ------------------------------------------------------------------ 机器配方覆盖检查

    private static void indexMachineRecipe(Map<ResourceLocation, List<MachineRecipe>> machineRecipes,
                                           List<MachineRecipe> allMachineRecipes, MachineRecipe recipe) {
        allMachineRecipes.add(recipe);
        machineRecipes.computeIfAbsent(recipe.machine(), key -> new ArrayList<>()).add(recipe);
        for (ResourceLocation extra : recipe.extraTypes()) {
            machineRecipes.computeIfAbsent(extra, key -> new ArrayList<>()).add(recipe);
        }
    }

    private static boolean coveredByAny(List<MachineRecipe> allMachineRecipes, List<Item> inputItems,
                                        int inputCount, Item outputItem, int outputCount) {
        for (MachineRecipe recipe : allMachineRecipes) {
            if (matchesRecipe(recipe, inputItems, inputCount, outputItem, outputCount)) {
                return true;
            }
        }
        return false;
    }

    private static boolean coveredByMachine(Map<ResourceLocation, List<MachineRecipe>> machineRecipes,
                                            ResourceLocation machine, List<Item> inputItems, int inputCount,
                                            Item outputItem, int outputCount) {
        for (MachineRecipe recipe : machineRecipes.getOrDefault(machine, List.of())) {
            if (matchesRecipe(recipe, inputItems, inputCount, outputItem, outputCount)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesRecipe(MachineRecipe recipe, List<Item> inputItems, int inputCount,
                                         Item outputItem, int outputCount) {
        if (recipe.inputs().size() != 1 || recipe.outputs().size() != 1) {
            return false;
        }
        if (!(recipe.inputs().get(0) instanceof MachineIngredient.Item input)) {
            return false;
        }
        if (!(recipe.outputs().get(0) instanceof MachineProduct.ItemProduct output)) {
            return false;
        }
        if (input.count() != inputCount || output.count() != outputCount) {
            return false;
        }
        if (!output.id().equals(BuiltInRegistries.ITEM.getKey(outputItem))) {
            return false;
        }
        for (ItemStack stack : input.ingredient().getItems()) {
            if (inputItems.contains(stack.getItem())) {
                return true;
            }
        }
        return false;
    }

    private static boolean knownMachine(ResourceLocation id) {
        if (MachineRegistration.definition(id) != null) {
            return true;
        }
        for (MultiblockDefinition definition : MultiblockRegistration.definitions()) {
            if (definition.id().equals(id)) {
                return true;
            }
        }
        // 离线探针里没有注册机器；注册表为空时不否决规则，方便测试解析与匹配逻辑
        if (MachineRegistration.definitions().isEmpty() && MultiblockRegistration.definitions().isEmpty()) {
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ 规则编译与匹配

    private static Item firstItem(List<Item> items) {
        if (items.isEmpty()) {
            return null;
        }
        List<Item> sorted = new ArrayList<>(items);
        sorted.sort(Comparator.comparing(item -> BuiltInRegistries.ITEM.getKey(item).toString()));
        return sorted.get(0);
    }

    private static String inputName(List<Item> items) {
        TreeMap<String, Item> names = new TreeMap<>();
        for (Item item : items) {
            names.putIfAbsent(BuiltInRegistries.ITEM.getKey(item).getPath(), item);
        }
        return names.isEmpty() ? "unknown" : names.firstKey();
    }

    private static ResourceLocation uniqueId(String base, Set<ResourceLocation> usedIds) {
        ResourceLocation id = MekNHCore.rl(base);
        int suffix = 2;
        while (usedIds.contains(id)) {
            id = MekNHCore.rl(base + "_" + suffix++);
        }
        return id;
    }

    private record Compression(Ingredient ingredient, List<Item> items, ItemStack result, int count,
                               boolean storageLike) {
    }

    private record Decompress(Ingredient ingredient, List<Item> items, ItemStack result) {
    }

    private record CompiledRule(ResourceLocation machine, VoltageTier level, int time, double energy,
                                Set<Integer> counts,
                                Map<Direction, List<Set<Item>>> whitelist,
                                Map<Direction, List<Set<Item>>> blacklist) {
    }

    /**
     * 规则编译结果：所有规则的筛选条件在扫描配方前展开成物品集合，避免每个候选重复解析标签。
     */
    private static final class Compiled {

        private final List<CompiledRule> rules;
        private final Map<Direction, List<Set<Item>>> blacklist;

        private Compiled(List<CompiledRule> rules, Map<Direction, List<Set<Item>>> blacklist) {
            this.rules = rules;
            this.blacklist = blacklist;
        }

        private static Compiled of(List<AutoCompressionRecipe.Rule> rawRules) {
            List<CompiledRule> rules = new ArrayList<>();
            Map<Direction, List<Set<Item>>> globalBlacklist = new EnumMap<>(Direction.class);
            for (Direction direction : Direction.values()) {
                globalBlacklist.put(direction, new ArrayList<>());
            }
            Set<String> warned = new HashSet<>();
            for (AutoCompressionRecipe.Rule raw : rawRules) {
                if (raw.machine() != null && !knownMachine(raw.machine())) {
                    MekNHCore.LOGGER.error(
                            "Auto compression: unknown machine {} in rule, skipping rule (hand recipes are kept)",
                            raw.machine());
                    continue;
                }
                Map<Direction, List<Set<Item>>> whitelist = emptyFilterMap();
                Map<Direction, List<Set<Item>>> blacklist = emptyFilterMap();
                for (AutoCompressionRecipe.FilterEntry entry : raw.whitelist()) {
                    Set<Item> resolved = resolve(entry.items(), warned);
                    if (!resolved.isEmpty()) {
                        whitelist.get(entry.direction()).add(resolved);
                    }
                }
                for (AutoCompressionRecipe.FilterEntry entry : raw.blacklist()) {
                    Set<Item> resolved = resolve(entry.items(), warned);
                    if (!resolved.isEmpty()) {
                        blacklist.get(entry.direction()).add(resolved);
                        globalBlacklist.get(entry.direction()).add(resolved);
                    }
                }
                rules.add(new CompiledRule(raw.machine(), raw.level(), raw.time(), raw.energy(),
                        new HashSet<>(raw.counts()), whitelist, blacklist));
            }
            return new Compiled(rules, globalBlacklist);
        }

        private static Map<Direction, List<Set<Item>>> emptyFilterMap() {
            Map<Direction, List<Set<Item>>> map = new EnumMap<>(Direction.class);
            for (Direction direction : Direction.values()) {
                map.put(direction, new ArrayList<>());
            }
            return map;
        }

        private static Set<Item> resolve(List<AutoCompressionRecipe.ItemRef> refs, Set<String> warned) {
            Set<Item> result = new HashSet<>();
            for (AutoCompressionRecipe.ItemRef ref : refs) {
                if (ref.tag()) {
                    addTag(result, ref.id(), warned);
                } else {
                    if (BuiltInRegistries.ITEM.containsKey(ref.id())) {
                        Item item = BuiltInRegistries.ITEM.get(ref.id());
                        if (item != null && item != Items.AIR) {
                            result.add(item);
                        }
                    } else {
                        addTag(result, ref.id(), warned);
                    }
                }
            }
            return result;
        }

        private static void addTag(Set<Item> result, ResourceLocation id, Set<String> warned) {
            TagKey<Item> tag = TagKey.create(Registries.ITEM, id);
            var holders = BuiltInRegistries.ITEM.getTag(tag);
            if (holders.isEmpty() || holders.get().size() == 0) {
                String key = "#" + id;
                if (warned.add(key)) {
                    MekNHCore.LOGGER.warn("Auto compression: item tag {} does not exist or is empty, ignoring it", key);
                }
                return;
            }
            for (var holder : holders.get()) {
                result.add(holder.value());
            }
        }

        private boolean isBlacklisted(Direction direction, Set<Item> sides) {
            for (Set<Item> set : this.blacklist.get(direction)) {
                for (Item item : sides) {
                    if (set.contains(item)) {
                        return true;
                    }
                }
            }
            return false;
        }

        private CompiledRule match(Direction direction, int count, Set<Item> sides, boolean restricted) {
            for (CompiledRule rule : this.rules) {
                if (!rule.counts().contains(count)) {
                    continue;
                }
                List<Set<Item>> whitelist = rule.whitelist().get(direction);
                List<Set<Item>> blacklist = rule.blacklist().get(direction);
                if (whitelist.isEmpty() && blacklist.isEmpty()) {
                    continue;
                }
                if (whitelist.isEmpty()) {
                    // 没有白名单的兜底规则：只在候选确实属于存储方块关系时才接管（Q2/Q3）
                    if (restricted) {
                        continue;
                    }
                    return rule;
                }
                if (matchesAny(whitelist, sides)) {
                    return rule;
                }
            }
            return null;
        }

        private static boolean matchesAny(List<Set<Item>> filters, Set<Item> sides) {
            for (Set<Item> filter : filters) {
                for (Item item : sides) {
                    if (filter.contains(item)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }
}
