package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData.Amount;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.integration.kubejs.recipe.KubeJSRecipeBuilder.RecipeBuilder;
import com.lw.modularmachine.machine.recipe.RecipeScriptCallbacks;
import com.lw.modularmachine.machine.recipe.RecipeScriptSources;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;

import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.fluids.FluidStack;

import dev.latvian.mods.rhino.ContextFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class KubeJSRowEditingTest {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("test:machine");
    private static final ResourceLocation GAS = ResourceLocation.parse("test:gas");
    private static RegistryAccess registries;
    private final MachineItemRecipeKubeJSSources.Registration registration = new MachineItemRecipeKubeJSSources.Registration();
    private RecipeManager manager;
    private KubeJSRecipeAdapterRegistration adapters;

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    @BeforeEach
    void open() {
        manager = new RecipeManager(registries);
        registration.begin(manager);
        adapters = new KubeJSRecipeAdapterRegistration(registries);
    }

    @AfterEach
    void close() {
        RecipeScriptSources.clear(manager);
        RecipeScriptCallbacks.reset();
    }

    private RecipeBuilder ordinary() {
        return new RecipeBuilder(registration, () -> registries, ResourceLocation.parse("test:recipe"), MACHINE, 10, 0);
    }

    private KubeJSRecipeAdapterBuilder adapter() {
        return adapters.create(MACHINE.toString(), "minecraft:furnace");
    }

    private static FluidStack water() {
        return new FluidStack(Fluids.WATER, 100);
    }

    @Test
    void ordinaryEditsStayOnTheSelectedRowAndOnlyPositiveTriggersLeaveOrdinaryIo() {
        var builder = ordinary().addInput(new ItemStack(Items.COAL)).setIgnoreOutputCheck(true).setTag("fuel")
                .setChance("0.25").setTriggerRepeatable(true).setTriggerTime(10)
                .addOutput(new ItemStack(Items.BRICK)).setTriggerTime(2).setTriggerTime(0).setIgnoreOutputCheck(true)
                .addFluidOutput(water()).setTag("water").setIgnoreOutputCheck(true).setChance(0.5)
                .addChemicalOutput("test:gas", 7).setTriggerTime(3).setTriggerRepeatable(true).setTag("gas").setChance(0.75);
        assertFalse(builder.rejected());
        var declaration = builder.declaration();
        var items = declaration.resources().get(RecipeResourceDefinitions.ITEM);
        assertTrue(items.inputs().isEmpty());
        assertTrue(items.outputs().getFirst().ignoreOutputCheck());
        var fluid = declaration.resources().get(RecipeResourceDefinitions.FLUID).outputs().getFirst();
        assertEquals("water", fluid.selector());
        assertEquals(0.5, fluid.chance());
        assertTrue(fluid.ignoreOutputCheck());
        assertTrue(declaration.resources().get(RecipeResourceDefinitions.CHEMICAL).outputs().isEmpty());
        var triggers = declaration.triggeredResources().rows();
        assertEquals(2, triggers.size());
        assertEquals(RecipeModifier.Io.INPUT, triggers.getFirst().io());
        assertEquals("fuel", triggers.getFirst().selector());
        assertEquals(10, triggers.getFirst().tick());
        assertEquals(0.25, triggers.getFirst().chance());
        assertTrue(triggers.getFirst().repeatable());
        assertEquals("gas", triggers.getLast().selector());
        assertEquals(3, triggers.getLast().tick());
        assertEquals(0.75, triggers.getLast().chance());
        assertTrue(triggers.getLast().repeatable());
    }

    @Test
    void adapterReplacesImmutableRowsAndRemovesOnlyTheTriggeredIndices() {
        var original = new ChemicalRequirement(GAS, 7);
        var builder = adapter().addChemicalOutput(original).setTag("first").setChance("0.5").setIgnoreOutputCheck(true)
                .addChemicalOutput(original).setTriggerRepeatable(true).setTriggerTime(7).setTag("middle").setChance(0.25)
                .addChemicalOutput(original).setTag("last").setTriggerTime(8).setTriggerTime(0)
                .addFluidOutput(water()).setIgnoreOutputCheck(true).setChance(0.75).setTag("tank")
                .addFluidInput(water()).setTriggerTime(4).setTriggerRepeatable(true).setChance(0.5)
                .addOutput(new ItemStack(Items.BRICK)).setTag("brick").setChance("0.75").setTriggerTime(2)
                .addOutput(new ItemStack(Items.COAL)).setIgnoreOutputCheck(true);
        builder.build();
        assertFalse(builder.rejected());
        adapters.seal();
        var data = adapters.snapshot().get(MACHINE).getFirst().customization();
        assertEquals(new ChemicalRequirement(GAS, 7), original);
        assertEquals(
                List.of(new ChemicalRequirement(GAS, 7, "first", 0.5, true), new ChemicalRequirement(GAS, 7, "last")),
                data.chemicalOutputs());
        assertTrue(data.fluidInputs().isEmpty());
        var fluid = data.fluidOutputs().getFirst();
        assertEquals("tank", fluid.selector());
        assertTrue(fluid.selectorSpecified());
        assertTrue(fluid.ignoreOutputCheck());
        assertEquals(0.75, fluid.chance());
        assertEquals(1, data.itemOutputs().size());
        assertTrue(data.itemOutputs().getFirst().ignoreOutputCheck());
        var triggers = data.resourceAdditions().triggers();
        assertEquals(3, triggers.size());
        var gas = triggers.getFirst().row();
        assertEquals("middle", gas.selector());
        assertEquals(7, gas.tick());
        assertEquals(0.25, gas.chance());
        assertTrue(gas.repeatable());
        assertTrue(triggers.get(1).inheritsSelector());
        assertTrue(triggers.get(1).row().repeatable());
        assertEquals("brick", triggers.getLast().row().selector());
        assertEquals(0.75, triggers.getLast().row().chance());
    }

    @Test
    void groupsEnergyPerTickAndNativeTagsKeepTheirOwnCapabilities() {
        var group = KubeJSIngredientArrayBuilder.newBuilder().addIngredient("test:gas", 1);
        var random = KubeJSIngredientArrayBuilder.newBuilder().addIngredient(new ItemStack(Items.COAL));
        var builder = ordinary().addIngredientArrayInput(group).setTag("group").setChance(0.5).setIgnoreOutputCheck(true)
                .addRandomItemOutput(random).setChance(0.25).setTag("random")
                .addEnergyPerTickInput(2).setTag("test:power").setIgnoreOutputCheck(true)
                .addFluidPerTickOutput(water()).setTag("water").setChance(0.5).setIgnoreOutputCheck(false)
                .addLaserInput(1).setTag("laser").setTag("edited");
        assertFalse(builder.rejected());
        var source = builder.declaration();
        assertEquals("test:power", source.selectors().energyInput());
        assertEquals("edited", source.resources().get(RecipeResourceDefinitions.LASER).inputs().getFirst().selector());
        assertEquals("group", source.ingredientArrays().inputs().getFirst().selector());
        assertEquals(0.25, source.ingredientArrays().randomOutputs().getFirst().chance());
        assertEquals(0.5, source.resources().get(RecipeResourceDefinitions.FLUID).perTickOutputs().getFirst().chance());

        var imported = adapter().addIngredientArrayInput(group).setChance(0.5).setTag("group")
                .addRandomItemOutput(random).setTag("random").setChance(0.25)
                .addEnergyPerTickOutput(2).setTag("power")
                .addChemicalPerTickInput("test:gas", 2).setTag("gas").setChance(0.5).setIgnoreOutputCheck(true)
                .addLaserInput(1).setTag("laser");
        imported.build();
        assertFalse(imported.rejected());
        adapters.seal();
        var data = adapters.snapshot().get(MACHINE).getFirst().customization();
        assertEquals(source.ingredientArrays(), data.resourceAdditions().groups());
        assertEquals(new ChemicalRequirement(GAS, 2, "gas", 0.5), data.chemicalPerTick().getFirst());
        assertEquals("laser", imported.resources().get(RecipeResourceDefinitions.LASER).inputs().getFirst().selector());
    }

    @Test
    void invalidArgumentsAndUnsupportedRowsRejectBothChains() {
        assertTrue(ordinary().addChemicalInput("test:gas", 1).setTag("bad/selector").rejected());
        assertTrue(adapter().addChemicalInput("test:gas", 1).setTag("bad/selector").rejected());
        assertTrue(ordinary().addEnergyPerTickInput(1).addEnergyPerTickInput(2).setTag("power").rejected());
        assertTrue(adapter().addEnergyPerTickOutput(1).addEnergyPerTickOutput(2).setTag("power").rejected());
        assertTrue(ordinary().addLaserInput(1).addChemicalInputs(List.of()).setTag("stale").rejected());
        assertTrue(adapter().addLaserInput(1).addChemicalInputs(List.of()).setTag("stale").rejected());
        assertTrue(ordinary().addChemicalInput("test:gas", 1).setChance("1e-400").rejected());
        assertTrue(adapter().addFluidOutput(water()).setChance(1.1).rejected());
        assertTrue(ordinary().addEnergyPerTickInput(1).setChance(1).rejected());
        assertTrue(adapter().addLaserInput(1).setChance(1).rejected());
        assertTrue(ordinary().addFluidPerTickInput(water()).setTriggerTime(0).rejected());
        assertTrue(adapter().addChemicalPerTickInput("test:gas", 1).setTriggerTime(1).rejected());
        assertTrue(ordinary().addChemicalPerTickOutput("test:gas", 1).setTriggerRepeatable(false).rejected());
        assertTrue(adapter().addFluidPerTickOutput(water()).setTriggerRepeatable(true).rejected());
        assertTrue(ordinary().addFluidPerTickOutput(water()).setIgnoreOutputCheck(true).rejected());
        assertTrue(adapter().addEnergyPerTickOutput(1).setIgnoreOutputCheck(true).rejected());
        assertTrue(ordinary().addOutput(new ItemStack(Items.COAL)).setTriggerTime(11).rejected());
        assertTrue(adapter().addFluidOutput(water()).setTriggerTime(0.5).rejected());
        assertTrue(adapter().setResource(RecipeResourceDefinitions.ITEM.id().toString(), Map.of()).rejected());
        assertTrue(adapter().setTriggerTime(2).rejected());
        assertTrue(ordinary().setIgnoreOutputCheck(true).rejected());
    }

    @Test
    void nestedEditsRetainValidationOrderAndBuilderSpecificDiagnostics() {
        // Nested edits propagate to the enclosing edit before it logs and rejects the chain.
        var ordinary = ordinary();
        ordinary.edit(() -> {
            assertError("chance must be within 0..1", () -> ordinary.setChance(2));
            assertError("Invalid resource selector", () -> ordinary.setTag("bad/selector"));
            assertError("trigger time is outside its integer range", () -> ordinary.setTriggerTime(11));
            ordinary.addChemicalPerTickOutput("test:gas", 1);
            assertError("Per-tick outputs require complete output space", () -> ordinary.setIgnoreOutputCheck(true));
            assertError("Trigger repeatability requires a startup/final resource row", () -> ordinary.setTriggerRepeatable(true));
            ordinary.addChemicalPerTickOutput(new ChemicalRequirement(GAS, 1, "", 1, true));
            assertError("Triggered outputs require complete output space", () -> ordinary.setTriggerTime(1));
            return ordinary;
        });
        assertFalse(ordinary.rejected());
        var adapter = adapter();
        adapter.edit(() -> {
            assertError("chance must be within 0..1", () -> adapter.setChance(-1));
            assertError("Invalid adapter selector: Invalid resource selector", () -> adapter.setTag("bad/selector"));
            assertError("Recipe adapter trigger time requires an exact integer", () -> adapter.setTriggerTime(1.5));
            adapter.addChemicalPerTickOutput("test:gas", 1);
            assertError(
                    "Ignoring output capacity requires one completion item, fluid or chemical row",
                    () -> adapter.setIgnoreOutputCheck(true));
            assertError(
                    "Trigger time requires startup/final IO; per-tick rows already execute each tick",
                    () -> adapter.setTriggerRepeatable(true));
            return adapter;
        });
        assertFalse(adapter.rejected());
    }

    private static void assertError(String message, Runnable operation) {
        assertEquals(message, assertThrows(IllegalArgumentException.class, operation::run).getMessage());
    }

    @Test
    void overflowChecksPreserveOrderAndDeferredAdapterValidation() {
        assertTrue(ordinary().addChemicalOutput("test:gas", 1).setIgnoreOutputCheck(true).setTriggerTime(1).rejected());
        assertTrue(ordinary().addFluidOutput(water()).setTriggerTime(1).setIgnoreOutputCheck(true).rejected());
        assertTrue(adapter().addFluidOutput(water()).setTriggerTime(1).setIgnoreOutputCheck(true).rejected());
        var pending = adapter().addChemicalOutput("test:gas", 1).setIgnoreOutputCheck(true).setTriggerTime(2);
        assertFalse(pending.rejected());
        pending.build();
        assertTrue(pending.rejected());
        var repaired = adapter().setDuration(1).addFluidOutput(water()).setIgnoreOutputCheck(true).setTriggerTime(2)
                .setIgnoreOutputCheck(false).setDuration(2);
        repaired.build();
        assertFalse(repaired.rejected());
        adapters.seal();
        assertEquals(1, adapters.snapshot().get(MACHINE).size());
    }

    @Test
    void rhinoResolvesAllFourOverloadsInEveryChemicalStageOnEachBuilder() {
        var context = new ContextFactory().enter();
        var scope = context.initStandardObjects();
        var ordinary = ordinary();
        var adapter = adapter();
        context.addToScope(scope, "single", new ChemicalRequirement(GAS, 3, "single", 0.75));
        context.addToScope(scope, "bulk", new ChemicalRequirement(GAS, 4, "bulk", 0.5));
        for (var builder : List.of(ordinary, adapter)) {
            context.addToScope(scope, "builder", builder);
            assertEquals(Boolean.TRUE, context.evaluateString(scope, """
                    ['Input', 'Output', 'PerTickInput', 'PerTickOutput'].every(function(stage, index) {
                        var add = 'addChemical' + stage;
                        return builder[add]('test:gas', 1000 + index).setTag('stage').setChance(0.25)
                          [add]('test:gas', '9007199254740993').setChance(0.5)
                          [add](single).setTag('edited')
                          [add + 's']([bulk, single]) === builder;
                    }) && typeof builder.appendChemical === 'undefined' &&
                    typeof builder.chemicalAmount === 'undefined' && typeof builder.chemicalRows === 'undefined'
                    """, "chemical-overloads", 1, null));
            assertFalse(builder.rejected());
        }
        var regular = ordinary.declaration().resources().get(RecipeResourceDefinitions.CHEMICAL);
        var rows = List.of(regular.inputs(), regular.outputs(), regular.perTick(), regular.perTickOutputs());
        adapter.build();
        assertFalse(adapter.rejected());
        adapters.seal();
        var imported = adapters.snapshot().get(MACHINE).getFirst().customization();
        var importedRows = List.of(imported.chemicalInputs(), imported.chemicalOutputs(),
                imported.chemicalPerTick(), imported.chemicalPerTickOutputs());
        for (int index = 0; index < 4; index++) {
            var expected = List.of(new ChemicalRequirement(GAS, 1000 + index, "stage", 0.25),
                    new ChemicalRequirement(GAS, 9007199254740993L, "", 0.5),
                    new ChemicalRequirement(GAS, 3, "edited", 0.75),
                    new ChemicalRequirement(GAS, 4, "bulk", 0.5),
                    new ChemicalRequirement(GAS, 3, "single", 0.75));
            assertEquals(expected, rows.get(index));
            assertEquals(expected, importedRows.get(index));
        }
    }

    @Test
    void rhinoRejectsUnsafeNumbersAndBulkEditsWithoutRevivingAClosedBuilder() {
        var context = new ContextFactory().enter();
        var scope = context.initStandardObjects();
        context.addToScope(scope, "chemical", new ChemicalRequirement(GAS, 1));
        for (String expression : List.of(
                "builder.addChemicalInput('test:gas', 9007199254740992)",
                "builder.addChemicalOutputs([chemical]).setChance(0.5)",
                "builder.addChemicalInput(chemical).addChemicalPerTickInputs([]).setTag('stale')")) {
            for (var builder : List.of(ordinary(), adapter())) {
                context.addToScope(scope, "builder", builder);
                assertEquals(Boolean.TRUE, context.evaluateString(scope, expression + " === builder", "chemical-rejection", 1, null));
                assertTrue(builder.rejected(), expression);
            }
        }
        var ordinary = ordinary().addChemicalOutput("test:gas", 0);
        var adapter = adapter().addChemicalOutput("test:gas", 0);
        assertTrue(ordinary.rejected());
        assertTrue(adapter.rejected());
        registration.finish();
        adapters.seal();
        for (var builder : List.of(ordinary, adapter)) {
            assertThrows(IllegalStateException.class, () -> builder.addChemicalInput("test:gas", "bad"));
            assertThrows(IllegalStateException.class, () -> builder.addChemicalOutputs(List.of()));
        }
    }

    @Test
    void chemicalAmountParsingAndNestedDiagnosticsStaySpecificToEachBuilder() {
        var ordinary = ordinary();
        ordinary.edit(() -> {
            assertError("chemical amount requires an exact decimal integer string", () -> ordinary.addChemicalInput("bad id", "1e3"));
            assertError("Large chemical amount values require an exact decimal string", () -> ordinary.addChemicalPerTickInput("bad id", 1e17));
            assertError("Missing recipe argument or list entry", () -> ordinary.addChemicalOutputs(java.util.Collections.singletonList(null)));
            return ordinary;
        });
        var adapter = adapter();
        adapter.edit(() -> {
            assertError("Adapter chemical amount requires an exact decimal integer", () -> adapter.addChemicalInput("bad id", "1.5"));
            assertError("Large adapter chemical amounts require an exact decimal string", () -> adapter.addChemicalPerTickInput("bad id", 1e17));
            assertError("Missing recipe argument or list entry", () -> adapter.addChemicalOutputs(java.util.Collections.singletonList(null)));
            return adapter.addChemicalInput("test:gas", "1e3");
        });
        assertFalse(ordinary.rejected());
        assertFalse(adapter.rejected());
        adapter.build();
        adapters.seal();
        assertEquals(List.of(new ChemicalRequirement(GAS, 1000)), adapters.snapshot().get(MACHINE).getFirst().customization().chemicalInputs());
    }

    @Test
    void bufferedScalarEditsTagOnlyTheChosenStage() {
        var context = new ContextFactory().enter();
        var scope = context.initStandardObjects();
        for (var builder : List.of(ordinary(), adapter())) {
            context.addToScope(scope, "builder", builder);
            context.evaluateString(scope, """
                    builder.addManaInput(1).setTag("in").addManaOutput(2).setTag("out")
                      .addManaInput(3, true).setTag("tick_in").addManaOutput(4, true).setTag("tick_out")
                    """, "buffered-scalar", 1, null);
            assertFalse(builder.rejected());
            var mana = builder.resources().get(RecipeResourceDefinitions.MANA);
            assertEquals(List.of(new Amount(1, "in")), mana.inputs());
            assertEquals(List.of(new Amount(2, "out")), mana.outputs());
            assertEquals(List.of(new Amount(3, "tick_in")), mana.perTickInputs());
            assertEquals(List.of(new Amount(4, "tick_out")), mana.perTickOutputs());
        }
    }

    @Test
    void rhinoSeesFluentMethodsOnlyAndRegistrationStillCloses() {
        var context = new ContextFactory().enter();
        var scope = context.initStandardObjects();
        var ordinary = ordinary();
        for (var builder : List.of(ordinary, adapter())) {
            context.addToScope(scope, "builder", builder);
            assertEquals(Boolean.TRUE, context.evaluateString(scope, """
                    typeof builder.lastRow === 'undefined' && typeof builder.nativeRow === 'undefined' &&
                    typeof builder.declaration === 'undefined' &&
                    builder.addChemicalOutput('test:gas', 1).setTag('a').setChance(0.5)
                      .setTriggerTime(2).setTriggerRepeatable(true).setIgnoreOutputCheck(false) === builder
                    """, "row-edit", 1, null));
            assertFalse(builder.rejected());
        }
        registration.finish();
        assertThrows(IllegalStateException.class, () -> ordinary.setTag("closed"));
    }
}
