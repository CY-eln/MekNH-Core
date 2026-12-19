package c_y.meknh_core.common.recipe;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.api.recipe.MachineIngredient;
import c_y.meknh_core.api.recipe.MachineProduct;
import c_y.meknh_core.api.recipe.MachineRecipe;
import c_y.meknh_core.api.recipe.MachineRecipes;
import c_y.meknh_core.common.data.voltage.VoltageTier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * 按机器查找可执行的配方。
 *
 * <p>配方从标准 {@link RecipeManager} 读取（目录 {@code data/<命名空间>/recipe/machine/<机器ID>/}，
 * 多方块在 {@code recipe/multiblock/<多方块ID>/}；目录只是组织方式），
 * 匹配条件：</p>
 * <ol>
 *     <li>{@code id} 等于机器 ID，或机器 ID 出现在配方的 {@code extra_type} 中；</li>
 *     <li>配方 {@code level} 不高于机器等级；</li>
 *     <li>配方输入全部满足。</li>
 * </ol>
 *
 * <p>按 {@link RecipeManager} 实例缓存一份「机器 → 配方」索引，{@code /reload} 后会自动失效。
 * {@code "auto": true} 的标签模板在建立索引时由 {@link AutoRecipeGenerator} 展开成具体配方，
 * 模板本身不参与匹配。</p>
 *
 * <p>{@code "vanilla"} 有两种用法：写成 {@code minecraft:smelting} 就运行原版熔炉配方；
 * 写成另一台机器 / 多方块的 ID（例如 {@code meknh_core:alloy_smelter}）则借用那个配方族的
 * 具体配方，本机器不用再复制一份。两种写法都允许用配方里的 {@code time} / {@code energy}
 * 覆盖被借用配方的对应值。</p>
 */
public final class MachineRecipeLookup {

    @Nullable
    private static RecipeManager cachedManager;
    private static Map<ResourceLocation, List<RecipeHolder<MachineRecipe>>> cachedIndex = Map.of();
    /** 原版配方是按「机器 + 输入物品」缓存的：同一物品在不同机器上的时间/电流模板可能不同。 */
    private static final Map<SmeltKey, RecipeHolder<MachineRecipe>> SMELTING_CACHE = new HashMap<>();
    /** 借用别的配方族时，按「本机器 + 被借用的配方」缓存派生出来的配方。 */
    private static final Map<AliasKey, RecipeHolder<MachineRecipe>> ALIAS_CACHE = new HashMap<>();
    /**
     * 配方表重载代次。空闲机器缓存上一次看到的代次，代次变化时重新扫描一次；
     * 这样既不用每 tick 查配方，也不会在 {@code /reload} 后抱着旧配方不放。
     */
    private static long reloadGeneration;

    private record SmeltKey(ResourceLocation machine, Item item) {
    }

    private record AliasKey(ResourceLocation machine, ResourceLocation borrowed) {
    }

    private MachineRecipeLookup() {
    }

    /**
     * 查找第一份可执行配方。
     *
     * @param level    机器所在世界
     * @param machine  机器 ID
     * @param tier     机器等级（电力电压或 ULV）
     * @param input    当前输入
     * @return 找到的配方（含注册 ID）；没有则为 {@code null}
     */
    @Nullable
    public static RecipeHolder<MachineRecipe> find(Level level, ResourceLocation machine, VoltageTier tier, MachineRecipeInput input) {
        if (level == null || level.isClientSide) {
            return null;
        }
        RecipeManager manager = level.getRecipeManager();
        List<RecipeHolder<MachineRecipe>> candidates = index(manager).get(machine);
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        for (RecipeHolder<MachineRecipe> holder : candidates) {
            MachineRecipe recipe = holder.value();
            if (!recipe.matchesLevel(tier)) {
                continue;
            }
            if (recipe.vanilla() != null) {
                RecipeHolder<MachineRecipe> resolved = resolveVanilla(manager, level, recipe, input, tier);
                if (resolved != null) {
                    return resolved;
                }
                continue;
            }
            if (input.satisfies(recipe)) {
                return holder;
            }
        }
        return null;
    }

    /**
     * 解析 {@code vanilla} 模板：原版熔炉配方，或借用另一台机器的配方族。
     */
    @Nullable
    private static RecipeHolder<MachineRecipe> resolveVanilla(RecipeManager manager, Level level,
                                                              MachineRecipe template, MachineRecipeInput input,
                                                              VoltageTier tier) {
        if (template.isVanillaSmelting()) {
            return resolveSmelting(level, template, input);
        }
        return resolveAlias(manager, template, input, tier);
    }

    /**
     * 借用另一台机器 / 多方块的配方族（{@code "vanilla": "meknh_core:alloy_smelter"}）。
     *
     * <p>只借具体配方，不链式借（被借的配方自己也写了 {@code vanilla} 就跳过），
     * 并且仍然要求配方等级不高于本机器等级。</p>
     */
    @Nullable
    private static RecipeHolder<MachineRecipe> resolveAlias(RecipeManager manager, MachineRecipe template,
                                                            MachineRecipeInput input, VoltageTier tier) {
        ResourceLocation source = template.borrowedFamily();
        if (source == null || source.equals(template.machine())) {
            return null;
        }
        List<RecipeHolder<MachineRecipe>> borrowed = index(manager).get(source);
        if (borrowed == null || borrowed.isEmpty()) {
            return null;
        }
        for (RecipeHolder<MachineRecipe> holder : borrowed) {
            MachineRecipe candidate = holder.value();
            if (candidate.vanilla() != null) {
                continue;
            }
            if (!candidate.matchesLevel(tier)) {
                continue;
            }
            if (!input.satisfies(candidate)) {
                continue;
            }
            return derive(template, holder);
        }
        return null;
    }

    /**
     * 把借来的配方改写成「本机器」的配方：输入输出照抄，时间/电流允许被模板覆盖。
     */
    private static RecipeHolder<MachineRecipe> derive(MachineRecipe template, RecipeHolder<MachineRecipe> borrowed) {
        AliasKey key = new AliasKey(template.machine(), borrowed.id());
        RecipeHolder<MachineRecipe> cached = ALIAS_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        MachineRecipe source = borrowed.value();
        int time = template.time() > 0 ? template.time() : source.time();
        double energy = template.energy() >= 0.0D ? template.energy() : source.energy();
        // 等级取两者较高的一侧，避免借高等级配方时把门槛降下来。
        VoltageTier level = source.level().level() > template.level().level()
                ? source.level() : template.level();
        MachineRecipe derived = new MachineRecipe(template.machine(), level, time, energy,
                source.inputs(), source.outputs(), template.extraTypes());
        ResourceLocation id = MekNHCore.rl(template.machine().getPath() + "/alias/" + borrowed.id().getPath());
        RecipeHolder<MachineRecipe> created = new RecipeHolder<>(id, derived);
        ALIAS_CACHE.put(key, created);
        return created;
    }

    /**
     * 由一条 JSON 模板读取原版熔炉配方。
     */
    @Nullable
    private static RecipeHolder<MachineRecipe> resolveSmelting(Level level, MachineRecipe template,
                                                               MachineRecipeInput input) {
        ItemStack stack = ItemStack.EMPTY;
        for (int slot = 0; slot < input.size(); slot++) {
            ItemStack candidate = input.getItem(slot);
            if (!candidate.isEmpty()) {
                stack = candidate;
                break;
            }
        }
        if (stack.isEmpty()) {
            return null;
        }
        Item item = stack.getItem();
        SmeltKey key = new SmeltKey(template.machine(), item);
        RecipeHolder<MachineRecipe> cached = SMELTING_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        RecipeHolder<SmeltingRecipe> smelting = level.getRecipeManager()
                .getRecipeFor(RecipeType.SMELTING, new SingleRecipeInput(stack), level)
                .orElse(null);
        if (smelting == null) {
            return null;
        }
        ItemStack result = smelting.value().getResultItem(level.registryAccess());
        if (result.isEmpty()) {
            return null;
        }
        ResourceLocation resultId = BuiltInRegistries.ITEM.getKey(result.getItem());
        // 时间：模板写了就用模板，否则照抄原版熔炉的烹饪时间；
        // 电流：模板不写（-1）就由机器定义里的默认值决定，原版配方本身没有能耗。
        int time = template.time() > 0 ? template.time() : smelting.value().getCookingTime();
        MachineRecipe resolved = new MachineRecipe(
                template.machine(),
                template.level(),
                time,
                template.energy(),
                List.of(new MachineIngredient.Item(Ingredient.of(item), 1)),
                List.of(new MachineProduct.ItemProduct(resultId, result.getCount(), 1.0D)),
                template.extraTypes()
        );
        ResourceLocation recipeId = MekNHCore.rl(template.machine().getPath()
                + "/vanilla_smelting/" + BuiltInRegistries.ITEM.getKey(item).getPath());
        RecipeHolder<MachineRecipe> created = new RecipeHolder<>(recipeId, resolved);
        SMELTING_CACHE.put(key, created);
        return created;
    }

    /**
     * 所有属于指定机器的配方（含 {@code extra_type} 指过来的）。借用别的配方族的模板保持原样。
     */
    public static List<RecipeHolder<MachineRecipe>> allFor(RecipeManager manager, ResourceLocation machine) {
        return index(manager).getOrDefault(machine, List.of());
    }

    /**
     * 查看器/诊断用的“实际能跑的配方”：把借用别的配方族的模板展开成具体配方。
     *
     * <p>转发到原版熔炉的模板原样返回（那些机器在 JEI 里并进原版熔炉页）。</p>
     */
    public static List<RecipeHolder<MachineRecipe>> effectiveFor(RecipeManager manager, ResourceLocation machine) {
        List<RecipeHolder<MachineRecipe>> direct = allFor(manager, machine);
        if (direct.isEmpty()) {
            return direct;
        }
        Map<ResourceLocation, RecipeHolder<MachineRecipe>> resolved = new java.util.LinkedHashMap<>();
        for (RecipeHolder<MachineRecipe> holder : direct) {
            MachineRecipe recipe = holder.value();
            ResourceLocation source = recipe.borrowedFamily();
            if (source == null || source.equals(machine)) {
                resolved.putIfAbsent(holder.id(), holder);
                continue;
            }
            List<RecipeHolder<MachineRecipe>> borrowed = index(manager).get(source);
            if (borrowed == null) {
                continue;
            }
            for (RecipeHolder<MachineRecipe> candidate : borrowed) {
                if (candidate.value().vanilla() != null) {
                    continue;
                }
                RecipeHolder<MachineRecipe> derived = derive(recipe, candidate);
                resolved.putIfAbsent(derived.id(), derived);
            }
        }
        return List.copyOf(resolved.values());
    }

    /**
     * 清空缓存，下一次查找会重建索引。
     */
    public static void invalidate() {
        cachedManager = null;
        cachedIndex = Map.of();
        SMELTING_CACHE.clear();
        ALIAS_CACHE.clear();
    }

    /**
     * 当前配方重载代次。
     */
    public static long reloadGeneration() {
        return reloadGeneration;
    }

    /**
     * 配方表被替换（服务端加载、{@code /reload}、客户端配方同步）时调用：
     * 清空派生缓存并递增代次，空闲机器下一 tick 会重新扫描一次。
     */
    public static void onRecipeReload() {
        invalidate();
        reloadGeneration++;
    }

    private static Map<ResourceLocation, List<RecipeHolder<MachineRecipe>>> index(RecipeManager manager) {
        if (manager == cachedManager) {
            return cachedIndex;
        }
        Map<ResourceLocation, List<RecipeHolder<MachineRecipe>>> index = new HashMap<>();
        int autoTemplates = 0;
        int autoGenerated = 0;
        for (RecipeHolder<MachineRecipe> holder : manager.<MachineRecipeInput, MachineRecipe>getAllRecipesFor(MachineRecipes.TYPE.get())) {
            MachineRecipe recipe = holder.value();
            if (recipe.auto()) {
                // 标签模板本身不参与匹配，只登记它展开出来的具体配方。
                List<RecipeHolder<MachineRecipe>> generated = AutoRecipeGenerator.expand(holder.id(), recipe);
                autoTemplates++;
                autoGenerated += generated.size();
                for (RecipeHolder<MachineRecipe> expanded : generated) {
                    addToIndex(index, expanded);
                }
                continue;
            }
            addToIndex(index, holder);
        }
        if (autoTemplates > 0) {
            // 排查「板没了」时先看这一行：模板数 / 实际生成的配方数。
            MekNHCore.LOGGER.info("Auto recipes: {} tag template(s) expanded into {} recipe(s)", autoTemplates, autoGenerated);
        }
        cachedManager = manager;
        cachedIndex = index;
        return index;
    }

    private static void addToIndex(Map<ResourceLocation, List<RecipeHolder<MachineRecipe>>> index,
                                   RecipeHolder<MachineRecipe> holder) {
        MachineRecipe recipe = holder.value();
        index.computeIfAbsent(recipe.machine(), key -> new ArrayList<>()).add(holder);
        for (ResourceLocation extra : recipe.extraTypes()) {
            if (!extra.equals(recipe.machine())) {
                index.computeIfAbsent(extra, key -> new ArrayList<>()).add(holder);
            }
        }
    }
}
