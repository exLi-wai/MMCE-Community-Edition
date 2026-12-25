package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.data.ItemRecipeData;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.chemical.ChemicalRecipeIndex;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Registry compilation checks requiring the initialized Minecraft and NeoForge
 * platform.
 */
@GameTestHolder("mmcece_chemical_search_binding")
@PrefixGameTestTemplate(false)
public final class RecipeChemicalSearchBindingGameTests {

    private static final String RECIPE = "test:chemical_search_binding";
    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("test:hydrogen");
    private static final ResourceLocation OXYGEN = ResourceLocation.parse("test:oxygen");
    private static final ResourceLocation CHLORINE = ResourceLocation.parse("test:chlorine");
    private static final ChemicalRecipeData NATIVE_CHEMICALS = new ChemicalRecipeData(
            List.of(new ChemicalRequirement(CHLORINE, 37, "native", 0.25D)),
            List.of(new ChemicalRequirement(OXYGEN, 11, "output", 0.75D)),
            List.of(new ChemicalRequirement(OXYGEN, 3, "tick", 0.5D)),
            List.of(new ChemicalRequirement(HYDROGEN, 5, "tick_output", 0.5D)));

    private RecipeChemicalSearchBindingGameTests() {}

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "chemical_search_binding")
    public static void deterministicRequiredChemicalAlternativesCompileToOneSelectorBoundOrGroup(GameTestHelper helper) {
        var definition = definition(List.of(group(1, false, 1, 1)));
        var compiled = compile(definition);

        helper.assertTrue(
                chemicalGroups(compiled)
                        .equals(List.of(new RecipeSearchBinding.ChemicalGroup("main", List.of(HYDROGEN, OXYGEN)))),
                "Deterministic Chemical alternatives did not compile into one selector-bound OR group");
        helper.assertTrue(!compiled.fallbackRanks().get(0), "Sound Chemical group unexpectedly fell back");
        helper.assertTrue(compiled.transformedRanks().get(0), "IngredientArray recipe did not retain branch preparation");
        helper.assertTrue(
                compiled.bindings().getFirst().getFirst().requiredItems().isEmpty(),
                "Chemical group emitted an item condition");
        helper.assertTrue(
                compiled.bindings().getFirst().getFirst().requiredFluids().isEmpty(),
                "Chemical group emitted a fluid condition");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "chemical_search_binding")
    public static void optionalChemicalGroupRetainsUnanchoredPreparation(GameTestHelper helper) {
        assertUnanchored(helper, compile(definition(List.of(group(1, true, 1, 1)))));
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "chemical_search_binding")
    public static void probabilisticGroupRetainsUnanchoredPreparation(GameTestHelper helper) {
        assertUnanchored(helper, compile(definition(List.of(group(0.5D, false, 1, 1)))));
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "chemical_search_binding")
    public static void oneProbabilisticAlternativeLeavesTheWholeGroupUnanchored(GameTestHelper helper) {
        assertUnanchored(helper, compile(definition(List.of(group(1, false, 1, 0.5D)))));
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "chemical_search_binding")
    public static void optionalGroupWithoutDynamicRulesDoesNotDiscardAnIndependentSoundGroup(GameTestHelper helper) {
        var compiled = compile(definition(List.of(group(1, false, 1, 1), group(1, true, 1, 1))));

        helper.assertTrue(
                chemicalGroups(compiled)
                        .equals(List.of(new RecipeSearchBinding.ChemicalGroup("main", List.of(HYDROGEN, OXYGEN)))),
                "Optional group without dynamic rules discarded an independent necessary condition");
        helper.assertTrue(!compiled.fallbackRanks().get(0), "Independent sound Chemical group unexpectedly fell back");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "chemical_search_binding")
    public static void optionalRecipeModifierOnlyRemovesItsTargetConditions(GameTestHelper helper) {
        var modifier = new RecipeModifier(
                RecipeModifier.Target.CHEMICAL,
                RecipeModifier.Io.INPUT,
                RecipeModifier.Operation.MULTIPLY,
                0.5D,
                false);
        var optional = new IngredientArrayData.Group(
                List.of(choice(CHLORINE, 1)),
                1,
                false,
                "catalyst",
                true,
                List.of(),
                List.of(modifier));

        assertUnanchored(helper, compile(definition(List.of(group(1, false, 1, 1), optional))));
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "chemical_search_binding")
    public static void itemInputModifierPreservesIndependentChemicalGroups(GameTestHelper helper) {
        var input = new ItemAmount(new ItemStack(Items.BRICK), 1, 1, "", "exact", ItemStack.EMPTY, false, 0, 0, false);
        var scripts = new RecipeScriptOptions(
                List.of(),
                List.of(
                        new RecipeScriptOptions.ItemCallbacks(
                                RecipeModifier.Io.INPUT,
                                0,
                                Optional.empty(),
                                List.of(ResourceLocation.parse("test:item_modifier")))));

        var compiled = compile(definition(List.of(group(1, false, 1, 1)), scripts, List.of(input)));
        helper.assertTrue(
                chemicalGroups(compiled)
                        .equals(List.of(new RecipeSearchBinding.ChemicalGroup("main", List.of(HYDROGEN, OXYGEN)))),
                "An item-row modifier discarded the independent Chemical condition");
        helper.assertTrue(
                !compiled.fallbackRanks().get(0) && compiled.transformedRanks().get(0),
                "Independent indexing changed authoritative input preparation");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "chemical_search_binding")
    public static void nativeRowsArePreservedAndTickAndOutputRowsAreNotStartupConditions(GameTestHelper helper) {
        var definition = definition(List.of(group(1, false, 1, 1)));
        var compiled = compile(definition);
        var groups = chemicalGroups(compiled);
        var index = new ChemicalRecipeIndex(
                List.of(RECIPE),
                Map.of(RECIPE, definition.chemicals().inputs()),
                ignored -> groups);
        var startupKeys = Set.of(new ChemicalResourceKey(CHLORINE, "native"), new ChemicalResourceKey(HYDROGEN, "main"));

        helper.assertTrue(
                NATIVE_CHEMICALS.equals(definition.chemicals()),
                "Search binding modified native Chemical rows or probabilities");
        helper.assertTrue(
                groups.equals(List.of(new RecipeSearchBinding.ChemicalGroup("main", List.of(HYDROGEN, OXYGEN)))),
                "Native Chemical rows leaked into IngredientArray group bindings");
        helper.assertTrue(
                new RequiredInputQuery<>(index.inputs(), startupKeys).select(null).get(0),
                "Tick or output Chemical rows became startup identity conditions");
        helper.succeed();
    }

    private static IngredientArrayData.Group group(double chance, boolean optional, double firstChance, double secondChance) {
        return new IngredientArrayData.Group(
                List.of(choice(HYDROGEN, firstChance), choice(OXYGEN, secondChance)),
                chance,
                false,
                "main",
                optional,
                List.of(),
                List.of());
    }

    private static IngredientArrayData.Choice choice(ResourceLocation chemical, double chance) {
        return new IngredientArrayData.Choice(
                "chemical",
                Optional.empty(),
                Optional.empty(),
                Optional.of(chemical),
                10,
                chance,
                Optional.empty(),
                List.of());
    }

    private static MachineRecipe definition(List<IngredientArrayData.Group> groups) {
        return definition(groups, RecipeScriptOptions.NONE, List.of());
    }

    private static MachineRecipe definition(List<IngredientArrayData.Group> groups, RecipeScriptOptions scripts, List<ItemAmount> itemInputs) {
        var resources = new ArrayList<RecipeResources.Entry<?>>();
        resources.add(new RecipeResources.Entry<>(RecipeResourceDefinitions.CHEMICAL, NATIVE_CHEMICALS));
        if (!itemInputs.isEmpty()) {
            resources
                    .add(new RecipeResources.Entry<>(RecipeResourceDefinitions.ITEM, new ItemRecipeData(itemInputs, List.of())));
        }
        return MachineRecipeCompiler.compile(
                new MachineRecipeDeclaration(
                        ResourceLocation.parse("test:chemical_machine"),
                        0,
                        20,
                        new RecipeResources(resources),
                        Optional.of(RecipeFailureAction.STILL),
                        Optional.of(true),
                        0,
                        RecipeSelectors.NONE,
                        RecipeExecutionOptions.NONE,
                        scripts,
                        new IngredientArrayData(groups),
                        TriggeredResourceData.NONE,
                        List.of(),
                        false));
    }

    private static RecipeSearchExtensionRegistry.Compilation compile(MachineRecipe definition) {
        var candidates = new CompiledRecipeSet<ItemResourceKey>(
                List.of(new RecipeCandidate<>(RECIPE, 0, List.of(), List.of())));
        return RecipeSearchExtensionRegistry.compile(candidates, Map.of(RECIPE, definition));
    }

    private static List<RecipeSearchBinding.ChemicalGroup> chemicalGroups(RecipeSearchExtensionRegistry.Compilation compiled) {
        return compiled.bindings().getFirst().stream().flatMap(binding -> binding.requiredChemicals().stream()).toList();
    }

    private static void assertUnanchored(GameTestHelper helper, RecipeSearchExtensionRegistry.Compilation compiled) {
        helper.assertTrue(compiled.bindings().getFirst().size() == 1, "Missing neutral necessary-condition binding");
        var binding = compiled.bindings().getFirst().getFirst();
        helper.assertTrue(
                binding.requiredItems().isEmpty() && binding.requiredFluids().isEmpty() && binding.requiredChemicals().isEmpty() && binding.requiredEnergyHatches().isEmpty(),
                "Dynamic or optional Chemical declaration emitted an exclusion condition");
        helper.assertTrue(
                !compiled.fallbackRanks().get(0) && compiled.transformedRanks().get(0),
                "Neutral conditions disabled independent indexes or branch preparation");
    }
}
