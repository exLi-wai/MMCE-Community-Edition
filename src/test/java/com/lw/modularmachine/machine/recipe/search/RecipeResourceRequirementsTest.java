package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.execution.RecipeTriggeredResources;
import com.lw.modularmachine.machine.recipe.routing.RecipeHatchKinds;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;

import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.fluids.FluidStack;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class RecipeResourceRequirementsTest {

    private static RegistryAccess registries;

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    @ParameterizedTest
    @EnumSource(HatchKind.class)
    void missingHatchReportsTheSameResourceAndDirectionForBothControllers(HatchKind hatch) {
        String expected = "MISSING_" + hatch.name();
        assertEquals(RecipeRunStatus.valueOf(expected), RecipeResourceRequirements.ordinaryResult(hatch));
        assertEquals(FactoryThreadState.Reason.valueOf(expected), RecipeResourceRequirements.factoryReason(hatch));
    }

    @ParameterizedTest
    @CsvSource({
            "item, ITEM_INPUT, ITEM_OUTPUT",
            "fluid, FLUID_INPUT, FLUID_OUTPUT",
            "chemical, CHEMICAL_INPUT, CHEMICAL_OUTPUT"
    })
    void triggerDirectionAndIngredientInputUseTheSameResource(String resource, HatchKind input, HatchKind output) {
        var choice = choice(resource);
        assertEquals(input, RecipeHatchKinds.ingredientInput(resource));
        for (var io : RecipeModifier.Io.values()) {
            var row = new TriggeredResourceData.Row(
                    resource,
                    io,
                    1,
                    false,
                    1,
                    1,
                    "port",
                    choice.item(),
                    choice.fluid(),
                    choice.chemical(),
                    false,
                    "exact");
            assertEquals(io == RecipeModifier.Io.INPUT ? input : output, RecipeTriggeredResources.kind(row));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "energy", "mana", "ITEM", "item_input_bus", "" })
    void otherResourcesAndAliasesRemainUnsupported(String resource) {
        assertEquals(
                "Unsupported trigger resource",
                assertThrows(IllegalArgumentException.class, () -> RecipeHatchKinds.trigger(resource, RecipeModifier.Io.OUTPUT))
                        .getMessage());
        assertEquals(
                "Unsupported ingredient group resource",
                assertThrows(IllegalArgumentException.class, () -> RecipeHatchKinds.ingredientInput(resource)).getMessage());
    }

    @Test
    void requiredGroupsRetainFirstMissingOrderAndOptionalGroupsOnlyIndexTanks() {
        var machine = ResourceLocation.parse("test:machine");
        var id = ResourceLocation.parse("test:groups");
        var builder = MachineRecipeBuilder.create(id, machine, 10);
        for (String resource : List.of("chemical", "item", "fluid")) {
            var choices = List.of(choice(resource));
            builder.ingredientArrayInput(new IngredientArrayData.Group(choices, 1, false, "required"));
            builder.ingredientArrayInput(new IngredientArrayData.Group(choices, 1, false, "optional", true, List.of(), List.of()));
        }
        var definition = MachineRecipeCompiler.compile(builder.itemOutput(new ItemStack(Items.BRICK), 1).build(registries));
        assertEquals(
                List.of(
                        new RequiredHatch(HatchKind.CHEMICAL_INPUT, "required"),
                        new RequiredHatch(HatchKind.ITEM_INPUT, "required"),
                        new RequiredHatch(HatchKind.FLUID_INPUT, "required"),
                        new RequiredHatch(HatchKind.ITEM_OUTPUT, "")),
                definition.requiredHatches());
        var catalog = RecipeCatalog.fromDefinitions(
                machine,
                List.of(definition.compile(id, registries)),
                Map.of(id.toString(), definition),
                () -> true,
                null,
                List.of(),
                registries);
        var candidates = new BitSet();
        candidates.set(0);
        assertTrue(catalog.usesTank(candidates, HatchKind.FLUID_INPUT, "optional"));
        assertTrue(catalog.usesTank(candidates, HatchKind.CHEMICAL_INPUT, "optional"));
        assertFalse(catalog.usesTank(candidates, HatchKind.ITEM_INPUT, "optional"));
        assertFalse(catalog.usesTank(candidates, HatchKind.FLUID_OUTPUT, "optional"));
    }

    private static IngredientArrayData.Choice choice(String resource) {
        return new IngredientArrayData.Choice(
                resource,
                resource.equals("item") ? Optional.of(new ItemStack(Items.COAL)) : Optional.empty(),
                resource.equals("fluid") ? Optional.of(new FluidStack(Fluids.WATER, 1)) : Optional.empty(),
                resource.equals("chemical") ? Optional.of(ResourceLocation.parse("test:gas")) : Optional.empty(),
                1,
                1,
                Optional.empty(),
                List.of());
    }
}
