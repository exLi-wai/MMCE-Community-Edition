package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.search.builtin.EnergyRecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.restoreEnergy;

/**
 * Energy presence regressions; query acceptance grants no FE admission or
 * payment authority.
 */
@GameTestHolder("mmcece_chemical_search_binding")
@PrefixGameTestTemplate(false)
public final class RecipeEnergyHatchSearchGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_recipe_resources");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:energy_port_search");

    private RecipeEnergyHatchSearchGameTests() {}

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "energy_port_search")
    public static void positiveEffectiveEnergyUsesInputAndOutputSelectors(GameTestHelper helper) {
        var definition = MachineRecipeCompiler.compile(
                builder(20, 30).selectors(new RecipeSelectors("", "", "supply", "", "product"))
                        .build(helper.getLevel().registryAccess()));

        helper.assertTrue(
                energyHatches(compile(definition)).equals(
                        List.of(
                                new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, "supply"),
                                new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.OUTPUT, "product"))),
                "Effective Energy roles or selectors did not reach the binding compiler");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "energy_port_search")
    public static void zeroEnergyDoesNotCreatePresenceConditions(GameTestHelper helper) {
        var definition = MachineRecipeCompiler.compile(builder(0, 0).build(helper.getLevel().registryAccess()));

        helper.assertTrue(energyHatches(compile(definition)).isEmpty(), "Zero Energy created a necessary port condition");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "energy_port_search")
    public static void maximumLongEnergyStillCompilesOnlyTwoPresenceConditions(GameTestHelper helper) {
        var definition = MachineRecipeCompiler
                .compile(builder(Long.MAX_VALUE, Long.MAX_VALUE).build(helper.getLevel().registryAccess()));

        helper.assertTrue(
                energyHatches(compile(definition)).equals(
                        List.of(
                                new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, ""),
                                new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.OUTPUT, ""))),
                "Large Energy amounts changed presence conditions or overflowed their representation");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "energy_port_search")
    public static void optionalEnergyInputModifierPreservesIndependentOutputCondition(GameTestHelper helper) {
        var definition = MachineRecipeCompiler.compile(
                builder(20, 30).ingredientArrayInput(
                        optionalModifier(
                                new RecipeModifier(
                                        RecipeModifier.Target.ENERGY,
                                        RecipeModifier.Io.INPUT,
                                        RecipeModifier.Operation.MULTIPLY,
                                        0,
                                        false)))
                        .build(helper.getLevel().registryAccess()));

        assertOutputOnly(helper, compile(definition));
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "energy_port_search")
    public static void optionalDurationModifierPreservesIndependentEnergyOutputCondition(GameTestHelper helper) {
        var definition = MachineRecipeCompiler.compile(
                builder(20, 30).ingredientArrayInput(
                        optionalModifier(
                                new RecipeModifier(
                                        RecipeModifier.Target.DURATION,
                                        RecipeModifier.Io.INPUT,
                                        RecipeModifier.Operation.MULTIPLY,
                                        2,
                                        false)))
                        .build(helper.getLevel().registryAccess()));

        assertOutputOnly(helper, compile(definition));
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "energy_port_search")
    public static void itemInputModifierPreservesBothIndependentEnergyConditions(GameTestHelper helper) {
        var source = builder(20, 30).build(helper.getLevel().registryAccess());
        var scripts = new RecipeScriptOptions(
                List.of(),
                List.of(
                        new RecipeScriptOptions.ItemCallbacks(
                                RecipeModifier.Io.INPUT,
                                0,
                                Optional.empty(),
                                List.of(ResourceLocation.parse("test:energy_input_modifier")))));
        var withCallbacks = new MachineRecipeDeclaration(
                source.machineId(),
                source.priority(),
                source.duration(),
                source.resources(),
                source.failureAction(),
                source.parallelized(),
                source.randomSeed(),
                source.selectors(),
                source.executionOptions(),
                scripts,
                source.ingredientArrays(),
                source.triggeredResources(),
                source.modifiers(),
                source.legacyFluidPerTick(),
                source.declaredSelectorFields());

        var compiled = compile(MachineRecipeCompiler.compile(withCallbacks));
        helper.assertTrue(
                energyHatches(compiled).equals(
                        List.of(
                                new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, ""),
                                new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.OUTPUT, ""))),
                "An item-row modifier discarded independent Energy port conditions");
        helper.assertTrue(
                !compiled.fallbackRanks().get(0) && compiled.transformedRanks().get(0),
                "Independent Energy indexing changed authoritative input preparation");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "energy_port_search")
    public static void effectiveModifiersDetermineWhetherEnergyHatchesAreNecessary(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var removedSource = builder(20, 30)
                .modifier(
                        new RecipeModifier(
                                RecipeModifier.Target.ENERGY,
                                RecipeModifier.Io.INPUT,
                                RecipeModifier.Operation.MULTIPLY,
                                0,
                                false))
                .modifier(
                        new RecipeModifier(
                                RecipeModifier.Target.ENERGY,
                                RecipeModifier.Io.OUTPUT,
                                RecipeModifier.Operation.MULTIPLY,
                                0,
                                false))
                .build(registries);
        var removed = MachineRecipeCompiler.compile(removedSource);
        helper.assertTrue(
                removedSource.resources().get(RecipeResourceDefinitions.ENERGY).inputPerTick() == 20 && removedSource.resources().get(RecipeResourceDefinitions.ENERGY).outputPerTick() == 30,
                "Fixture source Energy was not positive before compilation");
        helper.assertTrue(
                removed.energyPerTick() == 0 && removed.energyOutputPerTick() == 0,
                "Fixture modifiers did not remove the positive source Energy values");
        helper.assertTrue(energyHatches(compile(removed)).isEmpty(), "Removed Energy retained source port conditions");

        var addedSource = builder(0, 0)
                .modifier(
                        new RecipeModifier(
                                RecipeModifier.Target.ENERGY,
                                RecipeModifier.Io.INPUT,
                                RecipeModifier.Operation.ADD,
                                7,
                                false))
                .modifier(
                        new RecipeModifier(
                                RecipeModifier.Target.ENERGY,
                                RecipeModifier.Io.OUTPUT,
                                RecipeModifier.Operation.ADD,
                                11,
                                false))
                .build(registries);
        var added = MachineRecipeCompiler.compile(addedSource);
        helper.assertTrue(
                addedSource.resources().get(RecipeResourceDefinitions.ENERGY).inputPerTick() == 0 && addedSource.resources().get(RecipeResourceDefinitions.ENERGY).outputPerTick() == 0,
                "Fixture source Energy was not zero before compilation");
        helper.assertTrue(
                added.energyPerTick() == 7 && added.energyOutputPerTick() == 11,
                "Fixture modifiers did not add the expected effective Energy values");
        helper.assertTrue(
                energyHatches(compile(added)).equals(
                        List.of(
                                new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, ""),
                                new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.OUTPUT, ""))),
                "Added effective Energy did not create the necessary port conditions");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "energy_port_search", timeoutTicks = 80)
    public static void realCaptureKeepsEmptyFullAndThroughputLimitedEnergyHatches(GameTestHelper helper) {
        var original = RecipeResourceRegressionGameTests.build(helper, false);
        var owner = original.owner();
        var input = hatch(helper, original, HatchKind.ENERGY_INPUT);
        var output = hatch(helper, original, HatchKind.ENERGY_OUTPUT);
        restoreEnergy(input, 0);
        restoreEnergy(output, output.resources().energy().capacity());
        var definition = MachineRecipeCompiler.compile(builder(20, 30).build(helper.getLevel().registryAccess()));
        var catalog = catalog(definition);
        var first = RecipeExecutionTicket.captureForSearch(owner).orElseThrow();
        var firstResources = capturedResources(helper, catalog, first, true);
        var firstKeys = firstResources.energyHatches(first);

        helper.assertTrue(
                firstKeys.keySet().equals(
                        Set.of(
                                new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, ""),
                                new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.OUTPUT, ""))),
                "Empty input or full output disappeared from the actual port capture");
        helper.assertTrue(
                energyQuery(catalog, first, firstResources).select(null).get(0),
                "Empty input or full output was rejected by the presence-only query");
        helper.assertTrue(
                input.resources().energy().extractableNow() == 0 && output.resources().energy().receivableNow() == 0,
                "Fixture did not exercise unavailable live Energy input and output");

        restoreEnergy(input, input.resources().energy().capacity());
        restoreEnergy(output, 0);
        long transfer = Math.min(input.resources().energy().transferLimit(), output.resources().energy().transferLimit());
        helper.assertTrue(
                transfer > 0 && input.resources().energy().transferExactTo(output.resources().energy(), transfer),
                "Fixture could not consume the real same-tick Energy transfer allowance");
        helper.assertTrue(
                input.resources().energy().extractableNow() == 0 || output.resources().energy().receivableNow() == 0,
                "Fixture transfer did not exhaust either real Energy allowance");
        var changed = RecipeExecutionTicket.captureForSearch(owner).orElseThrow();
        var changedResources = capturedResources(helper, catalog, changed, false);

        helper.assertTrue(
                changedResources.energyHatches(changed).equals(firstKeys),
                "Stored Energy or same-tick throughput changed stable port keys");
        helper.assertTrue(
                energyQuery(catalog, changed, changedResources).select(null).get(0),
                "Stored Energy or same-tick throughput changed the presence query result");
        helper.assertTrue(
                input.resources().energy().stored() == input.resources().energy().capacity() - transfer && output.resources().energy().stored() == transfer && owner instanceof MachineControllerBlockEntity ordinary && ordinary.runningRecipe().isEmpty(),
                "Presence checking mutated Energy or created a paid run");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "energy_port_search", timeoutTicks = 80)
    public static void actualRoleAndSelectorMismatchesExcludeEnergyCandidates(GameTestHelper helper) {
        var original = RecipeResourceRegressionGameTests.build(helper, false);
        var inputDefinition = MachineRecipeCompiler.compile(builder(20, 0).build(helper.getLevel().registryAccess()));
        var inputCatalog = catalog(inputDefinition);
        var outputOnly = original
                .forRecipeHatches(Set.of(new RecipeResourceRequirements.RequiredHatch(HatchKind.ENERGY_OUTPUT, "")));
        var outputResources = capturedResources(helper, inputCatalog, outputOnly, false);
        helper.assertTrue(
                energyQuery(inputCatalog, outputOnly, outputResources).select(null).isEmpty(),
                "An actual output port substituted for a required input port");

        var outputDefinition = MachineRecipeCompiler.compile(builder(0, 30).build(helper.getLevel().registryAccess()));
        var outputCatalog = catalog(outputDefinition);
        var inputOnly = original
                .forRecipeHatches(Set.of(new RecipeResourceRequirements.RequiredHatch(HatchKind.ENERGY_INPUT, "")));
        var inputResources = capturedResources(helper, outputCatalog, inputOnly, false);
        helper.assertTrue(
                energyQuery(outputCatalog, inputOnly, inputResources).select(null).isEmpty(),
                "An actual input port substituted for a required output port");

        var wrongSelector = MachineRecipeCompiler.compile(
                builder(20, 30).selectors(new RecipeSelectors("", "", "other", "", ""))
                        .build(helper.getLevel().registryAccess()));
        var selectorCatalog = catalog(wrongSelector);
        var selectorResources = capturedResources(helper, selectorCatalog, original, false);
        helper.assertTrue(
                energyQuery(selectorCatalog, original, selectorResources).select(null).isEmpty(),
                "An untagged actual Energy port satisfied a different selector");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "energy_port_search", timeoutTicks = 80)
    public static void replenishmentRecaptureWithoutHatchBootstrapUsesNeutralFallback(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var definition = MachineRecipeCompiler.compile(
                builder(20, 30).selectors(new RecipeSelectors("", "", "missing", "", ""))
                        .build(helper.getLevel().registryAccess()));
        var catalog = catalog(definition);
        var resources = new RecipeSearchResources(catalog);
        var recaptured = catalog.captureForRecipe(RECIPE.toString(), ticket, resources);

        helper.assertTrue(recaptured.size() == 1, "Fixture did not isolate the Energy strategy in recipe recapture");
        var energy = recaptured.getFirst();
        helper.assertTrue(
                !energy.inputs().hasAnchors() && energy.inputs().select(null).get(0),
                "Replenishment recapture treated unfinished port capture as missing Energy");
        helper.assertTrue(
                energy.available(RECIPE.toString(), definition) && energy.outputs(RECIPE.toString(), definition).status() == RecipeResourcePlanning.Status.READY,
                "Presence-only fallback introduced a dynamic Energy availability or output-space decision");
        helper.assertTrue(
                !resources.energyHatchesCaptured(ticket),
                "Replenishment recapture scanned ports outside the bootstrap budget");
        assertPendingCapture(helper, resources, ticket);

        var bootstrap = resources.new GroupItems(ticket);
        for (int visit = 0; !bootstrap.complete() && visit < 4096; visit++) {
            helper.assertTrue(bootstrap.advance(1) <= 1, "Bootstrap exceeded the shared owner work slice");
        }
        helper.assertTrue(bootstrap.complete(), "Replenishment fixture port bootstrap did not complete");
        helper.assertTrue(
                catalog.captureForRecipe(RECIPE.toString(), ticket, resources).getFirst().inputs().select(null).isEmpty(),
                "Completed Energy port capture failed to exclude the actually missing selector");
        helper.succeed();
    }

    private static MachineRecipeBuilder builder(long input, long output) {
        return MachineRecipeBuilder.create(RECIPE, MACHINE, 20).itemInput(new ItemStack(Items.DIRT), 1)
                .itemOutput(new ItemStack(Items.STONE), 1).energyPerTick(input).energyOutputPerTick(output);
    }

    private static IngredientArrayData.Group optionalModifier(RecipeModifier modifier) {
        var choice = new IngredientArrayData.Choice(
                "item",
                Optional.of(new ItemStack(Items.DIAMOND)),
                Optional.empty(),
                Optional.empty(),
                1,
                1,
                Optional.empty(),
                List.of());
        return new IngredientArrayData.Group(List.of(choice), 1, false, "", true, List.of(), List.of(modifier));
    }

    private static RecipeSearchExtensionRegistry.Compilation compile(MachineRecipe definition) {
        var candidates = new CompiledRecipeSet<ItemResourceKey>(
                List.of(new RecipeCandidate<>(RECIPE.toString(), 0, List.of(), List.of())));
        return RecipeSearchExtensionRegistry.compile(candidates, Map.of(RECIPE.toString(), definition));
    }

    private static List<RecipeSearchBinding.EnergyPort> energyHatches(RecipeSearchExtensionRegistry.Compilation compiled) {
        return compiled.bindings().getFirst().stream().flatMap(binding -> binding.requiredEnergyHatches().stream()).toList();
    }

    private static void assertOutputOnly(GameTestHelper helper, RecipeSearchExtensionRegistry.Compilation compiled) {
        helper.assertTrue(
                energyHatches(compiled).equals(List.of(new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.OUTPUT, ""))),
                "A conditional input rule discarded the independent Energy output condition");
        helper.assertTrue(
                !compiled.fallbackRanks().get(0) && compiled.transformedRanks().get(0),
                "Conditional input rules disabled independent indexing or branch preparation");
    }

    private static RecipeCatalog catalog(MachineRecipe definition) {
        // These fixtures isolate Energy capture; no candidate selection or Item payment
        // is performed.
        var candidate = new RecipeCandidate<ItemResourceKey>(
                RECIPE.toString(),
                definition.priority(),
                List.of(),
                List.of());
        return RecipeCatalog.fromDefinitions(
                MACHINE,
                List.of(candidate),
                Map.of(RECIPE.toString(), definition),
                () -> true,
                null,
                List.of());
    }

    private static RecipeSearchResources capturedResources(GameTestHelper helper, RecipeCatalog catalog, RecipeExecutionTicket ticket, boolean checkPending) {
        var resources = new RecipeSearchResources(catalog);
        var capture = resources.new GroupItems(ticket);
        if (checkPending) {
            assertPendingCapture(helper, resources, ticket);
            helper
                    .assertTrue(capture.advance(0) == 0 && !capture.complete(), "Zero work completed the physical port capture");
            helper.assertTrue(
                    capture.advance(1) == 1 && !capture.complete(),
                    "One work unexpectedly completed the full physical port capture");
            assertPendingCapture(helper, resources, ticket);
        }
        for (int visit = 0; !capture.complete() && visit < 4096; visit++) {
            helper.assertTrue(capture.advance(1) <= 1, "Port capture exceeded the owner work slice");
        }
        helper.assertTrue(capture.complete(), "Physical Energy port capture did not finish within the test bound");
        return resources;
    }

    private static void assertPendingCapture(GameTestHelper helper, RecipeSearchResources resources, RecipeExecutionTicket ticket) {
        boolean rejected = false;
        try {
            resources.energyHatches(ticket);
        } catch (IllegalStateException expected) {
            rejected = true;
        }
        helper.assertTrue(rejected, "An unfinished Energy port capture exposed query keys");
    }

    private static ResourceInputQuery energyQuery(RecipeCatalog catalog, RecipeExecutionTicket ticket, RecipeSearchResources resources) {
        return new EnergyRecipeSearchResource(catalog).capture(ticket, resources).inputs();
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, RecipeExecutionTicket ticket, HatchKind kind) {
        var position = ticket.hatches().stream().filter(value -> value.kind() == kind).findFirst().orElseThrow().position();
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(position);
    }
}
