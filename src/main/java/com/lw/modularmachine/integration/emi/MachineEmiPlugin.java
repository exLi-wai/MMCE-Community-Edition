package com.lw.modularmachine.integration.emi;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.client.preview.model.ClientMachineCatalog;
import com.lw.modularmachine.client.recipe.MachineRecipeLayout;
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
import com.lw.modularmachine.integration.emi.recipe.EmiPreviewInput;
import com.lw.modularmachine.integration.emi.recipe.MachineEmiCategory;
import com.lw.modularmachine.integration.emi.recipe.MachineEmiItemRecipe;
import com.lw.modularmachine.integration.emi.recipe.MachineEmiRecipe;
import com.lw.modularmachine.integration.emi.transfer.NetworkHatchEmiDragDropHandler;
import com.lw.modularmachine.integration.emi.transfer.NetworkHatchEmiRecipeHandler;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeRegistries;
import com.lw.modularmachine.registry.MachineMenu;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;
import com.lw.modularmachine.util.minecraft.registry.RegisteredMachineItems;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Rect2i;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;

import dev.emi.emi.api.EmiEntrypoint;
import dev.emi.emi.api.EmiPlugin;
import dev.emi.emi.api.EmiRegistry;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.widget.Bounds;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.function.Consumer;

/**
 * Optional EMI structure and machine-recipe integration. JEI remains complete.
 */
@EmiEntrypoint
public final class MachineEmiPlugin implements EmiPlugin {

    @Override
    public void register(EmiRegistry registry) {
        EmiPreviewInput.register();
        registry.addExclusionArea(MachineHatchScreen.class, (screen, add) -> addAreas(screen.autoIoExclusionAreas(), add));
        registry.addExclusionArea(MachineResourceScreen.class, (screen, add) -> addAreas(screen.autoIoExclusionAreas(), add));
        registry.addExclusionArea(MachineControllerScreen.class, (screen, add) -> addAreas(screen.uiExclusionAreas(), add));
        registry.addExclusionArea(FactoryControllerScreen.class, (screen, add) -> addAreas(screen.uiExclusionAreas(), add));
        registry.addExclusionArea(ParallelControllerScreen.class, (screen, add) -> addAreas(screen.uiExclusionAreas(), add));
        registry.addExclusionArea(UpgradeBusScreen.class, (screen, add) -> addAreas(screen.uiExclusionAreas(), add));
        registry.addExclusionArea(GroupInputScreen.class, (screen, add) -> addAreas(screen.uiExclusionAreas(), add));
        registry.addExclusionArea(LegacyHatchScreen.class, (screen, add) -> addAreas(screen.uiExclusionAreas(), add));
        registry.addExclusionArea(NetworkHatchScreen.class, (screen, add) -> addAreas(screen.uiExclusionAreas(), add));
        registry.addExclusionArea(PatternProviderScreen.class, (screen, add) -> addAreas(screen.uiExclusionAreas(), add));
        if (Mods.AE2.isLoaded()) {
            registry.addDragDropHandler(NetworkHatchScreen.class, NetworkHatchEmiDragDropHandler.INSTANCE);
            registry.addRecipeHandler(MachineMenu.NETWORK_HATCH.get(), new NetworkHatchEmiRecipeHandler());
        }
        var level = Minecraft.getInstance().level;
        if (level == null) {
            return;
        }
        var catalog = ClientMachineCatalog.machines();
        Map<ResourceLocation, MachineEmiCategory> recipeCategories = new LinkedHashMap<>();
        Map<ResourceLocation, ArrayList<RecipeHolder<MachineRecipe>>> recipes = new LinkedHashMap<>();
        level.getRecipeManager().getAllRecipesFor(MachineRecipeRegistries.ITEM_TYPE.get()).stream()
                .filter(holder -> holder.value().scriptOptions().loadJei())
                .sorted(Comparator.comparing(holder -> holder.id().toString())).forEach(
                        holder -> recipes.computeIfAbsent(holder.value().machineId(), ignored -> new ArrayList<>()).add(holder));
        var machineIds = new TreeSet<ResourceLocation>(catalog.keySet());
        machineIds.addAll(recipes.keySet());
        var displays = machineIds.stream().map(catalog::get).filter(Objects::nonNull).toList();
        MachineEmiCategory structure;
        if (displays.isEmpty()) {
            structure = null;
        } else {
            structure = new MachineEmiCategory(
                    ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "machines/structure"),
                    EmiStack.of(MachineRegistries.CONTROLLER.get()),
                    displays.getFirst(),
                    true);
            registry.addCategory(structure);
            registry.addWorkstation(structure, EmiStack.of(MachineRegistries.CONTROLLER.get()));
            registry.addWorkstation(structure, EmiStack.of(MachineRegistries.FACTORY_CONTROLLER.get()));
        }
        for (var machine : machineIds) {
            var display = catalog.get(machine);
            if (display == null) {
                continue;
            }
            var recipe = new MachineEmiCategory(categoryId(machine, "recipe"), icon(machine), display, false);
            recipeCategories.put(machine, recipe);
            registry.addCategory(recipe);
            addRecipeWorkstations(registry, recipe, machine);
        }
        registry.addDeferredRecipes(add -> {
            for (var machine : machineIds) {
                var display = catalog.get(machine);
                if (display != null && structure != null) {
                    add.accept(new MachineEmiRecipe(structure, display));
                }
                var recipe = recipeCategories.get(machine);
                if (recipe != null) {
                    var pages = recipes.getOrDefault(machine, new ArrayList<>());
                    var layouts = MachineRecipeLayout.perRecipe(pages.stream().map(RecipeHolder::value).toList());
                    for (var holder : pages) {
                        add.accept(new MachineEmiItemRecipe(recipe, holder.id(), holder.value(), layouts.get(holder.value())));
                    }
                }
            }
        });
    }

    private static void addAreas(List<Rect2i> areas, Consumer<Bounds> add) {
        for (var area : areas) {
            add.accept(new Bounds(area.getX(), area.getY(), area.getWidth(), area.getHeight()));
        }
    }

    private static ResourceLocation categoryId(ResourceLocation machine, String type) {
        return ResourceLocation.fromNamespaceAndPath(
                ModularMachine.MODID,
                "machine/" + machine.getNamespace() + "/" + machine.getPath() + "/" + type);
    }

    private static EmiStack icon(ResourceLocation machine) {
        var controller = RegisteredMachineItems.controller(machine);
        if (controller.isEmpty()) {
            return EmiStack.of(MachineRegistries.CONTROLLER.get());
        }

        return EmiStack.of(controller);
    }

    private static void addRecipeWorkstations(EmiRegistry registry, MachineEmiCategory recipe, ResourceLocation machine) {
        registry.addWorkstation(recipe, EmiStack.of(MachineRegistries.CONTROLLER.get()));
        registry.addWorkstation(recipe, EmiStack.of(MachineRegistries.FACTORY_CONTROLLER.get()));
        addWorkstation(registry, recipe, RegisteredMachineItems.controller(machine));
        addWorkstation(registry, recipe, RegisteredMachineItems.factory(machine));
        addWorkstation(registry, recipe, RegisteredMachineItems.blueprint(machine));
    }

    private static void addWorkstation(EmiRegistry registry, MachineEmiCategory category, ItemStack stack) {
        if (!stack.isEmpty()) {
            registry.addWorkstation(category, EmiStack.of(stack));
        }
    }
}
