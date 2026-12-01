package c_y.meknh_core.api.recipe;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Locale;
import mekanism.api.MekanismAPI;
import mekanism.api.chemical.Chemical;
import mekanism.api.chemical.ChemicalStack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluid;
import net.neoforged.neoforge.fluids.FluidStack;
import org.jetbrains.annotations.Nullable;

/**
 * 配方产物的 JSON 定义，只描述字段（含掉落概率）；写入容器与概率判定在
 * {@code c_y.meknh_core.common.recipe.MachineOutput}。
 *
 * <p>{@code "type": "tag"} 只能出现在 {@code "auto": true} 的配方里：加载时会按材料批量展开成
 * 具体物品，见 {@code c_y.meknh_core.common.recipe.AutoRecipeGenerator}。</p>
 */
public sealed interface MachineProduct {

    String TYPE_ITEM = "item";
    String TYPE_TAG = "tag";
    String TYPE_FLUID = "fluid";
    String TYPE_GAS = "gas";

    Codec<MachineProduct> CODEC = Codec.STRING.dispatch("type", MachineProduct::type, MachineProduct::codecFor);

    String type();

    /**
     * 掉落概率（1.0 表示必定产出）。
     */
    double chance();

    /**
     * 用于提示文本的简短描述。
     */
    Component describe();

    static MapCodec<? extends MachineProduct> codecFor(String type) {
        return switch (type.toLowerCase(Locale.ROOT)) {
            case TYPE_ITEM -> ItemProduct.CODEC;
            case TYPE_TAG -> TagProduct.CODEC;
            case TYPE_FLUID -> FluidProduct.CODEC;
            case TYPE_GAS, "chemical" -> GasProduct.CODEC;
            default -> throw new IllegalArgumentException("Unknown machine product type '" + type + "'");
        };
    }

    /**
     * 解析物品注册名，找不到时返回 {@code null}。
     */
    @Nullable
    static Item findItem(ResourceLocation id) {
        Item item = BuiltInRegistries.ITEM.get(id);
        return item == null || item == net.minecraft.world.item.Items.AIR ? null : item;
    }

    /**
     * 解析化学品注册名，找不到时返回 {@code null}。
     */
    @Nullable
    static Chemical findChemical(ResourceLocation id) {
        Chemical chemical = MekanismAPI.CHEMICAL_REGISTRY.get(id);
        return chemical == null || chemical == MekanismAPI.EMPTY_CHEMICAL_HOLDER.value() ? null : chemical;
    }

    /**
     * 物品产物，例如 {@code {"type":"item","id":"minecraft:iron_block","count":1,"chance":1.0}}。
     */
    record ItemProduct(ResourceLocation id, int count, double chance) implements MachineProduct {

        public static final MapCodec<ItemProduct> CODEC =
                RecordCodecBuilder.mapCodec(instance -> instance.group(
                        ResourceLocation.CODEC.fieldOf("id").forGetter(ItemProduct::id),
                        Codec.intRange(1, Integer.MAX_VALUE).optionalFieldOf("count", 1).forGetter(ItemProduct::count),
                        Codec.doubleRange(0.0D, 1.0D).optionalFieldOf("chance", 1.0D).forGetter(ItemProduct::chance)
                ).apply(instance, ItemProduct::new));

        public ItemProduct {
            if (count < 1) {
                throw new IllegalArgumentException("Machine product 'item': count must be at least 1");
            }
            if (chance <= 0.0D || chance > 1.0D) {
                throw new IllegalArgumentException("Machine product 'item': chance must be in (0, 1]");
            }
        }

        @Override
        public String type() {
            return TYPE_ITEM;
        }

        /**
         * 产物对应的物品堆；物品不存在时为空。
         */
        public ItemStack stack(int count) {
            Item item = findItem(this.id);
            return item == null ? ItemStack.EMPTY : new ItemStack(item, count);
        }

        public ItemStack stack() {
            return this.stack(this.count);
        }

        @Override
        public Component describe() {
            Item item = findItem(this.id);
            Component name = item == null ? Component.literal(this.id.toString()) : Component.translatable(item.getDescriptionId());
            String suffix = this.chance >= 1.0D ? "" : " (" + Math.round(this.chance * 100.0D) + "%)";
            return Component.literal(this.count + "x ").append(name).append(Component.literal(suffix));
        }
    }

    /**
     * 物品标签产物，例如 {@code {"type":"tag","tag":"c:plates","count":2}}。
     *
     * <p>只用于 {@code "auto": true} 的模板配方：加载时按材料把标签展开成具体物品，
     * 运行中的机器永远不会拿到这个类型。</p>
     */
    record TagProduct(String tag, int count, double chance) implements MachineProduct {

        public static final MapCodec<TagProduct> CODEC =
                RecordCodecBuilder.mapCodec(instance -> instance.group(
                        Codec.STRING.fieldOf("tag").forGetter(TagProduct::tag),
                        Codec.intRange(1, Integer.MAX_VALUE).optionalFieldOf("count", 1).forGetter(TagProduct::count),
                        Codec.doubleRange(0.0D, 1.0D).optionalFieldOf("chance", 1.0D).forGetter(TagProduct::chance)
                ).apply(instance, TagProduct::new));

        public TagProduct {
            tag = MachineIngredient.normalizeTag(tag);
            if (count < 1) {
                throw new IllegalArgumentException("Machine product 'tag': count must be at least 1");
            }
            if (chance <= 0.0D || chance > 1.0D) {
                throw new IllegalArgumentException("Machine product 'tag': chance must be in (0, 1]");
            }
        }

        @Override
        public String type() {
            return TYPE_TAG;
        }

        /**
         * 标签对应的 {@link TagKey}。
         */
        public TagKey<Item> tagKey() {
            return TagKey.create(Registries.ITEM, ResourceLocation.parse(this.tag));
        }

        @Override
        public Component describe() {
            return Component.literal(this.count + "x #" + this.tag);
        }
    }

    /**
     * 流体产物，例如 {@code {"type":"fluid","fluid":"minecraft:water","amount":1000,"chance":1.0}}。
     */
    record FluidProduct(String fluid, int amount, double chance) implements MachineProduct {

        public static final MapCodec<FluidProduct> CODEC =
                RecordCodecBuilder.mapCodec(instance -> instance.group(
                        Codec.STRING.fieldOf("fluid").forGetter(FluidProduct::fluid),
                        Codec.intRange(1, Integer.MAX_VALUE).optionalFieldOf("amount", 1000).forGetter(FluidProduct::amount),
                        Codec.doubleRange(0.0D, 1.0D).optionalFieldOf("chance", 1.0D).forGetter(FluidProduct::chance)
                ).apply(instance, FluidProduct::new));

        public FluidProduct {
            if (amount < 1) {
                throw new IllegalArgumentException("Machine product 'fluid': amount must be at least 1");
            }
            if (chance <= 0.0D || chance > 1.0D) {
                throw new IllegalArgumentException("Machine product 'fluid': chance must be in (0, 1]");
            }
        }

        @Override
        public String type() {
            return TYPE_FLUID;
        }

        /**
         * 指定数量的产物；流体注册名无效时为空。
         */
        public FluidStack stack(int amount) {
            ResourceLocation id = ResourceLocation.tryParse(this.fluid);
            if (id == null) {
                return FluidStack.EMPTY;
            }
            Fluid fluid = BuiltInRegistries.FLUID.get(id);
            return new FluidStack(fluid, amount);
        }

        public FluidStack stack() {
            return this.stack(this.amount);
        }

        @Override
        public Component describe() {
            return Component.literal(this.amount + "mB " + this.fluid);
        }
    }

    /**
     * 化学品产物，例如 {@code {"type":"gas","gas":"mekanism:hydrogen","amount":100,"chance":0.5}}。
     */
    record GasProduct(String gas, int amount, double chance) implements MachineProduct {

        public static final MapCodec<GasProduct> CODEC =
                RecordCodecBuilder.mapCodec(instance -> instance.group(
                        Codec.STRING.fieldOf("gas").forGetter(GasProduct::gas),
                        Codec.intRange(1, Integer.MAX_VALUE).optionalFieldOf("amount", 1000).forGetter(GasProduct::amount),
                        Codec.doubleRange(0.0D, 1.0D).optionalFieldOf("chance", 1.0D).forGetter(GasProduct::chance)
                ).apply(instance, GasProduct::new));

        public GasProduct {
            if (amount < 1) {
                throw new IllegalArgumentException("Machine product 'gas': amount must be at least 1");
            }
            if (chance <= 0.0D || chance > 1.0D) {
                throw new IllegalArgumentException("Machine product 'gas': chance must be in (0, 1]");
            }
        }

        @Override
        public String type() {
            return TYPE_GAS;
        }

        /**
         * 指定数量的产物；化学品注册名无效时为空。
         */
        public ChemicalStack stack(int amount) {
            ResourceLocation id = ResourceLocation.tryParse(this.gas);
            Chemical chemical = id == null ? null : findChemical(id);
            return chemical == null
                    ? ChemicalStack.EMPTY
                    : new ChemicalStack(MekanismAPI.CHEMICAL_REGISTRY.wrapAsHolder(chemical), amount);
        }

        public ChemicalStack stack() {
            return this.stack(this.amount);
        }

        @Override
        public Component describe() {
            return Component.literal(this.amount + "mB " + this.gas);
        }
    }
}
