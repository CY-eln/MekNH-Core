package c_y.meknh_core.api.recipe;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.Level;
import c_y.meknh_core.common.data.voltage.VoltageTier;

/**
 * 自动压缩的配置配方：放在 {@code data/<namespace>/recipe/} 里，本身不能被合成，
 * 只用来控制「几合一压缩配方由哪台机器接管、用多少电/时间、黑白名单是什么」。
 *
 * <p>黑白名单按<b>方向 + 输入/输出</b>分成四组，每组都是 {@code {"blacklist": [...], "whitelist": [...]}}：</p>
 *
 * <table>
 *     <tr><th>字段</th><th>方向</th><th>过滤哪一边</th></tr>
 *     <tr><td>{@code input}</td><td>压缩</td><td>送进去的材料（4 或 9 个相同物品）</td></tr>
 *     <tr><td>{@code output}</td><td>压缩</td><td>压出来的方块</td></tr>
 *     <tr><td>{@code decompress_input}</td><td>解压</td><td>被拆掉的方块</td></tr>
 *     <tr><td>{@code decompress_output}</td><td>解压</td><td>拆出来的材料</td></tr>
 * </table>
 *
 * <pre>{@code
 * {
 *   "type": "meknh_core:auto_compression",
 *   "machine": "meknh_core:compressor",
 *   "counts": [9],
 *   "level": "ULV",
 *   "time": "5s",
 *   "energy": 0.25,
 *   "input": {
 *     "blacklist": ["minecraft:coal", "minecraft:charcoal"],
 *     "whitelist": ["#c:ingots", "#c:nuggets", "#c:gems"]
 *   },
 *   "output": {"blacklist": ["minecraft:iron_trapdoor"]},
 *   "decompress": [{"output": "#c:ingots", "machine": "meknh_core:forge_hammer"}],
 *   "decompress_input": {"blacklist": ["minecraft:waxed_copper_block"]},
 *   "decompress_output": {"blacklist": ["minecraft:coal"]}
 * }
 * }</pre>
 *
 * <p>每一条都既可以写<b>物品 id</b>（{@code minecraft:coal}）也可以写<b>物品标签</b>
 * （{@code #c:ingots}）：{@code #} 只是给人看的，解析时会被去掉，之后这条会<b>同时</b>按物品 id
 * 和物品标签各查一次。两种写法可以混在同一个列表里，条目的命名空间不能省。</p>
 *
 * <p>名单只决定「这份配置要不要接管这条配方」：没被接管的配方<b>保持手搓原样</b>。
 * 也就是说黑名单里的材料仍然可以手工压块、也可以手工拆块，只是<b>机器里不会出现</b>对应配方；
 * 反过来，被接管的手搓配方会被移除、换成机器配方。</p>
 *
 * <p>旧字段 {@code blacklist} / {@code whitelist} / {@code decompress_blacklist} /
 * {@code decompress_whitelist} 仍然兼容：{@code blacklist} 同时填进压缩方向的 input 与 output 黑名单，
 * {@code decompress_blacklist} 同时填进解压方向的 decompress_input 与 decompress_output 黑名单
 * （等价于旧行为）。新配置请只写上面那四组。</p>
 *
 * <p>{@code counts} 决定接管哪些压缩规模（4 = 2×2 / 4 个相同物品，9 = 3×3 / 9 个相同物品）；
 * 多个配置文件可以共存，按加载顺序取第一条匹配的。</p>
 */
public record AutoCompressionRecipe(ResourceLocation machine, List<Integer> counts, VoltageTier level,
                                    int time, double energy,
                                    Filter input, Filter output, List<DecompressRule> decompress,
                                    Filter decompressInput, Filter decompressOutput)
        implements Recipe<CraftingInput> {

    /**
     * 一组黑白名单：blacklist 里的物品/标签被排除，whitelist 非空时只有命中的才会被接管。
     */
    public record Filter(List<ResourceLocation> blacklist, List<ResourceLocation> whitelist) {

        public static final Filter EMPTY = new Filter(List.of(), List.of());

        private static final Codec<List<ResourceLocation>> ID_LIST = MachineRecipe.TAG_ID_CODEC.listOf();

        public static final Codec<Filter> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                ID_LIST.optionalFieldOf("blacklist", List.of()).forGetter(Filter::blacklist),
                ID_LIST.optionalFieldOf("whitelist", List.of()).forGetter(Filter::whitelist)
        ).apply(instance, Filter::new));

        public Filter {
            blacklist = List.copyOf(blacklist);
            whitelist = List.copyOf(whitelist);
        }

        public boolean isEmpty() {
            return this.blacklist.isEmpty() && this.whitelist.isEmpty();
        }
    }

    /**
     * 反向解压规则：{@code 1 个物品 → 4/9 个物品} 的手搓配方交给哪台机器。
     */
    public record DecompressRule(ResourceLocation output, ResourceLocation machine, VoltageTier level,
                                 int time, double energy) {

        public static final Codec<DecompressRule> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                MachineRecipe.TAG_ID_CODEC.fieldOf("output").forGetter(DecompressRule::output),
                MachineRecipe.MACHINE_ID_CODEC.fieldOf("machine").forGetter(DecompressRule::machine),
                VoltageTier.CODEC.optionalFieldOf("level", VoltageTier.ULV).forGetter(DecompressRule::level),
                MachineRecipe.TIME_CODEC.optionalFieldOf("time", 100).forGetter(DecompressRule::time),
                Codec.DOUBLE.optionalFieldOf("energy", 0.25D).forGetter(DecompressRule::energy)
        ).apply(instance, DecompressRule::new));
    }

    private static final Codec<List<ResourceLocation>> ID_LIST = MachineRecipe.TAG_ID_CODEC.listOf();

    /**
     * 解析中间层：新旧字段都收下来，再由 {@link #toRecipe()} 合并。
     *
     * <p>RecordCodecBuilder 一次最多 16 个字段，所以把「新字段 + 旧字段」先放这里，
     * 对外仍然只暴露 {@link AutoCompressionRecipe}。</p>
     */
    private record Raw(ResourceLocation machine, List<Integer> counts, VoltageTier level, int time, double energy,
                       Optional<Filter> input, Optional<Filter> output, List<DecompressRule> decompress,
                       Optional<Filter> decompressInput, Optional<Filter> decompressOutput,
                       Optional<List<ResourceLocation>> blacklist, Optional<List<ResourceLocation>> whitelist,
                       Optional<List<ResourceLocation>> decompressBlacklist,
                       Optional<List<ResourceLocation>> decompressWhitelist) {

        private static final MapCodec<Raw> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
                MachineRecipe.MACHINE_ID_CODEC.fieldOf("machine").forGetter(Raw::machine),
                Codec.intRange(1, 64).listOf().optionalFieldOf("counts", List.of(4, 9)).forGetter(Raw::counts),
                VoltageTier.CODEC.optionalFieldOf("level", VoltageTier.ULV).forGetter(Raw::level),
                MachineRecipe.TIME_CODEC.optionalFieldOf("time", 100).forGetter(Raw::time),
                Codec.DOUBLE.optionalFieldOf("energy", 0.25D).forGetter(Raw::energy),
                Filter.CODEC.optionalFieldOf("input").forGetter(Raw::input),
                Filter.CODEC.optionalFieldOf("output").forGetter(Raw::output),
                DecompressRule.CODEC.listOf().optionalFieldOf("decompress", List.of()).forGetter(Raw::decompress),
                Filter.CODEC.optionalFieldOf("decompress_input").forGetter(Raw::decompressInput),
                Filter.CODEC.optionalFieldOf("decompress_output").forGetter(Raw::decompressOutput),
                // 旧字段：只在没写新字段时作为回退，保持旧数据包的行为
                ID_LIST.optionalFieldOf("blacklist").forGetter(Raw::blacklist),
                ID_LIST.optionalFieldOf("whitelist").forGetter(Raw::whitelist),
                ID_LIST.optionalFieldOf("decompress_blacklist").forGetter(Raw::decompressBlacklist),
                ID_LIST.optionalFieldOf("decompress_whitelist").forGetter(Raw::decompressWhitelist)
        ).apply(instance, Raw::new));

        /**
         * 新字段优先、旧字段兜底。
         */
        private AutoCompressionRecipe toRecipe() {
            List<ResourceLocation> legacyBlack = this.blacklist.orElse(List.of());
            List<ResourceLocation> legacyWhite = this.whitelist.orElse(List.of());
            List<ResourceLocation> legacyDecompressBlack = this.decompressBlacklist.orElse(legacyBlack);
            List<ResourceLocation> legacyDecompressWhite = this.decompressWhitelist.orElse(legacyWhite);
            Filter legacyInput = new Filter(legacyBlack, legacyWhite);
            // 旧 blacklist 当初连产物一起匹配，所以 output 也回退到它。
            Filter legacyOutput = new Filter(legacyBlack, List.of());
            Filter legacyDecompressIn = new Filter(legacyDecompressBlack, List.of());
            Filter legacyDecompressOut = new Filter(legacyDecompressBlack, legacyDecompressWhite);
            return new AutoCompressionRecipe(this.machine, this.counts, this.level, this.time, this.energy,
                    this.input.orElse(legacyInput), this.output.orElse(legacyOutput), this.decompress,
                    this.decompressInput.orElse(legacyDecompressIn),
                    this.decompressOutput.orElse(legacyDecompressOut));
        }

        private static Raw fromRecipe(AutoCompressionRecipe recipe) {
            return new Raw(recipe.machine(), recipe.counts(), recipe.level(), recipe.time(), recipe.energy(),
                    Optional.of(recipe.input()), Optional.of(recipe.output()), recipe.decompress(),
                    Optional.of(recipe.decompressInput()), Optional.of(recipe.decompressOutput()),
                    Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        }
    }

    public static final MapCodec<AutoCompressionRecipe> CODEC = Raw.CODEC.xmap(Raw::toRecipe, Raw::fromRecipe);

    public static final StreamCodec<RegistryFriendlyByteBuf, AutoCompressionRecipe> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public AutoCompressionRecipe decode(RegistryFriendlyByteBuf buffer) {
                    ResourceLocation machine = ResourceLocation.STREAM_CODEC.decode(buffer);
                    List<Integer> counts = ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list()).decode(buffer);
                    VoltageTier level = VoltageTier.STREAM_CODEC.decode(buffer);
                    int time = buffer.readVarInt();
                    double energy = buffer.readDouble();
                    Filter input = readFilter(buffer);
                    Filter output = readFilter(buffer);
                    int decompressSize = buffer.readVarInt();
                    List<DecompressRule> decompress = new java.util.ArrayList<>(decompressSize);
                    for (int i = 0; i < decompressSize; i++) {
                        ResourceLocation ruleOutput = ResourceLocation.STREAM_CODEC.decode(buffer);
                        ResourceLocation ruleMachine = ResourceLocation.STREAM_CODEC.decode(buffer);
                        VoltageTier ruleLevel = VoltageTier.STREAM_CODEC.decode(buffer);
                        int ruleTime = buffer.readVarInt();
                        double ruleEnergy = buffer.readDouble();
                        decompress.add(new DecompressRule(ruleOutput, ruleMachine, ruleLevel, ruleTime, ruleEnergy));
                    }
                    return new AutoCompressionRecipe(machine, counts, level, time, energy, input, output,
                            decompress, readFilter(buffer), readFilter(buffer));
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buffer, AutoCompressionRecipe recipe) {
                    ResourceLocation.STREAM_CODEC.encode(buffer, recipe.machine());
                    ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list()).encode(buffer, recipe.counts());
                    VoltageTier.STREAM_CODEC.encode(buffer, recipe.level());
                    buffer.writeVarInt(recipe.time());
                    buffer.writeDouble(recipe.energy());
                    writeFilter(buffer, recipe.input());
                    writeFilter(buffer, recipe.output());
                    buffer.writeVarInt(recipe.decompress().size());
                    for (DecompressRule rule : recipe.decompress()) {
                        ResourceLocation.STREAM_CODEC.encode(buffer, rule.output());
                        ResourceLocation.STREAM_CODEC.encode(buffer, rule.machine());
                        VoltageTier.STREAM_CODEC.encode(buffer, rule.level());
                        buffer.writeVarInt(rule.time());
                        buffer.writeDouble(rule.energy());
                    }
                    writeFilter(buffer, recipe.decompressInput());
                    writeFilter(buffer, recipe.decompressOutput());
                }
            };

    private static void writeFilter(RegistryFriendlyByteBuf buffer, Filter filter) {
        writeList(buffer, filter.blacklist());
        writeList(buffer, filter.whitelist());
    }

    private static Filter readFilter(RegistryFriendlyByteBuf buffer) {
        return new Filter(readList(buffer), readList(buffer));
    }

    private static void writeList(RegistryFriendlyByteBuf buffer, List<ResourceLocation> value) {
        ResourceLocation.STREAM_CODEC.apply(ByteBufCodecs.list()).encode(buffer, value);
    }

    private static List<ResourceLocation> readList(RegistryFriendlyByteBuf buffer) {
        return ResourceLocation.STREAM_CODEC.apply(ByteBufCodecs.list()).decode(buffer);
    }

    public AutoCompressionRecipe {
        counts = List.copyOf(counts);
        decompress = List.copyOf(decompress);
    }

    @Override
    public boolean matches(CraftingInput input, Level level) {
        return false;
    }

    @Override
    public ItemStack assemble(CraftingInput input, HolderLookup.Provider registries) {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean canCraftInDimensions(int width, int height) {
        return false;
    }

    @Override
    public ItemStack getResultItem(HolderLookup.Provider registries) {
        return ItemStack.EMPTY;
    }

    @Override
    public NonNullList<Ingredient> getIngredients() {
        return NonNullList.create();
    }

    @Override
    public boolean isSpecial() {
        return true;
    }

    @Override
    public RecipeSerializer<?> getSerializer() {
        return MachineRecipes.COMPRESSION_SERIALIZER.get();
    }

    @Override
    public RecipeType<?> getType() {
        return MachineRecipes.COMPRESSION_TYPE.get();
    }
}
