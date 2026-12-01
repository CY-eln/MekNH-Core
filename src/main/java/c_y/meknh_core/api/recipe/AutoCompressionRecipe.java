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
 * 自动压缩的配置配方：放在 {@code data/<namespace>/recipe/} 里，本身不能被合成，只用来控制
 * 「几合一压缩配方由哪台机器接管、用多少电/时间、黑白名单是什么」。
 *
 * <pre>{@code
 * {
 *   "type": "meknh_core:auto_compression",
 *   "machine": "meknh_core:compressor",
 *   "counts": [4, 9],
 *   "level": "ULV",
 *   "time": "5s",
 *   "energy": 0.25,
 *   "blacklist": ["minecraft:amethyst_shard", "#ae2:all_quartz"],
 *   "whitelist": []
 * }
 * }</pre>
 *
 * <p>{@code counts} 决定接管哪些压缩规模（4 = 2×2 / 4 个相同物品，9 = 3×3 / 9 个相同物品）；
 * 多个配置文件可以共存，按加载顺序取第一条匹配的。</p>
 */
public record AutoCompressionRecipe(ResourceLocation machine, List<Integer> counts, VoltageTier level,
                                    int time, double energy, List<ResourceLocation> blacklist,
                                    List<ResourceLocation> whitelist, List<DecompressRule> decompress,
                                    Optional<List<ResourceLocation>> decompressBlacklist,
                                    Optional<List<ResourceLocation>> decompressWhitelist)
        implements Recipe<CraftingInput> {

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

    public static final MapCodec<AutoCompressionRecipe> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            MachineRecipe.MACHINE_ID_CODEC.fieldOf("machine").forGetter(AutoCompressionRecipe::machine),
            Codec.intRange(1, 64).listOf().optionalFieldOf("counts", List.of(4, 9))
                    .forGetter(AutoCompressionRecipe::counts),
            VoltageTier.CODEC.optionalFieldOf("level", VoltageTier.ULV).forGetter(AutoCompressionRecipe::level),
            MachineRecipe.TIME_CODEC.optionalFieldOf("time", 100).forGetter(AutoCompressionRecipe::time),
            Codec.DOUBLE.optionalFieldOf("energy", 0.25D).forGetter(AutoCompressionRecipe::energy),
            MachineRecipe.TAG_ID_CODEC.listOf().optionalFieldOf("blacklist", List.of())
                    .forGetter(AutoCompressionRecipe::blacklist),
            MachineRecipe.TAG_ID_CODEC.listOf().optionalFieldOf("whitelist", List.of())
                    .forGetter(AutoCompressionRecipe::whitelist),
            DecompressRule.CODEC.listOf().optionalFieldOf("decompress", List.of())
                    .forGetter(AutoCompressionRecipe::decompress),
            MachineRecipe.TAG_ID_CODEC.listOf().optionalFieldOf("decompress_blacklist")
                    .forGetter(AutoCompressionRecipe::decompressBlacklist),
            MachineRecipe.TAG_ID_CODEC.listOf().optionalFieldOf("decompress_whitelist")
                    .forGetter(AutoCompressionRecipe::decompressWhitelist)
    ).apply(instance, AutoCompressionRecipe::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, AutoCompressionRecipe> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public AutoCompressionRecipe decode(RegistryFriendlyByteBuf buffer) {
                    ResourceLocation machine = ResourceLocation.STREAM_CODEC.decode(buffer);
                    List<Integer> counts = ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list()).decode(buffer);
                    VoltageTier level = VoltageTier.STREAM_CODEC.decode(buffer);
                    int time = buffer.readVarInt();
                    double energy = buffer.readDouble();
                    List<ResourceLocation> blacklist = ResourceLocation.STREAM_CODEC
                            .apply(ByteBufCodecs.list()).decode(buffer);
                    List<ResourceLocation> whitelist = ResourceLocation.STREAM_CODEC
                            .apply(ByteBufCodecs.list()).decode(buffer);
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
                    Optional<List<ResourceLocation>> decompressBlacklist = readOptionalList(buffer);
                    Optional<List<ResourceLocation>> decompressWhitelist = readOptionalList(buffer);
                    return new AutoCompressionRecipe(machine, counts, level, time, energy, blacklist, whitelist,
                            decompress, decompressBlacklist, decompressWhitelist);
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buffer, AutoCompressionRecipe recipe) {
                    ResourceLocation.STREAM_CODEC.encode(buffer, recipe.machine());
                    ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list()).encode(buffer, recipe.counts());
                    VoltageTier.STREAM_CODEC.encode(buffer, recipe.level());
                    buffer.writeVarInt(recipe.time());
                    buffer.writeDouble(recipe.energy());
                    ResourceLocation.STREAM_CODEC.apply(ByteBufCodecs.list()).encode(buffer, recipe.blacklist());
                    ResourceLocation.STREAM_CODEC.apply(ByteBufCodecs.list()).encode(buffer, recipe.whitelist());
                    buffer.writeVarInt(recipe.decompress().size());
                    for (DecompressRule rule : recipe.decompress()) {
                        ResourceLocation.STREAM_CODEC.encode(buffer, rule.output());
                        ResourceLocation.STREAM_CODEC.encode(buffer, rule.machine());
                        VoltageTier.STREAM_CODEC.encode(buffer, rule.level());
                        buffer.writeVarInt(rule.time());
                        buffer.writeDouble(rule.energy());
                    }
                    writeOptionalList(buffer, recipe.decompressBlacklist());
                    writeOptionalList(buffer, recipe.decompressWhitelist());
                }
            };

    private static void writeOptionalList(RegistryFriendlyByteBuf buffer, Optional<List<ResourceLocation>> value) {
        buffer.writeBoolean(value.isPresent());
        value.ifPresent(list -> ResourceLocation.STREAM_CODEC.apply(ByteBufCodecs.list())
                .encode(buffer, list));
    }

    private static Optional<List<ResourceLocation>> readOptionalList(RegistryFriendlyByteBuf buffer) {
        if (!buffer.readBoolean()) {
            return Optional.empty();
        }
        return Optional.of(ResourceLocation.STREAM_CODEC.apply(ByteBufCodecs.list()).decode(buffer));
    }

    public AutoCompressionRecipe {
        counts = List.copyOf(counts);
        blacklist = List.copyOf(blacklist);
        whitelist = List.copyOf(whitelist);
        decompress = List.copyOf(decompress);
        decompressBlacklist = decompressBlacklist.map(List::copyOf);
        decompressWhitelist = decompressWhitelist.map(List::copyOf);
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
