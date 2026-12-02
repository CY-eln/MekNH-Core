package c_y.meknh_core.client.jei;

import c_y.meknh_core.MekNHCore;
import c_y.meknh_core.api.machine.MachineRegistration;
import c_y.meknh_core.api.recipe.MachineRecipe;
import c_y.meknh_core.api.recipe.MachineRecipes;
import c_y.meknh_core.common.generator.boiler.BoilerScreen;
import c_y.meknh_core.common.gui.screen.MachineScreen;
import c_y.meknh_core.common.recipe.MachineRecipeLookup;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.constants.RecipeTypes;
import mezz.jei.api.gui.builder.IClickableIngredientFactory;
import mezz.jei.api.gui.handlers.IGuiContainerHandler;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.runtime.IClickableIngredient;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import org.jetbrains.annotations.Nullable;

/**
 * 让 JEI 识别 GUI 中非物品槽位里的流体/化学品，并显示本模组机器配方。
 */
@JeiPlugin
public final class MeknhJeiPlugin implements IModPlugin {

    private static final ResourceLocation UID = MekNHCore.rl("jei");
    private final List<StructureInfoCategory> structureCategories = new ArrayList<>();
    private final List<MachineRecipeCategory> machineCategories = new ArrayList<>();
    private final List<MultiblockRecipeCategory> multiblockCategories = new ArrayList<>();

    @Nullable
    private static IJeiRuntime jeiRuntime;
    private static final Map<ResourceLocation, RecipeType<MachineRecipe>> MACHINE_TYPES = new HashMap<>();
    private static final Map<ResourceLocation, RecipeType<MachineRecipe>> MULTIBLOCK_TYPES = new HashMap<>();
    /**
     * 只读原版配方的机器/多方块 → 它合并进的原版 JEI 分类。
     *
     * <p>例如熔炉（低压/高压蒸汽、电力）与多方块蒸汽熔炼炉都只读 {@code minecraft:smelting}，
     * 再给它们各开一页只会和原版熔炉页重复，所以这里登记为「合并」，只作为原版分类的催化剂。</p>
     */
    private static final Map<ResourceLocation, RecipeType<?>> MERGED_TYPES = new HashMap<>();

    /**
     * GUI 进度条点击入口：打开单方块机器对应的 JEI 配方页。
     *
     * @return JEI 不可用/没有分类时返回 {@code false}
     */
    public static boolean openMachineRecipes(ResourceLocation machineId) {
        return openCategory(MACHINE_TYPES.get(machineId)) || openCategory(MERGED_TYPES.get(machineId));
    }

    /**
     * GUI 进度条点击入口：打开多方块对应的 JEI 配方页。
     */
    public static boolean openMultiblockRecipes(ResourceLocation multiblockId) {
        return openCategory(MULTIBLOCK_TYPES.get(multiblockId)) || openCategory(MERGED_TYPES.get(multiblockId));
    }

    /** Open recipes producing the displayed material, without binding an inventory slot. */
    public static boolean openItemRecipes(net.minecraft.world.item.ItemStack stack) {
        if (jeiRuntime == null || stack.isEmpty()) return false;
        var focus = jeiRuntime.getJeiHelpers().getFocusFactory().createFocus(
                mezz.jei.api.recipe.RecipeIngredientRole.OUTPUT,
                mezz.jei.api.constants.VanillaTypes.ITEM_STACK, stack.copyWithCount(1));
        jeiRuntime.getRecipesGui().show(java.util.List.of(focus));
        return true;
    }

    private static boolean openCategory(@Nullable RecipeType<?> recipeType) {
        if (jeiRuntime == null || recipeType == null) {
            return false;
        }
        jeiRuntime.getRecipesGui().showTypes(List.of(recipeType));
        return true;
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime runtime) {
        jeiRuntime = runtime;
        // “mek 槽位”占位流体只存在于管道缓冲里，不应作为流体原料出现在 JEI
        runtime.getIngredientManager().removeIngredientsAtRuntime(
                mezz.jei.api.neoforge.NeoForgeTypes.FLUID_STACK,
                java.util.List.of(new net.neoforged.neoforge.fluids.FluidStack(
                        c_y.meknh_core.common.pipe.MekPipeSlotFluid.SOURCE.get(), 1)));
    }

    @Override
    public void onRuntimeUnavailable() {
        jeiRuntime = null;
    }

    @Override
    public ResourceLocation getPluginUid() {
        return UID;
    }

    private void registerStructureCategories(IRecipeCategoryRegistration registration) {
        structureCategories.clear();
        var previews = c_y.meknh_core.api.multiblock.MultiblockRegistration.variants().stream()
                .filter(v -> c_y.meknh_core.api.multiblock.MultiblockRegistration.definitions().stream()
                        .anyMatch(d -> d.id().equals(v.definition().id())))
                .map(c_y.meknh_core.client.structure.StructurePreview::new).toList();
        var controllers = previews.stream().map(p -> p.variant().item().get()).collect(java.util.stream.Collectors.toSet());
        var helper = registration.getJeiHelpers().getGuiHelper();
        structureCategories.add(new StructureInfoCategory(helper, null, controllers));
        for (var preview : previews) structureCategories.add(new StructureInfoCategory(helper, preview, controllers));
        for (var category : structureCategories) registration.addRecipeCategories(category);
    }

    private void registerStructureRecipes(IRecipeRegistration registration) {
        // Structure information is registry-backed, even without a level or processing recipes.
        var previews = structureCategories.stream().map(StructureInfoCategory::controllerPreview)
                .filter(java.util.Objects::nonNull).toList();
        for (var category : structureCategories) registration.addRecipes(category.getRecipeType(),
                category.controllerPreview() == null ? previews : List.of(category.controllerPreview()));
    }

    private void registerStructureCatalysts(IRecipeCatalystRegistration registration) {
        // Controller categories contain exactly one preview. Shared parts use native recipe pagination.
        for (var category : structureCategories) if (category.controllerPreview() != null)
            registration.addRecipeCatalysts(category.getRecipeType(), category.controllerPreview().variant().item().get());
    }

    @Override
    public void registerCategories(IRecipeCategoryRegistration registration) {
        registerStructureCategories(registration);
        this.machineCategories.clear();
        this.multiblockCategories.clear();
        MACHINE_TYPES.clear();
        MULTIBLOCK_TYPES.clear();
        MERGED_TYPES.clear();
        MultiblockRecipeLayouts.register(MekNHCore.rl("primitive_blast_furnace"),
                new PrimitiveBlastFurnaceRecipeLayout());
        // 只读原版配方的机器不再单独开页，直接并进原版分类。
        RecipeManager manager = Minecraft.getInstance().level == null ? null
                : Minecraft.getInstance().level.getRecipeManager();
        for (var definition : MachineRegistration.definitions()) {
            if (manager != null && isVanillaOnly(manager, definition.id())) {
                MERGED_TYPES.put(definition.id(), RecipeTypes.SMELTING);
                continue;
            }
            MachineRecipeCategory category = new MachineRecipeCategory(definition, registration.getJeiHelpers().getGuiHelper());
            this.machineCategories.add(category);
            MACHINE_TYPES.put(definition.id(), category.getRecipeType());
            registration.addRecipeCategories(category);
        }
        for (var definition : c_y.meknh_core.api.multiblock.MultiblockRegistration.definitions()) {
            // 借用某台单方块机器的配方族（"vanilla": 机器 ID）时，本质上就是同一种机器：
            // 不再单开一页，直接把控制器加进那台机器的「可用机器」列表。
            RecipeType<MachineRecipe> borrowed = manager == null ? null
                    : borrowedMachineCategory(manager, definition.id());
            if (borrowed != null) {
                MERGED_TYPES.put(definition.id(), borrowed);
                continue;
            }
            if (manager != null && isVanillaOnly(manager, definition.id())) {
                MERGED_TYPES.put(definition.id(), RecipeTypes.SMELTING);
                continue;
            }
            MultiblockRecipeCategory category = new MultiblockRecipeCategory(definition,
                    registration.getJeiHelpers().getGuiHelper());
            this.multiblockCategories.add(category);
            MULTIBLOCK_TYPES.put(definition.id(), category.getRecipeType());
            registration.addRecipeCategories(category);
        }
    }

    /**
     * 该多方块是否整族借用了某台单方块机器的配方；是则返回那台机器已注册的 JEI 分类。
     *
     * <p>要求它的全部配方都是 {@code "vanilla": <同一台机器>} 的模板——只要有一条自己的配方，
     * 就说明它有自己的内容，仍然单开一页。</p>
     */
    @Nullable
    private static RecipeType<MachineRecipe> borrowedMachineCategory(RecipeManager manager, ResourceLocation id) {
        List<RecipeHolder<MachineRecipe>> recipes = MachineRecipeLookup.allFor(manager, id);
        if (recipes.isEmpty()) {
            return null;
        }
        ResourceLocation family = null;
        for (RecipeHolder<MachineRecipe> holder : recipes) {
            ResourceLocation borrowed = holder.value().borrowedFamily();
            if (borrowed == null) {
                return null;
            }
            if (family == null) {
                family = borrowed;
            } else if (!family.equals(borrowed)) {
                return null;
            }
        }
        return family == null ? null : MACHINE_TYPES.get(family);
    }

    /**
     * 这台机器/多方块的所有配方是否都转发到原版熔炉（{@code "vanilla": "minecraft:smelting"}）。
     *
     * <p>是则不给它单开 JEI 页面：否则页面内容与原版熔炉页完全重复。借用别的机器配方族
     * （例如蒸汽合金炉借 {@code alloy_smelter}）不算，那些并进目标机器的页面。</p>
     */
    private static boolean isVanillaOnly(RecipeManager manager, ResourceLocation id) {
        List<RecipeHolder<MachineRecipe>> recipes = MachineRecipeLookup.allFor(manager, id);
        if (recipes.isEmpty()) {
            return false;
        }
        for (RecipeHolder<MachineRecipe> holder : recipes) {
            if (!holder.value().isVanillaSmelting()) {
                return false;
            }
        }
        return true;
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        registerStructureRecipes(registration);
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return;
        }
        RecipeManager manager = minecraft.level.getRecipeManager();
        // 走查找器的索引而不是 getAllRecipesFor：这样 "auto": true 展开出来的配方、
        // 以及借用别的配方族（"vanilla": 机器 ID）的机器都能显示。
        for (MachineRecipeCategory category : this.machineCategories) {
            List<MachineRecipe> recipes = MachineRecipeLookup.effectiveFor(manager, category.definition().id()).stream()
                    .map(RecipeHolder::value)
                    .toList();
            registration.addRecipes(category.getRecipeType(), recipes);
        }
        for (MultiblockRecipeCategory category : this.multiblockCategories) {
            List<MachineRecipe> recipes = MachineRecipeLookup.effectiveFor(manager, category.definition().id()).stream()
                    .map(RecipeHolder::value)
                    .toList();
            registration.addRecipes(category.getRecipeType(), recipes);
        }
    }

    @Override
    public void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        registerStructureCatalysts(registration);
        for (MachineRecipeCategory category : this.machineCategories) {
            for (var variant : MachineRegistration.variants()) {
                if (variant.definition().id().equals(category.definition().id())) {
                    registration.addRecipeCatalysts(category.getRecipeType(), variant.item().get());
                }
            }
        }
        for (MultiblockRecipeCategory category : this.multiblockCategories) {
            for (var variant : c_y.meknh_core.api.multiblock.MultiblockRegistration.variants()) {
                if (variant.definition().id().equals(category.definition().id())) {
                    registration.addRecipeCatalysts(category.getRecipeType(), variant.item().get());
                }
            }
        }
        for (var entry : MERGED_TYPES.entrySet()) {
            List<net.minecraft.world.item.ItemStack> catalysts = new ArrayList<>();
            for (var variant : MachineRegistration.variants()) {
                if (variant.definition().id().equals(entry.getKey())) {
                    catalysts.add(new net.minecraft.world.item.ItemStack(variant.item().get()));
                }
            }
            for (var variant : c_y.meknh_core.api.multiblock.MultiblockRegistration.variants()) {
                if (variant.definition().id().equals(entry.getKey())) {
                    catalysts.add(new net.minecraft.world.item.ItemStack(variant.item().get()));
                }
            }
            if (!catalysts.isEmpty()) {
                registration.addRecipeCatalysts(entry.getValue(),
                        catalysts.toArray(net.minecraft.world.item.ItemStack[]::new));
            }
        }
    }

    @Override
    public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        registration.addGuiContainerHandler(MachineScreen.class, new TankIngredientHandler<>());
        registration.addGuiContainerHandler(BoilerScreen.class, new TankIngredientHandler<>());
        registration.addGuiContainerHandler(c_y.meknh_core.common.coke.CokeOvenScreen.class,
                new TankIngredientHandler<>());
    }

    private static final class TankIngredientHandler<T extends AbstractContainerScreen<?>>
            implements IGuiContainerHandler<T> {
        @Override
        public List<Rect2i> getGuiExtraAreas(T screen) {
            if (screen instanceof MachineScreen machine) {
                return machine.jeiExtraAreas();
            }
            if (screen instanceof BoilerScreen boiler) {
                return boiler.jeiExtraAreas();
            }
            return List.of();
        }

        @Override
        public Optional<? extends IClickableIngredient<?>> getClickableIngredientUnderMouse(
                IClickableIngredientFactory factory, T screen, double mouseX, double mouseY) {
            if (screen instanceof MachineScreen machine) {
                return machine.jeiTankIngredient(factory, mouseX, mouseY);
            }
            if (screen instanceof BoilerScreen boiler) {
                return boiler.jeiTankIngredient(factory, mouseX, mouseY);
            }
            if (screen instanceof c_y.meknh_core.common.coke.CokeOvenScreen oven) {
                return oven.jeiTankIngredient(factory, mouseX, mouseY);
            }
            return Optional.empty();
        }
    }
}
