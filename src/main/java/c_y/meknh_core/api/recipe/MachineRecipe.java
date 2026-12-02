package c_y.meknh_core.api.recipe;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.common.data.voltage.VoltageTier;
import c_y.meknh_core.common.recipe.MachineRecipeInput;
import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.common.crafting.SizedIngredient;
import org.jetbrains.annotations.Nullable;

/**
 * 机器配方的 JSON 定义（{@code 机器配方注册.txt}）。只描述字段，不处理匹配与产出，
 * 那部分在 {@code c_y.meknh_core.common.recipe}。
 *
 * <p>JSON 位于 {@code data/<命名空间>/recipe/machine/<机器ID>/*.json}（多方块用
 * {@code recipe/multiblock/<多方块ID>/}），目录只用于组织，实际归属看 {@code id} 字段。字段：</p>
 *
 * <pre>{@code
 * {
 *   "type": "meknh_core:machine",          // 序列化器类型，必需
 *   "id": "alloy_smelter",                 // 目标机器，必需；省略时取目录名
 *   "level": "LV",                         // 最低电压要求，默认 ULV
 *   "time": "400",                         // 可为 "400"（tick）或 "10s"（秒）
 *   "energy": 0.25,                        // 每 tick 电流（A）
 *   "input":  [ ... ],                     // 见 MachineIngredient
 *   "output": [ ... ],                     // 见 MachineProduct，可带概率
 *   "extra_type": ["other_machine"],       // 额外可以执行本配方的机器
 *   "vanilla": "minecraft:smelting",       // 转发：原版熔炉配方；或另一台机器/多方块的 ID，借用它的配方族
 *   "auto": true,                          // 标签模板：加载时按材料批量生成具体配方
 *   "whitelist": ["c:ingots/iron"],        // 只展开这些材料标签（空 = 不限制）
 *   "blacklist": ["c:ingots/uranium", "minecraft:amethyst_shard", "#ae2:all_quartz"], // 材料标签 / 物品 id / 物品标签（后两者按“从材料物品里剔除”处理）
 *   "tag_energy": {"c:ingots/tungsten": {"energy": 1.5, "level": "HV", "time": "10s"}} // 单标签时长/电流/电压
 * }
 * }</pre>
 *
 * <p>{@code time} 与 {@code energy} 省略时使用机器 JSON 的默认值。
 * 配方不会在低于自身 {@code level} 的机器上运行。</p>
 *
 * <p>{@code "auto": true} 时只接受标签输入输出（{@code input} 必须是 {@code "type": "tag"}，
 * {@code output} 必须是 {@code "type": "tag"}），例如 {@code c:ingots} → {@code c:plates}：
 * 每个有对应物品的材料都会生成一条 {@code c:ingots/<材料>} → 该材料板的配方，缺的自动跳过。
 * 具体展开逻辑见 {@code c_y.meknh_core.common.recipe.AutoRecipeGenerator}。</p>
 */
public class MachineRecipe implements Recipe<MachineRecipeInput> {

    /**
     * 允许 {@code time} 写成数字或 {@code "10s"} 形式的秒数。
     */
    public static final Codec<Integer> TIME_CODEC = Codec.either(Codec.INT, Codec.STRING).xmap(
            either -> either.map(value -> value, MachineRecipe::parseTicks),
            Either::left
    );

    /**
     * 输入列表；支持 {@code "input": "none"} 表示不需要任何输入。
     */
    public static final Codec<List<MachineIngredient>> INPUT_CODEC = Codec.either(
            MachineIngredient.CODEC.listOf(), Codec.STRING
    ).flatXmap(
            either -> either.map(
                    list -> DataResult.success(list),
                    value -> value.equalsIgnoreCase("none") || value.isBlank()
                            ? DataResult.success(List.of())
                            : DataResult.error(() -> "input must be an array or \"none\"")),
            list -> DataResult.success(Either.left(list))
    );

    /**
     * 机器配方的默认等级：配方没写 {@code level} 时按最低等级处理。
     */
    public static final VoltageTier DEFAULT_LEVEL = VoltageTier.ULV;

    /**
     * 机器 ID 解析：写成 {@code "alloy_smelter"} 时补上本模组命名空间，
     * 写成 {@code "other_mod:foo"} 时原样使用。
     */
    public static final Codec<ResourceLocation> MACHINE_ID_CODEC = Codec.STRING.xmap(
            MachineRecipe::parseMachineId,
            ResourceLocation::toString
    );
    /**
     * 标签写法：允许带前导 {@code #}，存成不带 {@code #} 的注册名。
     */
    public static final Codec<ResourceLocation> TAG_ID_CODEC = Codec.STRING.xmap(
            MachineRecipe::parseTagId,
            ResourceLocation::toString
    );
    public static final MapCodec<MachineRecipe> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            MACHINE_ID_CODEC.fieldOf("id").forGetter(MachineRecipe::machine),
            VoltageTier.CODEC.optionalFieldOf("level", DEFAULT_LEVEL).forGetter(MachineRecipe::level),
            TIME_CODEC.optionalFieldOf("time", -1).forGetter(MachineRecipe::time),
            Codec.DOUBLE.optionalFieldOf("energy", -1.0D).forGetter(MachineRecipe::energy),
            INPUT_CODEC.optionalFieldOf("input", List.of()).forGetter(MachineRecipe::inputs),
            MachineProduct.CODEC.listOf().optionalFieldOf("output", List.of()).forGetter(MachineRecipe::outputs),
            MACHINE_ID_CODEC.listOf().optionalFieldOf("extra_type", List.of()).forGetter(MachineRecipe::extraTypes),
            Codec.STRING.optionalFieldOf("vanilla", "").forGetter(recipe -> recipe.vanilla() == null ? "" : recipe.vanilla().toString()),
            Codec.BOOL.optionalFieldOf("auto", false).forGetter(MachineRecipe::auto),
            TAG_ID_CODEC.listOf().optionalFieldOf("whitelist", List.of()).forGetter(MachineRecipe::whitelist),
            TAG_ID_CODEC.listOf().optionalFieldOf("blacklist", List.of()).forGetter(MachineRecipe::blacklist),
            Codec.unboundedMap(TAG_ID_CODEC, TagEnergy.CODEC).optionalFieldOf("tag_energy", Map.of()).forGetter(MachineRecipe::tagEnergy)
    ).apply(instance, MachineRecipe::new));

    private final ResourceLocation machine;
    private final VoltageTier level;
    private final int time;
    private final double energy;
    private final List<MachineIngredient> inputs;
    private final List<MachineProduct> outputs;
    private final List<ResourceLocation> extraTypes;
    @Nullable
    private final ResourceLocation vanilla;
    private final boolean auto;
    private final List<ResourceLocation> whitelist;
    private final List<ResourceLocation> blacklist;
    private final Map<ResourceLocation, TagEnergy> tagEnergy;

    /**
     * 单个材料标签的时长/电流/电压覆盖。
     *
     * <p>JSON 里既可以只写一个数字（只覆盖电流），也可以写对象：
     * {@code "c:ingots/tungsten": {"energy": 1.5, "level": "HV", "time": "10s"}}；
     * 没写的项沿用模板的 {@code time} / {@code energy} / {@code level}。</p>
     */
    public record TagEnergy(double energy, @Nullable VoltageTier level, int time) {

        /** {@code -1} 表示不覆盖。 */
        private static final Codec<TagEnergy> OBJECT = RecordCodecBuilder.create(instance -> instance.group(
                Codec.DOUBLE.optionalFieldOf("energy", -1.0D).forGetter(TagEnergy::energy),
                VoltageTier.CODEC.optionalFieldOf("level").forGetter(value -> Optional.ofNullable(value.level())),
                TIME_CODEC.optionalFieldOf("time", -1).forGetter(TagEnergy::time)
        ).apply(instance, (energy, level, time) -> new TagEnergy(energy, level.orElse(null), time)));

        public static final Codec<TagEnergy> CODEC = Codec.either(Codec.DOUBLE, OBJECT).xmap(
                either -> either.map(energy -> new TagEnergy(energy, null, -1), value -> value),
                value -> value.level() == null && value.time() < 0
                        ? Either.left(value.energy())
                        : Either.right(value)
        );

        public TagEnergy {
            if (energy < 0.0D) {
                energy = -1.0D;
            }
            time = time < 0 ? -1 : Math.max(1, time);
        }
    }

    public MachineRecipe(ResourceLocation machine, VoltageTier level, int time, double energy,
                         List<MachineIngredient> inputs, List<MachineProduct> outputs,
                         List<ResourceLocation> extraTypes) {
        this(machine, level, time, energy, inputs, outputs, extraTypes, null, false);
    }

    public MachineRecipe(ResourceLocation machine, VoltageTier level, int time, double energy,
                         List<MachineIngredient> inputs, List<MachineProduct> outputs,
                         List<ResourceLocation> extraTypes, String vanilla) {
        this(machine, level, time, energy, inputs, outputs, extraTypes, vanilla, false);
    }

    public MachineRecipe(ResourceLocation machine, VoltageTier level, int time, double energy,
                         List<MachineIngredient> inputs, List<MachineProduct> outputs,
                         List<ResourceLocation> extraTypes, String vanilla, boolean auto) {
        this(machine, level, time, energy, inputs, outputs, extraTypes, vanilla, auto, List.of(), List.of(), Map.of());
    }

    public MachineRecipe(ResourceLocation machine, VoltageTier level, int time, double energy,
                         List<MachineIngredient> inputs, List<MachineProduct> outputs,
                         List<ResourceLocation> extraTypes, String vanilla, boolean auto,
                         List<ResourceLocation> whitelist, List<ResourceLocation> blacklist,
                         Map<ResourceLocation, TagEnergy> tagEnergy) {
        if (machine == null) {
            throw new IllegalArgumentException("Machine recipe: 'id' is required");
        }
        this.machine = machine;
        this.level = level == null ? DEFAULT_LEVEL : level;
        this.time = time < 0 ? -1 : Math.max(1, time);
        this.energy = energy < 0.0D ? -1.0D : energy;
        this.inputs = inputs == null ? List.of() : List.copyOf(inputs);
        this.outputs = outputs == null ? List.of() : List.copyOf(outputs);
        this.extraTypes = extraTypes == null ? List.of() : List.copyOf(extraTypes);
        this.vanilla = vanilla == null || vanilla.isBlank() ? null : ResourceLocation.tryParse(vanilla);
        this.auto = auto;
        this.whitelist = whitelist == null ? List.of() : List.copyOf(whitelist);
        this.blacklist = blacklist == null ? List.of() : List.copyOf(blacklist);
        this.tagEnergy = tagEnergy == null ? Map.of() : Map.copyOf(tagEnergy);
        if (this.inputs.isEmpty() && this.outputs.isEmpty() && this.vanilla == null) {
            throw new IllegalArgumentException("Machine recipe for " + machine + ": needs at least one input or output");
        }
        if (this.auto) {
            if (this.vanilla != null) {
                throw new IllegalArgumentException("Machine recipe for " + machine + ": \"auto\" cannot be combined with \"vanilla\"");
            }
            if (this.inputs.size() != 1 || !(this.inputs.get(0) instanceof MachineIngredient.Tag)) {
                throw new IllegalArgumentException("Machine recipe for " + machine
                        + ": \"auto\": true requires exactly one tag input ({\"type\": \"tag\", \"tag\": ...})");
            }
            if (this.outputs.size() != 1 || !(this.outputs.get(0) instanceof MachineProduct.TagProduct)) {
                throw new IllegalArgumentException("Machine recipe for " + machine
                        + ": \"auto\": true requires exactly one tag output ({\"type\": \"tag\", \"tag\": ...})");
            }
            for (ResourceLocation tag : this.whitelist) {
                if (this.blacklist.contains(tag)) {
                    throw new IllegalArgumentException("Machine recipe for " + machine
                            + ": tag " + tag + " is both whitelisted and blacklisted");
                }
            }
            for (Map.Entry<ResourceLocation, TagEnergy> entry : this.tagEnergy.entrySet()) {
                if (entry.getValue() == null) {
                    throw new IllegalArgumentException("Machine recipe for " + machine
                            + ": \"tag_energy\" entry for " + entry.getKey() + " must not be null");
                }
            }
        } else {
            for (MachineProduct product : this.outputs) {
                if (product instanceof MachineProduct.TagProduct) {
                    throw new IllegalArgumentException("Machine recipe for " + machine
                            + ": a tag output is only allowed with \"auto\": true");
                }
            }
            if (!this.whitelist.isEmpty() || !this.blacklist.isEmpty() || !this.tagEnergy.isEmpty()) {
                throw new IllegalArgumentException("Machine recipe for " + machine
                        + ": \"whitelist\"/\"blacklist\"/\"tag_energy\" are only allowed with \"auto\": true");
            }
        }
    }

    /**
     * 是否为自动配方模板：{@code true} 时输入/输出都必须是标签，
     * 加载时由 {@code AutoRecipeGenerator} 按材料批量展开成具体配方，模板本身不参与执行。
     */
    public boolean auto() {
        return this.auto;
    }

    /**
     * 自动配方只展开这些材料标签（空表示不限制）。
     *
     * <p>写的是具体材料标签，例如 {@code c:ingots/iron}，不是 {@code c:ingots}。</p>
     */
    public List<ResourceLocation> whitelist() {
        return this.whitelist;
    }

    /**
     * 自动配方跳过这些材料标签（例如 {@code c:ingots/uranium}）。
     */
    public List<ResourceLocation> blacklist() {
        return this.blacklist;
    }

    /**
     * 单个材料标签的电流/电压覆盖；没写的材料仍用模板的 {@code energy} / {@code level}。
     *
     * <p>写法一（只覆盖电流）：{@code "c:ingots/iron": 1.0}；
     * 写法二（对象）：{@code "c:ingots/tungsten": {"energy": 1.5, "level": "HV"}}。</p>
     */
    public Map<ResourceLocation, TagEnergy> tagEnergy() {
        return this.tagEnergy;
    }

    /**
     * 非 {@code null} 时表示这是一条“转发”模板配方：
     * <ul>
     *     <li>{@code minecraft:smelting}：运行原版熔炉配方；</li>
     *     <li>其它机器 / 多方块 ID（例如 {@code meknh_core:alloy_smelter}）：借用那个配方族的
     *     具体配方，本机器自己不用再写一份。{@code time} / {@code energy} 写了就覆盖借来的值。</li>
     * </ul>
     */
    @Nullable
    public ResourceLocation vanilla() {
        return this.vanilla;
    }

    /**
     * 原版熔炉配方类型 ID。
     */
    /**
     * 原版熔炉配方类型 ID。
     */
    public static final ResourceLocation VANILLA_SMELTING = ResourceLocation.withDefaultNamespace("smelting");

    /**
     * 是否转发到原版熔炉配方（{@code "vanilla": "minecraft:smelting"}）。
     */
    public boolean isVanillaSmelting() {
        return VANILLA_SMELTING.equals(this.vanilla);
    }

    /**
     * 借用的配方族 ID；不是“借用别的机器配方”时返回 {@code null}。
     *
     * <p>也就是 {@code vanilla} 里写的机器 / 多方块 ID，原版熔炉不算。</p>
     */
    @Nullable
    public ResourceLocation borrowedFamily() {
        return this.vanilla == null || isVanillaSmelting() ? null : this.vanilla;
    }

    /**
     * 把 {@code "400"}（tick）或 {@code "10s"}（秒）解析成 tick。
     */
    public static int parseTicks(String value) {
        String trimmed = value.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) {
            return -1;
        }
        try {
            if (trimmed.endsWith("s")) {
                double seconds = Double.parseDouble(trimmed.substring(0, trimmed.length() - 1).trim());
                return Math.max(1, (int)Math.round(seconds * 20.0D));
            }
            return Integer.parseInt(trimmed);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Machine recipe: invalid time value '" + value + "'", e);
        }
    }

    /**
     * 解析机器 ID：没有命名空间时补 {@code meknh_core}。
     *
     * <p>这是必须的：{@code ResourceLocation.CODEC} 会把 {@code "alloy_smelter"}
     * 解析成 {@code minecraft:alloy_smelter}，与机器 ID 永远对不上，配方就永远匹配不到。</p>
     */
    public static ResourceLocation parseMachineId(String value) {
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Machine recipe: 'id' must not be empty");
        }
        if (!trimmed.contains(":")) {
            return ResourceLocation.fromNamespaceAndPath(MekNHCore.MODID, trimmed);
        }
        ResourceLocation parsed = ResourceLocation.tryParse(trimmed);
        if (parsed == null) {
            throw new IllegalArgumentException("Machine recipe: invalid machine id '" + value + "'");
        }
        return parsed;
    }

    /**
     * 解析标签写法：允许前导 {@code #}，返回不带 {@code #} 的注册名。
     */
    public static ResourceLocation parseTagId(String value) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.startsWith("#")) {
            trimmed = trimmed.substring(1).trim();
        }
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Machine recipe: tag must not be empty");
        }
        ResourceLocation parsed = ResourceLocation.tryParse(trimmed);
        if (parsed == null) {
            throw new IllegalArgumentException("Machine recipe: invalid tag '" + value + "'");
        }
        return parsed;
    }

    public ResourceLocation machine() {
        return this.machine;
    }

    public VoltageTier level() {
        return this.level;
    }

    /**
     * 配方时间（tick）；{@code -1} 表示使用机器默认值。
     */
    public int time() {
        return this.time;
    }

    /**
     * 配方电流（A/t）；{@code -1} 表示使用机器默认值。
     */
    public double energy() {
        return this.energy;
    }

    public List<MachineIngredient> inputs() {
        return this.inputs;
    }

    public List<MachineProduct> outputs() {
        return this.outputs;
    }

    /**
     * 额外可以执行本配方的机器（JSON 的 {@code extra_type}）。
     */
    public List<ResourceLocation> extraTypes() {
        return this.extraTypes;
    }

    /**
     * 本配方是否属于指定机器。
     */
    public boolean belongsTo(ResourceLocation machineId) {
        return this.machine.equals(machineId) || this.extraTypes.contains(machineId);
    }

    /**
     * 机器等级是否足以执行本配方。
     */
    public boolean matchesLevel(VoltageTier machineTier) {
        return machineTier != null && machineTier.level() >= this.level.level();
    }

    /**
     * 原料匹配；真正的统计逻辑在 {@link MachineRecipeInput#satisfies(MachineRecipe)}。
     */
    @Override
    public boolean matches(MachineRecipeInput input, Level level) {
        return input.satisfies(this);
    }

    @Override
    public ItemStack assemble(MachineRecipeInput input, HolderLookup.Provider registries) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return true;
    }

    @Override
    public ItemStack getResultItem(HolderLookup.Provider registries) {
        return ItemStack.EMPTY;
    }

    @Override
    public NonNullList<Ingredient> getIngredients() {
        NonNullList<Ingredient> ingredients = NonNullList.create();
        for (MachineIngredient ingredient : this.inputs) {
            if (ingredient instanceof MachineIngredient.Item item) {
                ingredients.add(item.ingredient());
            }
        }
        return ingredients;
    }

    @Override
    public boolean isSpecial() {
        return true;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return MachineRecipes.SERIALIZER.get();
    }

    @Override
    public RecipeType<?> getType() {
        return MachineRecipes.TYPE.get();
    }

    /**
     * 物品输入（供查看器使用）。
     */
    public List<SizedIngredient> itemInputs() {
        return this.inputs.stream()
                .filter(ingredient -> ingredient instanceof MachineIngredient.Item)
                .map(ingredient -> {
                    MachineIngredient.Item item = (MachineIngredient.Item) ingredient;
                    return new SizedIngredient(item.ingredient(), item.count());
                })
                .toList();
    }
}
