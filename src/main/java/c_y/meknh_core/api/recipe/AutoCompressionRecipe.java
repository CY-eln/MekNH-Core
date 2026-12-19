package c_y.meknh_core.api.recipe;

import c_y.meknh_core.common.data.voltage.VoltageTier;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
import org.jetbrains.annotations.Nullable;

/**
 * 自动压缩/解压的接管配置（{@code meknh_core:auto_compression}）。
 *
 * <p>配置文件本身不是可合成配方，只负责描述「哪些手搓压缩/解压交给机器」。压缩与解压的配对与数量
 * 仍从手搓配方扫描得到；这里定义的是接管规则：方向、目标机器、电压等级、时间、能耗，以及黑白名单。</p>
 *
 * <pre>{@code
 * {
 *   "type": "meknh_core:auto_compression",
 *   "keep_manual": false,
 *   "rules": [
 *     {
 *       "machine": "meknh_core:compressor",
 *       "level": "ULV",
 *       "time": "5s",
 *       "energy": 0.25,
 *       "counts": [9, 4],
 *       "whitelist": [
 *         { "items": ["#c:ingots", "#c:nuggets"], "direction": "compress" }
 *       ],
 *       "blacklist": [
 *         { "items": ["minecraft:coal"], "direction": "compress" }
 *       ]
 *     }
 *   ]
 * }
 * }</pre>
 *
 * <p>字段说明：</p>
 * <ul>
 *     <li>{@code keep_manual}：默认 {@code false}，即接管规则命中后删除手搓配方；
 *         {@code true} 时只追加机器配方、保留手搓（过渡用）。</li>
 *     <li>{@code rules[].machine}：目标机器 ID，可省略；省略时只接管已有机器配方能覆盖的候选，
 *         不会凭空合成。</li>
 *     <li>{@code rules[].level/time/energy}：机器配方的电压等级、时间（tick 或 {@code "5s"}）、
 *         电流（A）。省略时默认 ULV / 100 tick / 0.25A。</li>
 *     <li>{@code rules[].counts}：只接管这些规模，默认 {@code [4, 9]}。</li>
 *     <li>{@code whitelist} / {@code blacklist}：条目形如
 *         {@code {"items": ["#c:ingots", "minecraft:coal"], "direction": "compress"}}；{@code items}
 *         支持物品 ID 与 {@code #标签}，{@code direction} 为 {@code compress} 或 {@code decompress}。
 *         候选的原料侧或产物侧任意一侧命中即算命中；黑名单优先。</li>
 * </ul>
 */
public record AutoCompressionRecipe(List<Rule> rules, boolean keepManual) implements Recipe<CraftingInput> {

    /**
     * 接管方向。
     */
    public enum Direction {
        COMPRESS("compress"),
        DECOMPRESS("decompress");

        public static final Codec<Direction> CODEC = Codec.STRING.xmap(Direction::byName, Direction::serializedName);
        public static final StreamCodec<io.netty.buffer.ByteBuf, Direction> STREAM_CODEC =
                ByteBufCodecs.idMapper(index -> values()[index], Enum::ordinal);

        private final String name;

        Direction(String name) {
            this.name = name;
        }

        public String serializedName() {
            return this.name;
        }

        public static Direction byName(String value) {
            String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
            for (Direction direction : values()) {
                if (direction.name.equals(normalized)) {
                    return direction;
                }
            }
            throw new IllegalArgumentException("Unknown auto compression direction: '" + value + "'");
        }
    }

    /**
     * 名单里的一个物品引用：{@code #} 开头表示标签，否则先按物品 ID 再按标签解析。
     */
    public record ItemRef(ResourceLocation id, boolean tag) {

        public static final Codec<ItemRef> CODEC = Codec.STRING.xmap(AutoCompressionRecipe::parseItemRef,
                ItemRef::toJson);

        public String toJson() {
            return (this.tag ? "#" : "") + this.id;
        }
    }

    /**
     * 一条名单条目：物品/标签列表 + 方向。
     */
    public record FilterEntry(List<ItemRef> items, Direction direction) {

        public static final Codec<FilterEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                ItemRef.CODEC.listOf().fieldOf("items").forGetter(FilterEntry::items),
                Direction.CODEC.fieldOf("direction").forGetter(FilterEntry::direction)
        ).apply(instance, FilterEntry::new));

        public FilterEntry {
            items = List.copyOf(items);
        }
    }

    /**
     * 一条接管规则。{@code machine} 为 {@code null} 时只删除已有机器配方覆盖的手搓配方。
     */
    public record Rule(@Nullable ResourceLocation machine, VoltageTier level, int time, double energy,
                       List<Integer> counts, List<FilterEntry> whitelist, List<FilterEntry> blacklist) {

        public static final Codec<Rule> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                MachineRecipe.MACHINE_ID_CODEC.optionalFieldOf("machine")
                        .forGetter(rule -> Optional.ofNullable(rule.machine())),
                VoltageTier.CODEC.optionalFieldOf("level", VoltageTier.ULV).forGetter(Rule::level),
                MachineRecipe.TIME_CODEC.optionalFieldOf("time", 100).forGetter(Rule::time),
                Codec.DOUBLE.optionalFieldOf("energy", 0.25D).forGetter(Rule::energy),
                Codec.intRange(1, 64).listOf().optionalFieldOf("counts", List.of(4, 9)).forGetter(Rule::counts),
                FilterEntry.CODEC.listOf().optionalFieldOf("whitelist", List.of()).forGetter(Rule::whitelist),
                FilterEntry.CODEC.listOf().optionalFieldOf("blacklist", List.of()).forGetter(Rule::blacklist)
        ).apply(instance, (machine, level, time, energy, counts, whitelist, blacklist) ->
                new Rule(machine.orElse(null), level, time, energy, counts, whitelist, blacklist)));

        public Rule {
            time = time <= 0 ? 100 : time;
            energy = energy < 0.0D ? 0.25D : energy;
            counts = List.copyOf(counts);
            whitelist = List.copyOf(whitelist);
            blacklist = List.copyOf(blacklist);
        }
    }

    private static ItemRef parseItemRef(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        boolean tag = trimmed.startsWith("#");
        String value = tag ? trimmed.substring(1).trim() : trimmed;
        ResourceLocation id = ResourceLocation.tryParse(value);
        if (id == null) {
            throw new IllegalArgumentException("Invalid item/tag id '" + raw + "'");
        }
        return new ItemRef(id, tag);
    }

    public static final MapCodec<AutoCompressionRecipe> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Rule.CODEC.listOf().optionalFieldOf("rules", List.of()).forGetter(AutoCompressionRecipe::rules),
            Codec.BOOL.optionalFieldOf("keep_manual", false).forGetter(AutoCompressionRecipe::keepManual)
    ).apply(instance, AutoCompressionRecipe::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, AutoCompressionRecipe> STREAM_CODEC =
            new StreamCodec<>() {
                @Override
                public AutoCompressionRecipe decode(RegistryFriendlyByteBuf buffer) {
                    int ruleCount = buffer.readVarInt();
                    List<Rule> rules = new ArrayList<>(ruleCount);
                    for (int i = 0; i < ruleCount; i++) {
                        ResourceLocation machine = buffer.readBoolean()
                                ? ResourceLocation.STREAM_CODEC.decode(buffer) : null;
                        VoltageTier level = VoltageTier.STREAM_CODEC.decode(buffer);
                        int time = buffer.readVarInt();
                        double energy = buffer.readDouble();
                        List<Integer> counts = ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list()).decode(buffer);
                        List<FilterEntry> whitelist = readEntries(buffer);
                        List<FilterEntry> blacklist = readEntries(buffer);
                        rules.add(new Rule(machine, level, time, energy, counts, whitelist, blacklist));
                    }
                    return new AutoCompressionRecipe(rules, buffer.readBoolean());
                }

                @Override
                public void encode(RegistryFriendlyByteBuf buffer, AutoCompressionRecipe recipe) {
                    buffer.writeVarInt(recipe.rules().size());
                    for (Rule rule : recipe.rules()) {
                        boolean hasMachine = rule.machine() != null;
                        buffer.writeBoolean(hasMachine);
                        if (hasMachine) {
                            ResourceLocation.STREAM_CODEC.encode(buffer, rule.machine());
                        }
                        VoltageTier.STREAM_CODEC.encode(buffer, rule.level());
                        buffer.writeVarInt(rule.time());
                        buffer.writeDouble(rule.energy());
                        ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list()).encode(buffer, rule.counts());
                        writeEntries(buffer, rule.whitelist());
                        writeEntries(buffer, rule.blacklist());
                    }
                    buffer.writeBoolean(recipe.keepManual());
                }
            };

    private static void writeEntries(RegistryFriendlyByteBuf buffer, List<FilterEntry> entries) {
        buffer.writeVarInt(entries.size());
        for (FilterEntry entry : entries) {
            Direction.STREAM_CODEC.encode(buffer, entry.direction());
            buffer.writeVarInt(entry.items().size());
            for (ItemRef item : entry.items()) {
                buffer.writeBoolean(item.tag());
                ResourceLocation.STREAM_CODEC.encode(buffer, item.id());
            }
        }
    }

    private static List<FilterEntry> readEntries(RegistryFriendlyByteBuf buffer) {
        int size = buffer.readVarInt();
        List<FilterEntry> entries = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            Direction direction = Direction.STREAM_CODEC.decode(buffer);
            int itemCount = buffer.readVarInt();
            List<ItemRef> items = new ArrayList<>(itemCount);
            for (int j = 0; j < itemCount; j++) {
                boolean tag = buffer.readBoolean();
                ResourceLocation id = ResourceLocation.STREAM_CODEC.decode(buffer);
                items.add(new ItemRef(id, tag));
            }
            entries.add(new FilterEntry(items, direction));
        }
        return entries;
    }

    public AutoCompressionRecipe {
        rules = List.copyOf(rules);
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
