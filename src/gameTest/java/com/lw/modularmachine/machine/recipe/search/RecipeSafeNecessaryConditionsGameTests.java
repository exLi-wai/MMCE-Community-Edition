package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemCallbackService;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.builtin.ChemicalRecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.builtin.FluidRecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.chemical.ChemicalRecipeIndex;
import com.lw.modularmachine.machine.recipe.search.index.energy.EnergyRecipeIndex;
import com.lw.modularmachine.machine.recipe.search.index.fluid.FluidRecipeIndex;
import com.lw.modularmachine.machine.recipe.search.index.item.ItemRecipeIndex;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Safe necessary conditions stay independent of rows that still require
 * preparation.
 */
@GameTestHolder("mmcece_chemical_search_binding")
@PrefixGameTestTemplate(false)
public final class RecipeSafeNecessaryConditionsGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_recipe_resources");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:safe_necessary_conditions");
    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("mekanism:hydrogen");
    private static final ResourceLocation OXYGEN = ResourceLocation.parse("mekanism:oxygen");
    private static final ResourceLocation MODIFIER = ResourceLocation.parse("mmcece_test:input_replacement");

    private RecipeSafeNecessaryConditionsGameTests() {}

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "safe_necessary_conditions")
    public static void ordinaryInputModifierSkipsOnlyItsOwnSourceRow(GameTestHelper helper) {
        var compiled = compile(
                helper,
                builder().itemInput(new ItemStack(Items.BRICK), 1).itemInput(new ItemStack(Items.DIAMOND), 1),
                List.of(inputModifier(0)));
        var binding = compiled.binding();

        helper.assertTrue(
                binding.requiredItems().size() == 1 && binding.requiredItems().getFirst().matcher().matches(new ItemStack(Items.DIAMOND)),
                "An input-row modifier removed an independent row or retained its original prototype");
        assertPreparedAndIndexed(helper, compiled);
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "safe_necessary_conditions")
    public static void choiceInputModifierDoesNotDiscardIndependentItemGroups(GameTestHelper helper) {
        var modified = new IngredientArrayData.Choice(
                "item",
                Optional.of(new ItemStack(Items.BRICK)),
                Optional.empty(),
                Optional.empty(),
                1,
                1,
                Optional.empty(),
                List.of(MODIFIER));
        var compiled = compile(
                helper,
                builder().itemInput(new ItemStack(Items.DIRT), 1)
                        .ingredientArrayInput(new IngredientArrayData.Group(List.of(modified), 1, false, ""))
                        .ingredientArrayInput(itemGroup(Items.DIAMOND)),
                List.of());

        helper.assertTrue(
                compiled.binding().requiredItems().size() == 2 && compiled.binding().requiredItems().stream()
                        .anyMatch(group -> group.matcher().matches(new ItemStack(Items.DIRT))) && compiled.binding().requiredItems().stream()
                                .anyMatch(group -> group.matcher().matches(new ItemStack(Items.DIAMOND))) &&
                        compiled.binding().requiredItems().stream()
                                .noneMatch(group -> group.matcher().matches(new ItemStack(Items.BRICK))),
                "A choice-local modifier changed the independent ordinary/group conditions");
        assertPreparedAndIndexed(helper, compiled);
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "safe_necessary_conditions")
    public static void conditionalItemInputRulesRetainOtherResourceConditions(GameTestHelper helper) {
        var compiled = compile(
                helper,
                resources().ingredientArrayInput(itemGroup(Items.BRICK)).ingredientArrayInput(fluidGroup())
                        .ingredientArrayInput(chemicalGroup())
                        .ingredientArrayInput(optionalRule(RecipeModifier.Target.ITEM, RecipeModifier.Io.INPUT)),
                List.of());
        var binding = compiled.binding();

        helper.assertTrue(
                binding.requiredItems().isEmpty() && binding.requiredFluids().size() == 1 && binding.requiredChemicals().size() == 1 && binding.requiredEnergyHatches().size() == 2,
                "A conditional Item input rule discarded an independent resource or retained affected Item rows");
        assertPreparedAndIndexed(helper, compiled);
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "safe_necessary_conditions")
    public static void conditionalFluidInputRulesSkipNativeAndGroupAnchorsOnly(GameTestHelper helper) {
        var compiled = compile(
                helper,
                resources().ingredientArrayInput(fluidGroup()).ingredientArrayInput(chemicalGroup())
                        .ingredientArrayInput(optionalRule(RecipeModifier.Target.FLUID, RecipeModifier.Io.INPUT)),
                List.of());
        var catalog = compiled.catalog();
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var query = new FluidRecipeSearchResource(catalog).capture(ticket, new RecipeSearchResources(catalog)).inputs();

        helper.assertTrue(
                !query.hasAnchors() && query.select(null).get(0),
                "A conditional Fluid input rule left an original native or group anchor");
        helper.assertTrue(
                compiled.binding().requiredItems().size() == 1 && compiled.binding().requiredChemicals().size() == 1 && compiled.binding().requiredEnergyHatches().size() == 2,
                "A Fluid rule discarded independent Item, Chemical or Energy conditions");
        assertPreparedAndIndexed(helper, compiled);
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "safe_necessary_conditions")
    public static void conditionalChemicalInputRulesSkipNativeAndGroupAnchorsOnly(GameTestHelper helper) {
        var compiled = compile(
                helper,
                resources().ingredientArrayInput(fluidGroup()).ingredientArrayInput(chemicalGroup())
                        .ingredientArrayInput(optionalRule(RecipeModifier.Target.CHEMICAL, RecipeModifier.Io.INPUT)),
                List.of());
        var catalog = compiled.catalog();
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var query = new ChemicalRecipeSearchResource(catalog).capture(ticket, new RecipeSearchResources(catalog)).inputs();

        helper.assertTrue(
                !query.hasAnchors() && query.select(null).get(0),
                "A conditional Chemical input rule left an original native or group anchor");
        helper.assertTrue(
                compiled.binding().requiredItems().size() == 1 && compiled.binding().requiredFluids().size() == 1 && compiled.binding().requiredEnergyHatches().size() == 2,
                "A Chemical rule discarded independent Item, Fluid or Energy conditions");
        assertPreparedAndIndexed(helper, compiled);
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "safe_necessary_conditions")
    public static void conditionalOutputRulesDoNotChangeInputConditions(GameTestHelper helper) {
        var compiled = compile(
                helper,
                resources().ingredientArrayInput(itemGroup(Items.BRICK)).ingredientArrayInput(fluidGroup())
                        .ingredientArrayInput(chemicalGroup())
                        .ingredientArrayInput(optionalRule(RecipeModifier.Target.CHEMICAL, RecipeModifier.Io.OUTPUT)),
                List.of());
        var binding = compiled.binding();

        helper.assertTrue(
                binding.requiredItems().size() == 2 && binding.requiredFluids().size() == 1 && binding.requiredChemicals().size() == 1 && binding.requiredEnergyHatches().size() == 2,
                "An output-only rule removed unchanged input conditions");
        assertPreparedAndIndexed(helper, compiled);
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "safe_necessary_conditions")
    public static void independentlyIndexedDynamicRecipeMatchesEverySmallSnapshot(GameTestHelper helper) {
        var compiled = compile(
                helper,
                builder().itemInput(new ItemStack(Items.BRICK), 1).itemInput(new ItemStack(Items.DIAMOND), 1)
                        .fluidInput(new FluidStack(Fluids.WATER, 1)).chemicalInput(HYDROGEN, 1).energyPerTick(20)
                        .energyOutputPerTick(30),
                List.of(inputModifier(0)));
        var binding = compiled.binding();
        var items = new ItemRecipeIndex(compiled.recipes(), List.of(binding));
        var fluids = new FluidRecipeIndex(
                List.of(RECIPE.toString()),
                ignored -> compiled.definition().fluidInputRequirements(),
                ignored -> compiled.definition().selectors(),
                ignored -> binding.requiredFluids());
        var chemicals = new ChemicalRecipeIndex(
                List.of(RECIPE.toString()),
                Map.of(RECIPE.toString(), compiled.definition().chemicals().inputs()),
                ignored -> binding.requiredChemicals());
        var energy = new EnergyRecipeIndex(List.of(RECIPE.toString()), ignored -> binding.requiredEnergyHatches());
        var physical = ItemResourceKey.of(new ItemStack(Items.DIAMOND), helper.getLevel().registryAccess());
        var inputHatch = new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, "");
        var outputHatch = new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.OUTPUT, "");
        var filter = new RecipeCatalog.CandidateFilter(compiled.recipes(), compiled.compilation().bindIndex(items), null);
        for (int mask = 0; mask < 32; mask++) {
            var itemValues = new HashMap<ItemResourceKey, Long>();
            if ((mask & 1) != 0) {
                itemValues.put(physical, 1L);
                for (var membership : items.matchers(Items.DIAMOND)) {
                    if (membership.matches(physical)) {
                        itemValues.put(membership.condition(), 1L);
                    }
                }
            }
            var hatches = new HashSet<RecipeSearchBinding.EnergyPort>();
            if ((mask & 8) != 0) {
                hatches.add(inputHatch);
            }
            if ((mask & 16) != 0) {
                hatches.add(outputHatch);
            }
            var queries = List.<ResourceInputQuery>of(
                    items.query(itemValues),
                    new RequiredInputQuery<>(
                            fluids.inputs(),
                            (mask & 2) == 0 ? Set.of() : Set.of(new FluidRecipeIndex.Key(Fluids.WATER, ""))),
                    new RequiredInputQuery<>(
                            chemicals.inputs(),
                            (mask & 4) == 0 ? Set.of() : Set.of(new ChemicalResourceKey(HYDROGEN, ""))),
                    new RequiredInputQuery<>(energy.inputs(), hatches));
            var query = new RecipeCatalog.CandidateQuery(compiled.recipes(), queries, filter, 1, null);
            helper.assertTrue(query.advance(0) == 0 && !query.complete(), "Zero work completed candidate selection");
            for (int visit = 0; !query.complete() && visit < 1024; visit++) {
                helper.assertTrue(query.advance(1) <= 1, "Candidate selection exceeded the owner work slice");
            }
            helper.assertTrue(
                    query.complete() && !query.candidates().isEmpty() == (mask == 31),
                    "Independent necessary conditions disagreed with the reference snapshot " + mask);
        }
        assertPreparedAndIndexed(helper, compiled);
        helper.succeed();
    }

    private static MachineRecipeBuilder builder() {
        return MachineRecipeBuilder.create(RECIPE, MACHINE, 5).itemOutput(new ItemStack(Items.STONE), 1);
    }

    private static MachineRecipeBuilder resources() {
        return builder().itemInput(new ItemStack(Items.DIRT), 1).fluidInput(new FluidStack(Fluids.WATER, 1))
                .chemicalInput(HYDROGEN, 1).energyPerTick(20).energyOutputPerTick(30);
    }

    private static RecipeScriptOptions.ItemCallbacks inputModifier(int row) {
        return new RecipeScriptOptions.ItemCallbacks(RecipeModifier.Io.INPUT, row, Optional.empty(), List.of(MODIFIER));
    }

    private static IngredientArrayData.Group itemGroup(Item item) {
        var choice = new IngredientArrayData.Choice(
                "item",
                Optional.of(new ItemStack(item)),
                Optional.empty(),
                Optional.empty(),
                1,
                1,
                Optional.empty(),
                List.of());
        return new IngredientArrayData.Group(List.of(choice), 1, false, "");
    }

    private static IngredientArrayData.Group fluidGroup() {
        var choice = new IngredientArrayData.Choice(
                "fluid",
                Optional.empty(),
                Optional.of(new FluidStack(Fluids.LAVA, 1)),
                Optional.empty(),
                1,
                1,
                Optional.empty(),
                List.of());
        return new IngredientArrayData.Group(List.of(choice), 1, false, "");
    }

    private static IngredientArrayData.Group chemicalGroup() {
        var choice = new IngredientArrayData.Choice(
                "chemical",
                Optional.empty(),
                Optional.empty(),
                Optional.of(OXYGEN),
                1,
                1,
                Optional.empty(),
                List.of());
        return new IngredientArrayData.Group(List.of(choice), 1, false, "");
    }

    private static IngredientArrayData.Group optionalRule(RecipeModifier.Target target, RecipeModifier.Io io) {
        return new IngredientArrayData.Group(
                itemGroup(Items.EMERALD).alternatives(),
                1,
                false,
                "",
                true,
                List.of(),
                List.of(new RecipeModifier(target, io, RecipeModifier.Operation.MULTIPLY, 0.5D, false)));
    }

    private static Compiled compile(GameTestHelper helper, MachineRecipeBuilder builder, List<RecipeScriptOptions.ItemCallbacks> callbacks) {
        var source = builder.build(helper.getLevel().registryAccess());
        var scripts = new RecipeScriptOptions(List.of(), callbacks);
        var declaration = new MachineRecipeDeclaration(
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
        var definition = MachineRecipeCompiler.compile(declaration);
        var recipes = new CompiledRecipeSet<>(
                List.of(RecipeItemCallbackService.compilePrepared(definition, RECIPE, helper.getLevel().registryAccess())));
        var compilation = RecipeSearchExtensionRegistry.compile(recipes, Map.of(RECIPE.toString(), definition));

        return new Compiled(definition, recipes, compilation);
    }

    private static void assertPreparedAndIndexed(GameTestHelper helper, Compiled compiled) {
        helper.assertTrue(
                !compiled.compilation().fallbackRanks().get(0) && compiled.compilation().transformedRanks().get(0),
                "Safe necessary conditions disabled authoritative preparation or restored all candidates");
    }

    private record Compiled(
                            MachineRecipe definition,
                            CompiledRecipeSet<ItemResourceKey> recipes,
                            RecipeSearchExtensionRegistry.Compilation compilation) {

        RecipeSearchBinding binding() {
            return compilation.bindings().getFirst().getFirst();
        }

        RecipeCatalog catalog() {
            return RecipeCatalog.fromDefinitions(
                    MACHINE,
                    recipes.candidates(),
                    Map.of(RECIPE.toString(), definition),
                    () -> true,
                    null,
                    List.of());
        }
    }
}
