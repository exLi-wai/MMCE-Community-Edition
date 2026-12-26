package com.lw.modularmachine.integration.jei;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.client.screen.controller.FactoryControllerScreen;
import com.lw.modularmachine.client.screen.controller.MachineControllerScreen;
import com.lw.modularmachine.client.screen.controller.ParallelControllerScreen;
import com.lw.modularmachine.client.screen.hatch.GroupInputScreen;
import com.lw.modularmachine.client.screen.hatch.LegacyHatchScreen;
import com.lw.modularmachine.client.screen.hatch.MachineHatchScreen;
import com.lw.modularmachine.client.screen.hatch.MachineResourceScreen;
import com.lw.modularmachine.client.screen.network.NetworkHatchScreen;
import com.lw.modularmachine.client.screen.network.PatternProviderScreen;
import com.lw.modularmachine.client.screen.upgrade.UpgradeBusScreen;
import com.lw.modularmachine.integration.jei.recipe.MachineItemRecipeJeiCategory;
import com.lw.modularmachine.integration.jei.recipe.MachineRecipeJeiPage;
import com.lw.modularmachine.integration.jei.recipe.MachineStructureJeiCategory;
import com.lw.modularmachine.integration.jei.transfer.NetworkHatchGhostIngredientHandler;
import com.lw.modularmachine.integration.jei.transfer.NetworkHatchRecipeTransfer;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeRegistries;
import com.lw.modularmachine.network.MachineNetwork;
import com.lw.modularmachine.network.hatch.NetworkHatchPayloads;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;
import com.lw.modularmachine.util.minecraft.registry.RegisteredMachineItems;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;

import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.handlers.IGuiContainerHandler;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.registration.IRecipeTransferRegistration;
import mezz.jei.api.runtime.IJeiRuntime;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;

@JeiPlugin
public final class MachineJeiPlugin implements IModPlugin {

    private final Map<ResourceLocation, MachineItemRecipeJeiCategory> categories = new LinkedHashMap<>();
    private final NetworkHatchRecipeTransfer.Pending pendingTransfers = new NetworkHatchRecipeTransfer.Pending();
    private MachineStructureJeiCategory structureOverview;
    private Map<ResourceLocation, List<RecipeHolder<MachineRecipe>>> recipes = Map.of();
    private static IJeiRuntime runtime;

    /** Internal transfer readiness query without exposing the mutable runtime. */
    public static boolean isRuntimeAvailable() {
        return runtime != null;
    }

    @Override
    public ResourceLocation getPluginUid() {
        return ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "jei");
    }

    @Override
    public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        registration.addGhostIngredientHandler(NetworkHatchScreen.class, new NetworkHatchGhostIngredientHandler());
        registration.addGuiContainerHandler(MachineHatchScreen.class, extraAreas(MachineHatchScreen::autoIoExclusionAreas));
        registration.addGuiContainerHandler(MachineResourceScreen.class, extraAreas(MachineResourceScreen::autoIoExclusionAreas));
        registration.addGuiContainerHandler(MachineControllerScreen.class, extraAreas(MachineControllerScreen::uiExclusionAreas));
        registration.addGuiContainerHandler(FactoryControllerScreen.class, extraAreas(FactoryControllerScreen::uiExclusionAreas));
        registration.addGuiContainerHandler(ParallelControllerScreen.class, extraAreas(ParallelControllerScreen::uiExclusionAreas));
        registration.addGuiContainerHandler(UpgradeBusScreen.class, extraAreas(UpgradeBusScreen::uiExclusionAreas));
        registration.addGuiContainerHandler(GroupInputScreen.class, extraAreas(GroupInputScreen::uiExclusionAreas));
        registration.addGuiContainerHandler(LegacyHatchScreen.class, extraAreas(LegacyHatchScreen::uiExclusionAreas));
        registration.addGuiContainerHandler(NetworkHatchScreen.class, extraAreas(NetworkHatchScreen::uiExclusionAreas));
        registration.addGuiContainerHandler(PatternProviderScreen.class, extraAreas(PatternProviderScreen::uiExclusionAreas));
    }

    private static <S extends AbstractContainerScreen<?>> IGuiContainerHandler<S> extraAreas(Function<S, List<Rect2i>> areas) {
        return new IGuiContainerHandler<>() {

            @Override
            public List<Rect2i> getGuiExtraAreas(S screen) {
                return areas.apply(screen);
            }
        };
    }

    @Override
    public void registerRecipeTransferHandlers(IRecipeTransferRegistration registration) {
        if (Mods.AE2.isLoaded()) {
            for (var category : categories.values()) {
                var type = category.getRecipeType();
                registration.addRecipeTransferHandler(new NetworkHatchRecipeTransfer(type, registration.getTransferHelper(), pendingTransfers), type);
            }
        }
    }

    @Override
    public void registerCategories(IRecipeCategoryRegistration registration) {
        categories.clear();
        var grouped = new LinkedHashMap<ResourceLocation, List<RecipeHolder<MachineRecipe>>>();
        var connection = Minecraft.getInstance().getConnection();
        if (connection != null) {
            connection.getRecipeManager().getAllRecipesFor(MachineRecipeRegistries.ITEM_TYPE.get()).stream()
                    .filter(holder -> holder.value().scriptOptions().loadJei())
                    .sorted(Comparator.comparing(holder -> holder.id().toString())).forEach(
                            holder -> grouped.computeIfAbsent(holder.value().machineId(), ignored -> new ArrayList<>()).add(holder));
        }
        recipes = grouped;
        var machines = new TreeSet<ResourceLocation>(grouped.keySet());
        machines.addAll(ClientMachineCatalog.machines().keySet());
        structureOverview = new MachineStructureJeiCategory(registration.getJeiHelpers());
        registration.addRecipeCategories(structureOverview);
        for (var machine : machines) {
            var category = new MachineItemRecipeJeiCategory(
                    registration.getJeiHelpers(),
                    machine,
                    grouped.getOrDefault(machine, List.of()).stream().map(RecipeHolder::value).toList());
            categories.put(machine, category);
            registration.addRecipeCategories(category);
        }
    }

    @Override
    public void registerRecipes(IRecipeRegistration registration) {
        for (var entry : categories.entrySet()) {
            registration.addRecipes(
                    entry.getValue().getRecipeType(),
                    recipes.getOrDefault(entry.getKey(), List.of()).stream()
                            .map(holder -> new MachineRecipeJeiPage(entry.getKey(), List.of(holder))).toList());
        }
        if (structureOverview != null) {
            registration.addRecipes(structureOverview.getRecipeType(), ClientMachineCatalog.machines().values().stream().sorted(Comparator.comparing(ClientMachineCatalog.Machine::id)).toList());
        }
    }

    @Override
    public void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        if (structureOverview != null) {
            registration.addRecipeCatalysts(structureOverview.getRecipeType(), MachineRegistries.CONTROLLER.get(), MachineRegistries.FACTORY_CONTROLLER.get());
        }
        for (var entry : categories.entrySet()) {
            var ordinary = RegisteredMachineItems.controller(entry.getKey());
            var factory = RegisteredMachineItems.factory(entry.getKey());
            var blueprint = RegisteredMachineItems.blueprint(entry.getKey());
            for (var stack : List.of(ordinary, factory, blueprint)) {
                if (!stack.isEmpty()) {
                    registration.addRecipeCatalyst(stack, entry.getValue().getRecipeType());
                }
            }
        }
    }

    /** Internal preview action for the JEI recipe presentation. */
    public static void bookmark(ItemStack stack) {
        if (runtime != null) {
            runtime.getIngredientManager().createTypedIngredient(VanillaTypes.ITEM_STACK, stack, false).ifPresent(runtime.getBookmarkManager()::add);
        }
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime value) {
        runtime = value;
        MachineNetwork.bindClient(NetworkHatchPayloads.RECIPE_RESULT, pendingTransfers::receive);
    }

    @Override
    public void onRuntimeUnavailable() {
        runtime = null;
        MachineNetwork.unbindClient(NetworkHatchPayloads.RECIPE_RESULT);
        pendingTransfers.rejectAll();
    }
}
