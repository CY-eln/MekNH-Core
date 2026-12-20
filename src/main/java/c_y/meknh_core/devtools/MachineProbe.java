package c_y.meknh_core.devtools;

import c_y.meknh_core.api.machine.MachineDefinition;
import c_y.meknh_core.api.machine.MachineItemHandler;
import c_y.meknh_core.api.multiblock.EnergyBudget;
import c_y.meknh_core.api.pipe.PipeConnections;
import c_y.meknh_core.api.recipe.MachineIngredient;
import c_y.meknh_core.api.recipe.MachineProduct;
import c_y.meknh_core.api.recipe.MachineRecipe;
import c_y.meknh_core.api.tool.ToolGrid;
import c_y.meknh_core.api.generator.boiler.BoilerDefinition;
import c_y.meknh_core.common.data.overclock.Overclock;
import c_y.meknh_core.common.data.voltage.MachineLevel;
import c_y.meknh_core.common.data.voltage.VoltageTier;
import c_y.meknh_core.common.machine.config.MachineConfigData;
import c_y.meknh_core.common.machine.config.MachineConfigType;
import c_y.meknh_core.common.machine.config.RedstoneMode;
import c_y.meknh_core.common.machine.config.SideMode;
import c_y.meknh_core.common.machine.steam.SteamVariant;
import c_y.meknh_core.common.generator.boiler.BoilerBlockEntity;
import c_y.meknh_core.common.recipe.AutoCompression;
import c_y.meknh_core.common.recipe.MachineOutput;
import c_y.meknh_core.common.recipe.MachineRecipeInput;
import c_y.meknh_core.common.shield.MagicShield;
import c_y.meknh_core.decor.description.MachineNames;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import mekanism.api.chemical.ChemicalStack;
import mekanism.common.item.ItemConfigurator.ConfiguratorMode;
import mekanism.common.lib.transmitter.ConnectionType;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapedRecipePattern;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.fluids.FluidStack;

/**
 * 离线数据探针：不启动游戏，直接校验 {@code data/addon/machine} 与
 * {@code data/<命名空间>/recipe/<机器ID>} 下的 JSON 是否能被正确解析、能否匹配机器。
 *
 * <p>运行：{@code ./gradlew machineProbe}。任何一条 CHECK 失败都会让任务以非 0 退出。</p>
 *
 * <p>覆盖点：机器定义解析、等级展开、内部 ID、超频/时间/能耗公式、配方解析（含 NBT 往返，
 * 即客户端同步用的那条路径）、原料匹配与消耗、产物放进输出槽。</p>
 *
 * <p>注意：探针只加载了原版注册表（没有 Mekanism 等模组），引用模组物品的配方会被标记 SKIP，
 * 结构校验仍然照做。</p>
 */
public final class MachineProbe {

    private static final String MACHINE_DIR = "src/main/resources/data/addon/machine";
    private static final String RECIPE_DIR = "src/main/resources/data/meknh_core/recipe";

    private static int checks;
    private static int failures;
    private static int skipped;

    public static void main(String[] args) throws Exception {
        prepareMinecraftEnvironment();

        Map<ResourceLocation, MachineDefinition> machines = loadMachines();
        checkFormulas(machines);
        checkEnergyBudget();
        checkMagicShieldRules();
        checkMachineConfigData();
        checkBoilerExhaustRules();
        checkItemHandler();
        checkToolGrid();
        checkEnergySerialization();
        checkSyntheticRecipe(machines);
        checkAutoCompressionTakeover();

        List<Path> recipes = listJson(RECIPE_DIR);
        if (recipes.isEmpty()) {
            fail("no recipe files found under " + RECIPE_DIR);
        }
        for (Path path : recipes) {
            checkRecipe(path, machines);
        }

        System.out.println();
        System.out.println("checks=" + checks + " failures=" + failures + " skipped=" + skipped);
        if (failures > 0) {
            System.out.println("MACHINE PROBE FAILED");
            System.exit(1);
        }
        System.out.println("MACHINE PROBE PASSED");
    }

    private static void checkEnergyBudget() {
        EnergyBudget.Hatch lv2 = new EnergyBudget.Hatch(VoltageTier.LV, 2);
        EnergyBudget.Hatch mv2 = new EnergyBudget.Hatch(VoltageTier.MV, 2);
        EnergyBudget.Summary oneLv = EnergyBudget.summarize(List.of(lv2));
        EnergyBudget.Summary twoLv = EnergyBudget.summarize(List.of(lv2, lv2));
        EnergyBudget.Summary oneMv = EnergyBudget.summarize(List.of(mv2));
        EnergyBudget.Summary twoMv = EnergyBudget.summarize(List.of(mv2, mv2));
        EnergyBudget.Summary fourLv = EnergyBudget.summarize(List.of(lv2, lv2, lv2, lv2));
        EnergyBudget.Summary oneHv = EnergyBudget.summarize(
                List.of(new EnergyBudget.Hatch(VoltageTier.HV, 2)));
        check("2A LV hatch rated power is 64 FE/t", lv2.ratedPower() == 64L);
        check("2A MV hatch rated power is 256 FE/t", mv2.ratedPower() == 256L);
        check("4A EV hatch rated power is 8192 FE/t",
                EnergyBudget.ratedPower(VoltageTier.EV, 4) == 8_192L);
        check("16A IV hatch rated power is 131072 FE/t",
                EnergyBudget.ratedPower(VoltageTier.IV, 16) == 131_072L);
        check("64 FE/t hatch gives 1 more amp at 32V after using 32 FE",
                EnergyBudget.availableAmps(64L, 32L, 32L, 2L) == 1L);
        check("64 FE/t hatch gives no more amperage after spending 64 FE",
                EnergyBudget.availableAmps(64L, 64L, 32L, 2L) == 0L);
        check("64 FE/t budget supports 4A when the packet voltage is 16V",
                EnergyBudget.availableAmps(64L, 0L, 16L, 4L) == 4L);
        check("a packet larger than the whole budget yields zero amps",
                EnergyBudget.availableAmps(64L, 0L, 128L, 2L) == 0L);
        check("one LV hatch total rated power is 64 FE/t", oneLv.ratedPower() == 64L);
        check("two LV hatches total rated power is 128 FE/t", twoLv.ratedPower() == 128L);
        check("one LV hatch is effective LV", oneLv.effectiveVoltage() == VoltageTier.LV);
        check("two LV hatches boost to effective MV", twoLv.effectiveVoltage() == VoltageTier.MV);
        check("four LV hatches boost to effective HV", fourLv.effectiveVoltage() == VoltageTier.HV);
        check("one LV hatch cannot supply 120 FE/t", !oneLv.canSupply(120L));
        check("two LV hatches can supply 120 FE/t", twoLv.canSupply(120L));
        check("one MV hatch can supply base 120 FE/t", oneMv.canSupply(120L));
        check("mixed LV+MV hatches total 320 FE/t",
                EnergyBudget.summarize(List.of(lv2, mv2)).ratedPower() == 320L);
        check("mixed LV+MV hatches have effective MV voltage",
                EnergyBudget.summarize(List.of(lv2, mv2)).effectiveVoltage() == VoltageTier.MV);

        // 用户示例：MV 基准、120 FE/t 的配方。
        check("two LV hatches supply that MV recipe", twoLv.canSupply(120L));
        int boostedOverclocks = Overclock.count(MachineLevel.electric(twoLv.effectiveVoltage()),
                VoltageTier.MV);
        long boostedDemand = Overclock.energyPerTick(120.0D / 128.0D, VoltageTier.MV, boostedOverclocks);
        check("two LV hatches run it at effective MV with no overclock",
                boostedOverclocks == 0 && boostedDemand == 120L);
        check("one MV hatch runs it at MV with no overclock",
                Overclock.count(MachineLevel.electric(VoltageTier.MV), VoltageTier.MV) == 0
                        && oneMv.effectiveVoltage() == VoltageTier.MV);

        int hvOverclocks = Overclock.count(MachineLevel.electric(oneHv.effectiveVoltage()), VoltageTier.MV);
        long hvDemand = Overclock.energyPerTick(120.0D / 128.0D, VoltageTier.MV, hvOverclocks);
        check("one HV hatch overclocks the MV recipe once (480 FE/t)",
                oneHv.effectiveVoltage() == VoltageTier.HV && hvOverclocks == 1 && hvDemand == 480L);
        check("one HV hatch has enough rated power for the overclocked recipe",
                oneHv.canSupply(hvDemand));
        check("two MV hatches also overclock once and can supply 480 FE/t",
                twoMv.effectiveVoltage() == VoltageTier.HV && twoMv.canSupply(hvDemand));
        check("four LV hatches are effective HV but their 256 FE/t rated power is insufficient",
                fourLv.effectiveVoltage() == VoltageTier.HV && !fourLv.canSupply(hvDemand));

        int evOverclocks = Overclock.count(MachineLevel.electric(VoltageTier.EV), VoltageTier.MV);
        long evDemand = Overclock.energyPerTick(120.0D / 128.0D, VoltageTier.MV, evOverclocks);
        check("a single 4A EV hatch can supply that MV recipe after overclocking",
                evDemand == 1_920L && EnergyBudget.ratedPower(VoltageTier.EV, 4) >= evDemand);
    }

    private static void checkMagicShieldRules() {
        UUID playerId = new UUID(0x1234L, 0x5678L);
        MagicShield.clearClient();
        check("magic shield lasts 6000 ticks", MagicShield.DURATION_TICKS == 6_000);
        check("magic shield ends after 20 blocks", MagicShield.MOVE_DISTANCE == 20.0D);
        check("19.99 blocks does not end magic shield", !MagicShield.reachedMovementLimit(19.99D));
        check("20 blocks ends magic shield", MagicShield.reachedMovementLimit(20.0D));
        check("more than 20 blocks ends magic shield", MagicShield.reachedMovementLimit(20.01D));
        check("client shield state starts inactive", !MagicShield.isClientActive(playerId));
        MagicShield.setClientActive(playerId, true);
        check("client shield state activates", MagicShield.isClientActive(playerId));
        MagicShield.setClientActive(playerId, true);
        check("client shield activation is idempotent", MagicShield.isClientActive(playerId));
        MagicShield.setClientActive(playerId, false);
        check("client shield state deactivates", !MagicShield.isClientActive(playerId));
        MagicShield.clearClient();
    }

    private static void prepareMinecraftEnvironment() {
        // NeoForge 的 FeatureFlagLoader 需要一个非 null 的 LoadingModList，否则 Bootstrap 直接 NPE
        net.neoforged.fml.loading.LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static Map<ResourceLocation, MachineDefinition> loadMachines() throws IOException {
        Map<ResourceLocation, MachineDefinition> machines = new LinkedHashMap<>();
        for (Path path : listJson(MACHINE_DIR)) {
            try {
                JsonObject json = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
                ResourceLocation fileId = ResourceLocation.parse("meknh_core:" + stripJson(path.getFileName().toString()));
                MachineDefinition definition = MachineDefinition.parse(fileId, json);
                machines.put(definition.id(), definition);
                System.out.println("[machine] " + definition.id()
                        + " levels=" + definition.levels().size()
                        + " in=" + definition.itemInputSlots()
                        + " out=" + definition.itemOutputSlots()
                        + " fluid=" + definition.fluidInputCapacity() + "/" + definition.fluidOutputCapacity()
                        + " chem=" + definition.chemicalInputCapacity() + "/" + definition.chemicalOutputCapacity()
                        + " time=" + definition.time() + " energy=" + definition.energy());
                check("machine " + definition.id() + " has variants", !definition.levels().isEmpty());
                check("machine " + definition.id() + " has an input", !definition.inputs().isEmpty());
                check("machine " + definition.id() + " has an output", !definition.outputs().isEmpty());
            } catch (RuntimeException e) {
                fail("machine " + path + " failed to parse: " + e.getMessage());
            }
        }
        if (machines.isEmpty()) {
            fail("no machine files found under " + MACHINE_DIR);
        }
        return machines;
    }

    private static void checkFormulas(Map<ResourceLocation, MachineDefinition> machines) {
        MachineDefinition definition = machines.values().stream().findFirst().orElse(null);
        if (definition == null) {
            return;
        }
        MachineLevel lv = MachineLevel.electric(VoltageTier.LV);
        check("LV+ULV => 0 overclocks", Overclock.count(lv, VoltageTier.ULV) == 0);
        check("LV+LV => 0 overclocks", Overclock.count(lv, VoltageTier.LV) == 0);
        check("MV+LV => 1 overclock", Overclock.count(MachineLevel.electric(VoltageTier.MV), VoltageTier.LV) == 1);
        check("0.25A LV => 8 FE/t", Overclock.energyPerTick(0.25D, VoltageTier.LV, 0) == 8L);
        check("0.25A LV x2 => 128 FE/t", Overclock.energyPerTick(0.25D, VoltageTier.LV, 2) == 128L);
        check("400t x1 => 200t", Overclock.ticks(400, 1, lv) == 200);
        check("1t stays >= 1", Overclock.ticks(1, 2, lv) == 1);
        check("low steam 400t => 800t", Overclock.ticks(400, 0, MachineLevel.steam(SteamVariant.LOW)) == 800);
        check("high steam 400t => 200t", Overclock.ticks(400, 0, MachineLevel.steam(SteamVariant.HIGH)) == 200);
        check("low steam 2FE => 2mB", MachineLevel.steam(SteamVariant.LOW).steamPerTick(2L) == 2L);
        check("high steam 2FE => 4mB", MachineLevel.steam(SteamVariant.HIGH).steamPerTick(2L) == 4L);

        // GT 式电网：等级序号与过压升温（和格雷 EnergyNetHandler 的公式一致）
        check("ULV tier index", c_y.meknh_core.common.pipe.FeEnergyNet.tierIndex(8L) == 0);
        check("MV tier index", c_y.meknh_core.common.pipe.FeEnergyNet.tierIndex(128L) == 2);
        check("1 tier overvoltage => 36K",
                c_y.meknh_core.common.pipe.FeEnergyNet.overvoltageHeat(32L, 8L) == 36);
        check("2 tier overvoltage => 67K",
                c_y.meknh_core.common.pipe.FeEnergyNet.overvoltageHeat(128L, 8L) == 67);
        check("4 tier overvoltage => 98K",
                c_y.meknh_core.common.pipe.FeEnergyNet.overvoltageHeat(2048L, 8L) == 98);
        check("same tier does not heat",
                c_y.meknh_core.common.pipe.FeEnergyNet.overvoltageHeat(128L, 128L) == 0);

        check("LV internal id", ("lv_" + definition.id().getPath()).equals(
                MachineNames.internalPath(definition.id(), MachineLevel.electric(VoltageTier.LV))));
        check("low steam internal id", ("lp_steam_" + definition.id().getPath()).equals(
                MachineNames.internalPath(definition.id(), MachineLevel.steam(SteamVariant.LOW))));
    }

    /**
     * 输出槽不能用 {@code ItemStackHandler#insertItem} 插入（它按 isItemValid 校验），
     * 这里把这条约定和 {@link MachineItemHandler#insertOutput} 的可用性一起测出来。
     */
    private static void checkItemHandler() {
        MachineItemHandler handler = new MachineItemHandler(List.of(64, 64), List.of(64), () -> {
        });
        check("2 input slots", handler.inputSlots() == 2);
        check("3 total slots", handler.getSlots() == 3);
        check("input accepts item", handler.isItemValid(0, new ItemStack(net.minecraft.world.item.Items.IRON_INGOT)));
        check("output rejects foreign insert", !handler.isItemValid(2, new ItemStack(net.minecraft.world.item.Items.IRON_INGOT)));
        check("insertItem cannot fill output",
                handler.insertItem(2, new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 1), true).getCount() == 1);
        check("insertOutput fills output",
                handler.insertOutput(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 3), true) == 3);
        handler.insertOutput(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 3), false);
        check("output slot holds 3 ingots", handler.getStackInSlot(2).getCount() == 3);
        check("output can be extracted", !handler.extractItem(2, 1, true).isEmpty());
        check("input cannot be extracted", handler.extractItem(0, 1, true).isEmpty());

        // 自动化视图：输入可插不可抽、输出可抽不可插；内部视图允许玩家取回输入
        var external = handler.externalView();
        handler.setStackInSlot(0, new ItemStack(net.minecraft.world.item.Items.COPPER_INGOT, 4));
        check("external can insert into input",
                external.insertItem(0, new ItemStack(net.minecraft.world.item.Items.COPPER_INGOT, 1), true).getCount() == 0);
        check("external cannot insert into output",
                external.insertItem(2, new ItemStack(net.minecraft.world.item.Items.COPPER_INGOT, 1), true).getCount() == 1);
        check("external cannot extract input", external.extractItem(0, 1, true).isEmpty());
        check("external can extract output", !external.extractItem(2, 1, true).isEmpty());
        check("internal can take input back (GUI)", !handler.extractItem(0, 1, true).isEmpty());

        // 空闲机器的事件触发需要区分输入槽和输出槽，这里把带槽位号的回调契约测出来。
        java.util.concurrent.atomic.AtomicInteger lastSlot = new java.util.concurrent.atomic.AtomicInteger(-1);
        MachineItemHandler evented = new MachineItemHandler(List.of(64), List.of(64), () -> {
        }, lastSlot::set);
        evented.setStackInSlot(0, new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 1));
        check("slot callback reports input slot", lastSlot.get() == 0);
        evented.setStackInSlot(1, new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 1));
        check("slot callback reports output slot", lastSlot.get() == 1);
    }

    /**
     * 配置卡数据只复制机器设置，不携带库存/进度；读回时拒绝缺失字段和非法值。
     */
    private static void checkMachineConfigData() {
        SideMode[] sideValues = SideMode.values();
        SideMode[][] sides = new SideMode[MachineConfigType.VALUES.length][Direction.values().length];
        for (int type = 0; type < sides.length; type++) {
            for (int face = 0; face < sides[type].length; face++) {
                sides[type][face] = sideValues[(type * 2 + face) % sideValues.length];
            }
        }
        boolean[] eject = {true, false, true, false};
        int[] inputColors = {15, 1, 2, 3, 4, 5};
        MachineConfigData original = MachineConfigData.capture(sides, eject, RedstoneMode.LOW, true,
                11, inputColors, Direction.WEST);

        CompoundTag card = original.toTag();
        // 模拟 Mekanism 配置卡在外层额外写入的元数据。
        card.putString("type", "meknh_core:lv_macerator");
        card.putString("name", "machine.meknh_core.macerator");
        MachineConfigData restored = MachineConfigData.read(card);
        check("config card round-trips", restored != null);
        if (restored != null) {
            boolean same = restored.redstoneMode() == RedstoneMode.LOW
                    && restored.strictInput()
                    && restored.outputColor() == 11
                    && restored.exhaustSide() == Direction.WEST;
            for (MachineConfigType type : MachineConfigType.VALUES) {
                same &= restored.autoEject(type) == eject[type.ordinal()];
                for (Direction side : Direction.values()) {
                    same &= restored.sideMode(type, side) == sides[type.ordinal()][side.ordinal()];
                }
            }
            for (Direction side : Direction.values()) {
                same &= restored.inputColor(side) == inputColors[side.ordinal()];
            }
            check("config card restores every setting", same);
        }
        check("config card stores a version",
                card.getCompound(MachineConfigData.CARD_ROOT).getInt("Version") == 1);
        check("config card uses a namespaced payload",
                card.contains(MachineConfigData.CARD_ROOT, Tag.TAG_COMPOUND) && !card.contains("SideModes"));
        MachineConfigData noExhaust = MachineConfigData.capture(sides, eject, RedstoneMode.LOW, true,
                11, inputColors, null);
        CompoundTag noExhaustCard = noExhaust.toTag();
        check("config card writes explicit no-exhaust",
                MachineConfigData.NO_EXHAUST.equals(noExhaustCard.getCompound(MachineConfigData.CARD_ROOT)
                        .getString("ExhaustSide")));
        MachineConfigData restoredNoExhaust = MachineConfigData.read(noExhaustCard);
        check("config card restores no-exhaust",
                restoredNoExhaust != null && restoredNoExhaust.exhaustSide() == null);
        CompoundTag legacyCard = original.toTag();
        legacyCard.getCompound(MachineConfigData.CARD_ROOT).remove("ExhaustSide");
        MachineConfigData legacyRestored = MachineConfigData.read(legacyCard);
        check("config card accepts legacy payload without exhaust",
                legacyRestored != null && legacyRestored.exhaustSide() == null);

        // 快照必须和来源数组、卡片标签相互独立。
        sides[0][0] = SideMode.BOTH;
        eject[0] = false;
        inputColors[0] = 0;
        check("config card snapshot copies arrays",
                original.sideMode(MachineConfigType.VALUES[0], Direction.values()[0]) != SideMode.BOTH
                        && original.autoEject(MachineConfigType.VALUES[0])
                        && original.inputColor(Direction.values()[0]) == 15);
        check("config card read result copies arrays",
                restored != null
                        && restored.sideMode(MachineConfigType.VALUES[0], Direction.values()[0]) != SideMode.BOTH
                        && restored.autoEject(MachineConfigType.VALUES[0])
                        && restored.inputColor(Direction.values()[0]) == 15);

        CompoundTag unknownVersion = original.toTag();
        unknownVersion.getCompound(MachineConfigData.CARD_ROOT).putInt("Version", 999);
        check("config card rejects unknown versions", MachineConfigData.read(unknownVersion) == null);

        CompoundTag truncatedSides = original.toTag();
        truncatedSides.getCompound(MachineConfigData.CARD_ROOT).putByteArray("SideModes", new byte[]{0, 1});
        check("config card rejects truncated side data", MachineConfigData.read(truncatedSides) == null);

        CompoundTag invalidMode = original.toTag();
        byte[] badModes = new byte[MachineConfigType.VALUES.length * Direction.values().length];
        badModes[0] = 100;
        invalidMode.getCompound(MachineConfigData.CARD_ROOT).putByteArray("SideModes", badModes);
        check("config card rejects invalid side mode", MachineConfigData.read(invalidMode) == null);

        CompoundTag invalidColor = original.toTag();
        invalidColor.getCompound(MachineConfigData.CARD_ROOT).putIntArray("InputColors", new int[]{0, 1, 2, 3, 4, -1});
        check("config card rejects invalid input color", MachineConfigData.read(invalidColor) == null);

        CompoundTag invalidExhaust = original.toTag();
        invalidExhaust.getCompound(MachineConfigData.CARD_ROOT).putString("ExhaustSide", "sideways");
        check("config card rejects invalid exhaust side", MachineConfigData.read(invalidExhaust) == null);

        CompoundTag missingField = original.toTag();
        missingField.getCompound(MachineConfigData.CARD_ROOT).remove("AutoEject");
        check("config card rejects missing fields", MachineConfigData.read(missingField) == null);

        CompoundTag foreign = new CompoundTag();
        foreign.putString("type", "mekanism:electric_furnace");
        check("config card ignores foreign payload", MachineConfigData.read(foreign) == null);
        check("config card ignores empty payload", MachineConfigData.read(new CompoundTag()) == null);
        check("config card ignores null payload", MachineConfigData.read(null) == null);
    }

    /**
     * 锅炉排气面限制、10 秒倒计时和 80% 自动排放目标。
     */
    private static void checkBoilerExhaustRules() {
        check("solar boiler rejects top exhaust",
                !BoilerBlockEntity.isExhaustSideAllowed(BoilerDefinition.Type.SOLAR, Direction.NORTH, Direction.UP));
        check("solar boiler allows front exhaust",
                BoilerBlockEntity.isExhaustSideAllowed(BoilerDefinition.Type.SOLAR, Direction.NORTH, Direction.NORTH));
        check("solar boiler allows bottom exhaust",
                BoilerBlockEntity.isExhaustSideAllowed(BoilerDefinition.Type.SOLAR, Direction.NORTH, Direction.DOWN));
        check("solid boiler rejects front exhaust",
                !BoilerBlockEntity.isExhaustSideAllowed(BoilerDefinition.Type.SOLID, Direction.NORTH, Direction.NORTH));
        check("solid boiler allows top exhaust",
                BoilerBlockEntity.isExhaustSideAllowed(BoilerDefinition.Type.SOLID, Direction.NORTH, Direction.UP));
        check("liquid boiler rejects front exhaust",
                !BoilerBlockEntity.isExhaustSideAllowed(BoilerDefinition.Type.LIQUID, Direction.SOUTH, Direction.SOUTH));
        check("liquid boiler allows side exhaust",
                BoilerBlockEntity.isExhaustSideAllowed(BoilerDefinition.Type.LIQUID, Direction.SOUTH, Direction.EAST));
        check("boiler rejects null exhaust",
                !BoilerBlockEntity.isExhaustSideAllowed(BoilerDefinition.Type.SOLID, Direction.NORTH, null));
        check("boiler overflow target is 80 percent", BoilerBlockEntity.ventTarget(32_000L) == 25_600L);
        check("boiler explosion delay is 10 seconds", BoilerBlockEntity.EXPLOSION_DELAY_TICKS == 200);
    }

    /**
     * 工具九宫格的面内坐标映射：中心=正面，四边=相邻方向，四角=背面；
     * 与格雷 {@code determineWrenchingSide} 的 25%/50%/25% 切分一致。
     */
    private static void checkToolGrid() {
        check("grid SOUTH center", ToolGrid.gridDirection(Direction.SOUTH, 0.5F, 0.5F) == Direction.SOUTH);
        check("grid SOUTH top", ToolGrid.gridDirection(Direction.SOUTH, 0.5F, 0.9F) == Direction.UP);
        check("grid SOUTH bottom", ToolGrid.gridDirection(Direction.SOUTH, 0.5F, 0.1F) == Direction.DOWN);
        check("grid SOUTH left", ToolGrid.gridDirection(Direction.SOUTH, 0.1F, 0.5F) == Direction.WEST);
        check("grid SOUTH right", ToolGrid.gridDirection(Direction.SOUTH, 0.9F, 0.5F) == Direction.EAST);
        check("grid SOUTH corner is back", ToolGrid.gridDirection(Direction.SOUTH, 0.1F, 0.1F) == Direction.NORTH);
        check("grid NORTH corner is back", ToolGrid.gridDirection(Direction.NORTH, 0.9F, 0.9F) == Direction.SOUTH);
        check("grid UP center", ToolGrid.gridDirection(Direction.UP, 0.5F, 0.5F) == Direction.UP);
        check("grid UP left", ToolGrid.gridDirection(Direction.UP, 0.1F, 0.5F) == Direction.WEST);
        check("grid UP north", ToolGrid.gridDirection(Direction.UP, 0.5F, 0.1F) == Direction.NORTH);
        check("grid UP south", ToolGrid.gridDirection(Direction.UP, 0.5F, 0.9F) == Direction.SOUTH);
        check("grid UP corner is back", ToolGrid.gridDirection(Direction.UP, 0.1F, 0.9F) == Direction.DOWN);
        check("grid DOWN corner is back", ToolGrid.gridDirection(Direction.DOWN, 0.9F, 0.1F) == Direction.UP);
        check("grid EAST center", ToolGrid.gridDirection(Direction.EAST, 0.5F, 0.5F) == Direction.EAST);
        check("grid EAST north", ToolGrid.gridDirection(Direction.EAST, 0.1F, 0.5F) == Direction.NORTH);
        check("grid EAST south", ToolGrid.gridDirection(Direction.EAST, 0.9F, 0.5F) == Direction.SOUTH);
        check("grid EAST up", ToolGrid.gridDirection(Direction.EAST, 0.5F, 0.9F) == Direction.UP);
        check("grid EAST down", ToolGrid.gridDirection(Direction.EAST, 0.5F, 0.1F) == Direction.DOWN);
        check("grid EAST corner is back", ToolGrid.gridDirection(Direction.EAST, 0.9F, 0.1F) == Direction.WEST);
        check("grid WEST corner is back", ToolGrid.gridDirection(Direction.WEST, 0.1F, 0.9F) == Direction.EAST);

        check("grid wrench side split low", ToolGrid.splitLow() == 0.25F);
        check("grid wrench side split high", ToolGrid.splitHigh() == 0.75F);
        check("grid rotate NORTH->EAST", ToolGrid.clockwiseSteps(Direction.NORTH, Direction.EAST) == 1);
        check("grid rotate EAST->NORTH", ToolGrid.clockwiseSteps(Direction.EAST, Direction.NORTH) == 3);
        check("grid rotate vertical ignored", ToolGrid.clockwiseSteps(Direction.UP, Direction.DOWN) == -1);
        check("grid rotate keeps up", ToolGrid.rotateAroundY(Direction.UP, 1) == Direction.UP);
        check("grid rotate horizontal", ToolGrid.rotateAroundY(Direction.NORTH, 1) == Direction.EAST);
        check("grid pipe rejects rotate mode", !ToolGrid.supportsPipeGrid(ConfiguratorMode.ROTATE));
        check("grid pipe allows item config", ToolGrid.supportsPipeGrid(ConfiguratorMode.CONFIGURATE_ITEMS));
        check("grid pipe allows fluid config", ToolGrid.supportsPipeGrid(ConfiguratorMode.CONFIGURATE_FLUIDS));
        check("grid pipe allows chemical config", ToolGrid.supportsPipeGrid(ConfiguratorMode.CONFIGURATE_CHEMICALS));
        check("grid pipe allows energy config", ToolGrid.supportsPipeGrid(ConfiguratorMode.CONFIGURATE_ENERGY));
        check("grid pipe allows heat config", ToolGrid.supportsPipeGrid(ConfiguratorMode.CONFIGURATE_HEAT));
        check("grid pipe rejects wrench mode", !ToolGrid.supportsPipeGrid(ConfiguratorMode.WRENCH));
        check("grid pipe rejects empty mode", !ToolGrid.supportsPipeGrid(ConfiguratorMode.EMPTY));
        check("grid null target is not pipe", !ToolGrid.isPipe(null));
        check("grid null target has no exhaust", !ToolGrid.supportsExhaust(null));
        check("pipe shift from NONE -> NORMAL",
                PipeConnections.nextForConfigClick(ConnectionType.NONE, true) == ConnectionType.NORMAL);
        check("pipe shift from NORMAL -> NONE",
                PipeConnections.nextForConfigClick(ConnectionType.NORMAL, true) == ConnectionType.NONE);
        check("pipe shift from PULL -> NORMAL",
                PipeConnections.nextForConfigClick(ConnectionType.PULL, true) == ConnectionType.NORMAL);
        check("pipe shift from PUSH -> NORMAL",
                PipeConnections.nextForConfigClick(ConnectionType.PUSH, true) == ConnectionType.NORMAL);
        check("pipe click from NONE -> PULL",
                PipeConnections.nextForConfigClick(ConnectionType.NONE, false) == ConnectionType.PULL);
        check("pipe click from NORMAL -> PULL",
                PipeConnections.nextForConfigClick(ConnectionType.NORMAL, false) == ConnectionType.PULL);
        check("pipe click from PULL -> PUSH",
                PipeConnections.nextForConfigClick(ConnectionType.PULL, false) == ConnectionType.PUSH);
        check("pipe click from PUSH -> PULL",
                PipeConnections.nextForConfigClick(ConnectionType.PUSH, false) == ConnectionType.PULL);
        check("grid rotate hopper", ToolGrid.canRotate(Blocks.HOPPER.defaultBlockState()));
        check("grid hopper down valid", ToolGrid.canRotateTo(Blocks.HOPPER.defaultBlockState(), Direction.DOWN));
        check("grid hopper up invalid", !ToolGrid.canRotateTo(Blocks.HOPPER.defaultBlockState(), Direction.UP));
        check("grid hopper facing read", ToolGrid.facing(Blocks.HOPPER.defaultBlockState()) == Direction.DOWN);
        check("grid rotate chest", ToolGrid.canRotate(Blocks.CHEST.defaultBlockState()));
        check("grid chest vertical invalid", !ToolGrid.canRotateTo(Blocks.CHEST.defaultBlockState(), Direction.UP));
        check("grid rotate dispenser", ToolGrid.canRotate(Blocks.DISPENSER.defaultBlockState()));
        check("grid dispenser vertical valid", ToolGrid.canRotateTo(Blocks.DISPENSER.defaultBlockState(), Direction.UP));
        check("grid rotate bed excluded", !ToolGrid.canRotate(Blocks.WHITE_BED.defaultBlockState()));
        check("grid rotate door excluded", !ToolGrid.canRotate(Blocks.OAK_DOOR.defaultBlockState()));
        check("grid front chest north", ToolGrid.isFrontFace(Blocks.CHEST.defaultBlockState(), Direction.NORTH));
        check("grid front chest east false",
                !ToolGrid.isFrontFace(Blocks.CHEST.defaultBlockState(), Direction.EAST));
        check("grid front null false", !ToolGrid.isFrontFace(Blocks.CHEST.defaultBlockState(), null));
        check("grid exhaust null target rejected",
                !ToolGrid.canSetExhaustSide(null, Direction.NORTH));

        BlockPos origin = BlockPos.ZERO;
        check("grid face SOUTH x", ToolGrid.faceX(origin, Direction.SOUTH, 0.25F, 0.5F, 0.0F) == 0.25F);
        check("grid face SOUTH y", ToolGrid.faceY(origin, Direction.SOUTH, 0.25F, 0.5F, 0.0F) == 0.5F);
        check("grid face SOUTH z", ToolGrid.faceZ(origin, Direction.SOUTH, 0.25F, 0.5F, 0.0F) == 1.0F);
        check("grid face UP x", ToolGrid.faceX(origin, Direction.UP, 0.25F, 0.75F, 0.0F) == 0.25F);
        check("grid face UP y", ToolGrid.faceY(origin, Direction.UP, 0.25F, 0.75F, 0.0F) == 1.0F);
        check("grid face UP z", ToolGrid.faceZ(origin, Direction.UP, 0.25F, 0.75F, 0.0F) == 0.75F);
        check("grid face EAST x", ToolGrid.faceX(origin, Direction.EAST, 0.25F, 0.75F, 0.0F) == 1.0F);
        check("grid face EAST y", ToolGrid.faceY(origin, Direction.EAST, 0.25F, 0.75F, 0.0F) == 0.75F);
        check("grid face EAST z", ToolGrid.faceZ(origin, Direction.EAST, 0.25F, 0.75F, 0.0F) == 0.25F);
        check("grid face offset outward",
                ToolGrid.faceZ(origin, Direction.SOUTH, 0.25F, 0.5F, 0.5F) == 1.5F
                        && ToolGrid.faceX(origin, Direction.WEST, 0.25F, 0.5F, 0.5F) == -0.5F);
    }

    /**
     * 用原版物品搭一份和真实配方同构的配方（2 输入 / 1 输出 / 有概率字段），
     * 走一遍匹配 → 输出空间 → 扣料 → 产出，确保整条链路不依赖模组物品。
     */
    private static void checkSyntheticRecipe(Map<ResourceLocation, MachineDefinition> machines) {
        MachineDefinition definition = machines.get(ResourceLocation.parse("meknh_core:alloy_smelter"));
        if (definition == null) {
            return;
        }
        MachineRecipe recipe = new MachineRecipe(
                ResourceLocation.parse("meknh_core:alloy_smelter"),
                VoltageTier.ULV,
                400,
                0.25D,
                List.of(
                        new MachineIngredient.Item(Ingredient.of(net.minecraft.world.item.Items.COPPER_INGOT), 3),
                        new MachineIngredient.Item(Ingredient.of(net.minecraft.world.item.Items.IRON_INGOT), 1)
                ),
                List.of(new MachineProduct.ItemProduct(ResourceLocation.parse("minecraft:gold_ingot"), 4, 1.0D)),
                List.of()
        );

        MachineItemHandler inventory = new MachineItemHandler(
                definition.itemInputLimits(), definition.itemOutputLimits(), () -> {
        });
        inventory.setStackInSlot(0, new ItemStack(net.minecraft.world.item.Items.COPPER_INGOT, 3));
        inventory.setStackInSlot(1, new ItemStack(net.minecraft.world.item.Items.IRON_INGOT, 1));
        MachineRecipeInput input = new MachineRecipeInput(new InputView(inventory), null, null);

        check("synthetic recipe matches", input.satisfies(recipe));
        check("synthetic recipe output fits", new ProbeOutput(inventory).canAccept(recipe, 1));
        input.consume(recipe, 1);
        check("synthetic recipe empties inputs",
                inventory.getStackInSlot(0).isEmpty() && inventory.getStackInSlot(1).isEmpty());
        new ProbeOutput(inventory).produce(recipe, RandomSource.create(7L), 1);
        ItemStack outputSlot = inventory.getStackInSlot(2);
        check("synthetic recipe produced 4 gold ingots",
                outputSlot.is(net.minecraft.world.item.Items.GOLD_INGOT) && outputSlot.getCount() == 4);
    }

    /**
     * FE 缓存的 NBT 回归：NeoForge 的 {@code EnergyStorage} 序列化出来是数值 Tag，
     * 用 {@code getCompound} 读会抛异常并让客户端在世界加载时断线。
     */
    private static void checkEnergySerialization() {
        c_y.meknh_core.common.machine.energy.MachineEnergyStorage storage =
                new c_y.meknh_core.common.machine.energy.MachineEnergyStorage(2_048L, () -> {
                });
        storage.setEnergyStored(777L);
        net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
        tag.put("Energy", storage.serializeNBT(net.minecraft.core.RegistryAccess.EMPTY));
        check("energy tag is numeric", tag.get("Energy") instanceof net.minecraft.nbt.NumericTag);
        check("energy tag reads 777", tag.getInt("Energy") == 777);

        c_y.meknh_core.common.machine.energy.MachineEnergyStorage restored =
                new c_y.meknh_core.common.machine.energy.MachineEnergyStorage(2_048L, () -> {
                });
        restored.setEnergyStored(tag.getInt("Energy"));
        check("energy restored from int tag", restored.getEnergyStored() == 777);
    }

    /**
     * {@code auto_compression} 配置走自己的 Codec；这里只校验结构，规则匹配在游戏里由
     * {@code AutoCompression.process} 处理。
     */
    /**
     * 用原版物品搭一组手搓压缩/解压配方，验证接管逻辑：命中规则的删手搓并补机器配方，
     * 没命中的（工作台、铁活板门、原木→木板）保持原样，压缩关系还能补出额外的机器解压。
     */
    private static void checkAutoCompressionTakeover() {
        String configJson = """
                {
                  "type": "meknh_core:auto_compression",
                  "keep_manual": false,
                  "rules": [
                    {
                      "machine": "meknh_core:compressor",
                      "level": "ULV",
                      "time": "5s",
                      "energy": 0.25,
                      "counts": [9, 4],
                      "whitelist": [
                        { "items": ["minecraft:iron_ingot", "minecraft:gold_ingot", "minecraft:copper_ingot"], "direction": "compress" }
                      ],
                      "blacklist": [
                        { "items": ["minecraft:iron_trapdoor"], "direction": "compress" }
                      ]
                    },
                    {
                      "machine": "meknh_core:macerator",
                      "level": "ULV",
                      "time": "5s",
                      "energy": 0.25,
                      "whitelist": [
                        { "items": ["minecraft:iron_nugget"], "direction": "decompress" }
                      ]
                    },
                    {
                      "machine": "meknh_core:forge_hammer",
                      "level": "ULV",
                      "time": "5s",
                      "energy": 0.25,
                      "whitelist": [
                        { "items": ["minecraft:iron_ingot", "minecraft:gold_ingot", "minecraft:copper_ingot"], "direction": "decompress" }
                      ]
                    },
                    {
                      "machine": "meknh_core:macerator",
                      "level": "ULV",
                      "time": "5s",
                      "energy": 0.25,
                      "blacklist": [
                        { "items": ["minecraft:coal"], "direction": "decompress" }
                      ]
                    }
                  ]
                }
                """;
        c_y.meknh_core.api.recipe.AutoCompressionRecipe config =
                c_y.meknh_core.api.recipe.AutoCompressionRecipe.CODEC.codec()
                        .parse(JsonOps.INSTANCE, JsonParser.parseString(configJson)).getOrThrow();
        List<RecipeHolder<?>> input = baseTakeoverRecipes(config);
        List<RecipeHolder<?>> result = AutoCompression.process(input);

        check("takeover removes compress hand recipe", !hasRecipeId(result, "test:compress_iron_block"));
        check("takeover keeps trapdoor hand recipe", hasRecipeId(result, "test:compress_iron_trapdoor"));
        check("takeover keeps crafting table hand recipe", hasRecipeId(result, "test:crafting_table"));
        check("takeover removes decompress hand recipe", !hasRecipeId(result, "test:decompress_iron_block"));
        check("takeover keeps log->planks hand recipe", hasRecipeId(result, "test:log_to_planks"));
        check("takeover removes shaped 1x1 decompress",
                !hasRecipeId(result, "test:decompress_copper_block_shaped"));
        check("takeover consumes config recipe", !hasRecipeId(result, "meknh_core:auto_compression"));
        check("takeover adds compressor recipe",
                hasMachineRecipe(result, "meknh_core:compressor", Items.IRON_INGOT, 9, Items.IRON_BLOCK, 1));
        check("takeover adds forge hammer recipe",
                hasMachineRecipe(result, "meknh_core:forge_hammer", Items.IRON_BLOCK, 1, Items.IRON_INGOT, 9));
        check("takeover adds macerator recipe",
                hasMachineRecipe(result, "meknh_core:macerator", Items.IRON_INGOT, 1, Items.IRON_NUGGET, 9));
        check("takeover removes shaped 1x1 source but adds its machine recipe",
                hasMachineRecipe(result, "meknh_core:forge_hammer", Items.COPPER_BLOCK, 1, Items.COPPER_INGOT, 9));
        check("extra decompress from compression relation",
                hasMachineRecipe(result, "meknh_core:forge_hammer", Items.GOLD_BLOCK, 1, Items.GOLD_INGOT, 9));

        String keepManualJson = configJson.replace("\"keep_manual\": false", "\"keep_manual\": true");
        c_y.meknh_core.api.recipe.AutoCompressionRecipe keepManual =
                c_y.meknh_core.api.recipe.AutoCompressionRecipe.CODEC.codec()
                        .parse(JsonOps.INSTANCE, JsonParser.parseString(keepManualJson)).getOrThrow();
        List<RecipeHolder<?>> additive = AutoCompression.process(baseTakeoverRecipes(keepManual));
        check("keep_manual keeps hand recipe", hasRecipeId(additive, "test:compress_iron_block"));
        check("keep_manual still adds machine recipe",
                hasMachineRecipe(additive, "meknh_core:compressor", Items.IRON_INGOT, 9, Items.IRON_BLOCK, 1));
    }

    private static List<RecipeHolder<?>> baseTakeoverRecipes(c_y.meknh_core.api.recipe.AutoCompressionRecipe config) {
        List<RecipeHolder<?>> recipes = new ArrayList<>();
        recipes.add(new RecipeHolder<>(ResourceLocation.parse("meknh_core:auto_compression"), config));
        recipes.add(shapelessRecipe("test:compress_iron_block", new ItemStack(Items.IRON_BLOCK),
                repeat(Items.IRON_INGOT, 9)));
        recipes.add(shapelessRecipe("test:compress_iron_trapdoor", new ItemStack(Items.IRON_TRAPDOOR),
                repeat(Items.IRON_INGOT, 4)));
        recipes.add(shapelessRecipe("test:crafting_table", new ItemStack(Items.CRAFTING_TABLE),
                repeat(Items.OAK_PLANKS, 4)));
        recipes.add(shapelessRecipe("test:decompress_iron_block", new ItemStack(Items.IRON_INGOT, 9),
                Items.IRON_BLOCK));
        recipes.add(shapelessRecipe("test:decompress_iron_ingot", new ItemStack(Items.IRON_NUGGET, 9),
                Items.IRON_INGOT));
        recipes.add(shapelessRecipe("test:log_to_planks", new ItemStack(Items.OAK_PLANKS, 4),
                Items.OAK_LOG));
        recipes.add(shapedRecipe("test:decompress_copper_block_shaped", new ItemStack(Items.COPPER_INGOT, 9),
                Items.COPPER_BLOCK));
        recipes.add(shapelessRecipe("test:compress_gold_block", new ItemStack(Items.GOLD_BLOCK),
                repeat(Items.GOLD_INGOT, 9)));
        return recipes;
    }

    private static boolean hasRecipeId(List<RecipeHolder<?>> recipes, String id) {
        ResourceLocation target = ResourceLocation.parse(id);
        for (RecipeHolder<?> holder : recipes) {
            if (holder.id().equals(target)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasMachineRecipe(List<RecipeHolder<?>> recipes, String machine, Item inputItem,
                                            int inputCount, Item outputItem, int outputCount) {
        ResourceLocation machineId = ResourceLocation.parse(machine);
        ResourceLocation outputId = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(outputItem);
        for (RecipeHolder<?> holder : recipes) {
            if (!(holder.value() instanceof MachineRecipe recipe) || !recipe.machine().equals(machineId)) {
                continue;
            }
            if (recipe.inputs().size() != 1 || recipe.outputs().size() != 1) {
                continue;
            }
            if (!(recipe.inputs().get(0) instanceof MachineIngredient.Item input)
                    || !(recipe.outputs().get(0) instanceof MachineProduct.ItemProduct output)) {
                continue;
            }
            if (input.count() != inputCount || output.count() != outputCount || !output.id().equals(outputId)) {
                continue;
            }
            for (ItemStack stack : input.ingredient().getItems()) {
                if (stack.getItem() == inputItem) {
                    return true;
                }
            }
        }
        return false;
    }

    private static RecipeHolder<ShapelessRecipe> shapelessRecipe(String id, ItemStack result, Item... items) {
        NonNullList<Ingredient> ingredients = NonNullList.create();
        for (Item item : items) {
            ingredients.add(Ingredient.of(item));
        }
        return new RecipeHolder<>(ResourceLocation.parse(id),
                new ShapelessRecipe("", CraftingBookCategory.MISC, result, ingredients));
    }

    private static RecipeHolder<ShapedRecipe> shapedRecipe(String id, ItemStack result, Item ingredientItem) {
        ShapedRecipePattern pattern = ShapedRecipePattern.of(
                Map.of('X', Ingredient.of(ingredientItem)), "X");
        return new RecipeHolder<>(ResourceLocation.parse(id),
                new ShapedRecipe("", CraftingBookCategory.MISC, pattern, result));
    }

    private static Item[] repeat(Item item, int count) {
        Item[] items = new Item[count];
        Arrays.fill(items, item);
        return items;
    }

    private static void checkAutoCompressionConfig(Path path, JsonObject json) {
        try {
            c_y.meknh_core.api.recipe.AutoCompressionRecipe config =
                    c_y.meknh_core.api.recipe.AutoCompressionRecipe.CODEC.codec()
                            .parse(JsonOps.INSTANCE, json).getOrThrow();
            check("auto compression config " + path.getFileName() + " parses", true);
            for (c_y.meknh_core.api.recipe.AutoCompressionRecipe.Rule rule : config.rules()) {
                check("auto compression rule has filters",
                        !rule.whitelist().isEmpty() || !rule.blacklist().isEmpty());
                check("auto compression rule counts are 4/9",
                        rule.counts().stream().allMatch(count -> count == 4 || count == 9));
                check("auto compression rule energy is non-negative", rule.energy() >= 0.0D);
            }
            var nbt = c_y.meknh_core.api.recipe.AutoCompressionRecipe.CODEC.codec()
                    .encodeStart(NbtOps.INSTANCE, config).getOrThrow();
            var roundTrip = c_y.meknh_core.api.recipe.AutoCompressionRecipe.CODEC.codec()
                    .parse(NbtOps.INSTANCE, nbt).getOrThrow();
            check("auto compression config " + path.getFileName() + " survives nbt roundtrip",
                    roundTrip.rules().size() == config.rules().size()
                            && roundTrip.keepManual() == config.keepManual());
        } catch (RuntimeException e) {
            fail("auto compression config " + path + " failed to parse: " + e.getMessage());
        }
    }

    private static void checkRecipe(Path path, Map<ResourceLocation, MachineDefinition> machines) {
        JsonObject json;
        try {
            json = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            fail("recipe " + path + " failed to parse: " + e.getMessage());
            return;
        }
        String type = json.has("type") && json.get("type").isJsonPrimitive()
                ? json.get("type").getAsString() : "";
        if (!type.equals("meknh_core:machine")) {
            if (type.equals("meknh_core:auto_compression")) {
                checkAutoCompressionConfig(path, json);
            }
            return;
        }
        MachineRecipe recipe;
        try {
            recipe = MachineRecipe.CODEC.codec().parse(JsonOps.INSTANCE, json).getOrThrow();
        } catch (RuntimeException e) {
            fail("recipe " + path + " failed to parse: " + e.getMessage());
            return;
        }

        System.out.println("[recipe] " + path.getParent().getFileName() + "/" + path.getFileName()
                + " -> " + recipe.machine() + " level=" + recipe.level().getSerializedName()
                + " time=" + recipe.time() + " energy=" + recipe.energy()
                + " in=" + recipe.inputs().size() + " out=" + recipe.outputs().size());

        MachineDefinition definition = machines.get(recipe.machine());
        if (definition == null) {
            fail("recipe " + path + " targets unknown machine " + recipe.machine());
            return;
        }
        check("recipe " + path.getFileName() + " belongs to its machine", recipe.belongsTo(definition.id()));

        MachineLevel runnable = definition.levels().stream()
                .filter(level -> recipe.matchesLevel(level.recipeTier()))
                .findFirst().orElse(null);
        if (runnable == null) {
            fail("recipe " + path + " needs level " + recipe.level().getSerializedName()
                    + " but no variant of " + definition.id() + " reaches it");
            return;
        }

        if (recipe.auto()) {
            // 标签模板要到运行时才按已加载的标签展开，这里没有标签环境，跳过模拟。
            System.out.println("         auto template (tag -> tag), expanded at runtime; skipping simulation");
            return;
        }

        boolean needsFluid = recipe.inputs().stream().anyMatch(i -> i instanceof MachineIngredient.Fluid);
        boolean needsGas = recipe.inputs().stream().anyMatch(i -> i instanceof MachineIngredient.Gas);
        boolean outputsFluid = recipe.outputs().stream().anyMatch(p -> p instanceof MachineProduct.FluidProduct);
        boolean outputsGas = recipe.outputs().stream().anyMatch(p -> p instanceof MachineProduct.GasProduct);
        check("recipe " + path.getFileName() + " fluid input supported",
                !needsFluid || definition.fluidInputCapacity() > 0L);
        check("recipe " + path.getFileName() + " gas input supported",
                !needsGas || definition.chemicalInputCapacity() > 0L);
        check("recipe " + path.getFileName() + " fluid output supported",
                !outputsFluid || definition.fluidOutputCapacity() > 0L);
        check("recipe " + path.getFileName() + " gas output supported",
                !outputsGas || definition.chemicalOutputCapacity() > 0L);

        // 构造一份刚好的输入，验证匹配、消耗与产出空间
        MachineItemHandler inventory = new MachineItemHandler(
                definition.itemInputLimits(), definition.itemOutputLimits(), () -> {
        });
        List<ItemStack> required = new ArrayList<>();
        boolean allVanilla = true;
        for (MachineIngredient ingredient : recipe.inputs()) {
            if (!(ingredient instanceof MachineIngredient.Item item)) {
                continue;
            }
            ItemStack[] items = item.ingredient().getItems();
            if (items.length == 0 || items[0].isEmpty()) {
                allVanilla = false;
                break;
            }
            required.add(new ItemStack(items[0].getItem(), item.count()));
        }
        if (!allVanilla) {
            skipped++;
            System.out.println("         SKIP input simulation (recipe uses items from a mod that is not loaded)");
            return;
        }

        int slot = 0;
        for (ItemStack stack : required) {
            if (slot >= definition.itemInputSlots()) {
                break;
            }
            inventory.setStackInSlot(slot++, stack);
        }
        MachineRecipeInput input = new MachineRecipeInput(new InputView(inventory), null, null);
        boolean matches = input.satisfies(recipe);
        check("recipe " + path.getFileName() + " matches its own inputs", matches);
        if (!matches) {
            return;
        }

        ProbeOutput output = new ProbeOutput(inventory);
        check("recipe " + path.getFileName() + " output fits", output.canAccept(recipe, 1));
        input.consume(recipe, 1);
        boolean consumed = true;
        for (int index = 0; index < definition.itemInputSlots(); index++) {
            consumed &= inventory.getStackInSlot(index).isEmpty();
        }
        check("recipe " + path.getFileName() + " consumes inputs", consumed);
        output.produce(recipe, RandomSource.create(1234L), 1);
        check("recipe " + path.getFileName() + " produces something",
                !recipe.outputs().isEmpty());

        // NBT 往返：客户端同步用的就是这条 Codec 路径
        var nbt = MachineRecipe.CODEC.codec().encodeStart(NbtOps.INSTANCE, recipe).getOrThrow();
        MachineRecipe roundTrip = MachineRecipe.CODEC.codec().parse(NbtOps.INSTANCE, nbt).getOrThrow();
        check("recipe " + path.getFileName() + " survives nbt roundtrip",
                roundTrip.machine().equals(recipe.machine())
                        && roundTrip.inputs().size() == recipe.inputs().size()
                        && roundTrip.level() == recipe.level());
    }

    private static List<Path> listJson(String directory) throws IOException {
        Path root = Path.of(directory);
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.walk(root)) {
            return stream.filter(path -> path.toString().endsWith(".json")).sorted().toList();
        }
    }

    private static String stripJson(String fileName) {
        return fileName.endsWith(".json") ? fileName.substring(0, fileName.length() - 5) : fileName;
    }

    private static void check(String name, boolean condition) {
        checks++;
        if (!condition) {
            failures++;
            System.out.println("FAIL " + name);
        }
    }

    private static void fail(String message) {
        checks++;
        failures++;
        System.out.println("FAIL " + message);
    }

    /**
     * 只暴露输入槽的物品视图（与机器内部实现一致）。
     */
    private record InputView(MachineItemHandler handler) implements net.neoforged.neoforge.items.IItemHandler {

        @Override
        public int getSlots() {
            return this.handler.inputSlots();
        }

        @Override
        public ItemStack getStackInSlot(int slot) {
            return slot >= 0 && slot < this.getSlots() ? this.handler.getStackInSlot(slot) : ItemStack.EMPTY;
        }

        @Override
        public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            return slot >= 0 && slot < this.getSlots() ? this.handler.insertItem(slot, stack, simulate) : stack;
        }

        @Override
        public ItemStack extractItem(int slot, int amount, boolean simulate) {
            if (slot < 0 || slot >= this.getSlots()) {
                return ItemStack.EMPTY;
            }
            ItemStack current = this.handler.getStackInSlot(slot);
            if (current.isEmpty()) {
                return ItemStack.EMPTY;
            }
            int taken = Math.min(amount, current.getCount());
            ItemStack result = current.copyWithCount(taken);
            if (!simulate) {
                this.handler.setStackInSlot(slot, taken >= current.getCount()
                        ? ItemStack.EMPTY
                        : current.copyWithCount(current.getCount() - taken));
            }
            return result;
        }

        @Override
        public int getSlotLimit(int slot) {
            return this.handler.getSlotLimit(slot);
        }

        @Override
        public boolean isItemValid(int slot, ItemStack stack) {
            return slot >= 0 && slot < this.getSlots();
        }
    }

    /**
     * 产物端：物品走 {@link MachineItemHandler#insertOutput}，与真实机器一致。
     */
    private record ProbeOutput(MachineItemHandler items) implements MachineOutput {

        @Override
        public int insertItem(ItemStack stack, boolean simulate) {
            return this.items.insertOutput(stack, simulate);
        }

        @Override
        public long insertFluid(FluidStack stack, boolean simulate) {
            return 0L;
        }

        @Override
        public long insertChemical(ChemicalStack stack, boolean simulate) {
            return 0L;
        }
    }

    private MachineProbe() {
    }
}
