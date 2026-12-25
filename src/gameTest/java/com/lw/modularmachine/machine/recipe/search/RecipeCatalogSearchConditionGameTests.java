package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.fluid.FluidRecipeIndex;
import com.lw.modularmachine.machine.recipe.search.index.item.ItemRecipeIndex;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@GameTestHolder("mmcece_i2_public_search_conditions")
@PrefixGameTestTemplate(false)
public final class RecipeCatalogSearchConditionGameTests {

    private static final String RECIPE_ID = "test:condition";

    @GameTest(template = "empty16")
    public static void itemOrBindingRetainsTheCandidateWhenEitherBranchIsPresent(GameTestHelper helper) {
        var brick = new ItemInputMatcher.Exact(new ItemStack(Items.BRICK));
        var feather = new ItemInputMatcher.Exact(new ItemStack(Items.FEATHER));
        var binding = new RecipeSearchBinding(RecipeSearchCondition.any(List.of(
                new RecipeSearchCondition.Item(new RecipeSearchBinding.ItemGroup("", brick)),
                new RecipeSearchCondition.Item(new RecipeSearchBinding.ItemGroup("", feather)))));
        var necessary = compile(binding);
        var itemIndex = ItemRecipeIndex.withBoundClauses(recipeSet(), necessary.itemBindings());
        var brickQuery = itemIndex.query(Map.of(ItemResourceKey.ofMatcher(brick, ""), 1L));
        var featherQuery = itemIndex.query(Map.of(ItemResourceKey.ofMatcher(feather, ""), 1L));

        assertTrue(brickQuery.matchesRank(0), "First OR branch is a valid necessary-condition witness");
        assertTrue(featherQuery.matchesRank(0), "Second OR branch is a valid necessary-condition witness");
        assertTrue(brickQuery.select(null).get(0));
        assertTrue(featherQuery.select(null).get(0));
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void crossResourceOrDoesNotBecomeAnItemOrFluidExclusion(GameTestHelper helper) {
        var dirt = new ItemInputMatcher.Exact(new ItemStack(Items.DIRT));
        var binding = new RecipeSearchBinding(RecipeSearchCondition.any(List.of(
                new RecipeSearchCondition.Item(new RecipeSearchBinding.ItemGroup("", dirt)),
                fluid("", "minecraft:water"))));
        var necessary = compile(binding);
        var itemIndex = ItemRecipeIndex.withBoundClauses(recipeSet(), necessary.itemBindings());
        var fluidIndex = FluidRecipeIndex.withBoundClauses(
                List.of(RECIPE_ID), ignored -> List.of(), ignored -> RecipeSelectors.NONE,
                necessary.fluidBindings()::get);

        assertTrue(necessary.fluidBindings().get(RECIPE_ID).isEmpty());
        assertTrue(itemIndex.query(Map.of()).select(null).get(0), "No per-item necessary condition is safe for a cross-resource OR");
        assertTrue(new RequiredInputQuery<>(fluidIndex.inputs(), Set.of()).select(null).get(0),
                "No per-fluid necessary condition is safe for a cross-resource OR");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void fluidOrWithDifferentSelectorsKeepsBothPhysicalHatchBranches(GameTestHelper helper) {
        var binding = new RecipeSearchBinding(RecipeSearchCondition.any(List.of(
                fluid("water_port", "minecraft:water"),
                fluid("lava_port", "minecraft:lava"))));
        var necessary = compile(binding);
        var fluidIndex = FluidRecipeIndex.withBoundClauses(
                List.of(RECIPE_ID), ignored -> List.of(), ignored -> RecipeSelectors.NONE,
                necessary.fluidBindings()::get);
        var water = new RequiredInputQuery<>(fluidIndex.inputs(), Set.of(new FluidRecipeIndex.Key(Fluids.WATER, "water_port")));
        var lava = new RequiredInputQuery<>(fluidIndex.inputs(), Set.of(new FluidRecipeIndex.Key(Fluids.LAVA, "lava_port")));

        assertTrue(water.select(null).get(0), "Water on its declared selector satisfies the first OR branch");
        assertTrue(lava.select(null).get(0), "Lava on its declared selector satisfies the second OR branch");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void crossExtensionConditionsAreCombinedAsAndWithoutExceedingGroupBounds(GameTestHelper helper) {
        var dirt = new ItemInputMatcher.Exact(new ItemStack(Items.DIRT));
        var brick = new ItemInputMatcher.Exact(new ItemStack(Items.BRICK));
        var first = new RecipeSearchBinding(RecipeSearchCondition.any(List.of(
                new RecipeSearchCondition.Item(new RecipeSearchBinding.ItemGroup("", dirt)),
                new RecipeSearchCondition.Item(new RecipeSearchBinding.ItemGroup("", brick)))));
        var second = new RecipeSearchBinding(RecipeSearchCondition.any(List.of(
                new RecipeSearchCondition.Item(new RecipeSearchBinding.ItemGroup("", brick)),
                new RecipeSearchCondition.Item(new RecipeSearchBinding.ItemGroup("", dirt)))));
        var compilation = new RecipeSearchExtensionRegistry.Compilation(
                List.of(), List.of(List.of(first, second)), new BitSet(), new BitSet(), false);
        var necessary = RecipeCatalog.compileNecessaryBindings(compilation, List.of(RECIPE_ID));
        var index = ItemRecipeIndex.withBoundClauses(recipeSet(), necessary.itemBindings());

        assertTrue(index.query(Map.of(ItemResourceKey.ofMatcher(dirt, ""), 1L)).matchesRank(0));
        assertTrue(index.query(Map.of(ItemResourceKey.ofMatcher(brick, ""), 1L)).matchesRank(0));
        assertTrue(!index.query(Map.of()).matchesRank(0));
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void legalIndependentExtensionsKeepABoundedProofWithoutReapplyingDeclarationLimits(GameTestHelper helper) {
        var matcher = new ItemInputMatcher.Exact(new ItemStack(Items.BRICK));
        var first = new ArrayList<RecipeSearchBinding.ItemGroup>();
        var second = new ArrayList<RecipeSearchBinding.ItemGroup>();
        for (int row = 0; row < 200; row++) {
            first.add(new RecipeSearchBinding.ItemGroup("row_" + row, matcher));
            second.add(new RecipeSearchBinding.ItemGroup("row_" + (row + 200), matcher));
        }
        var compilation = new RecipeSearchExtensionRegistry.Compilation(
                List.of(), List.of(List.of(new RecipeSearchBinding(first), new RecipeSearchBinding(second))),
                new BitSet(), new BitSet(), true);
        var necessary = RecipeCatalog.compileNecessaryBindings(compilation, List.of(RECIPE_ID));
        var clauses = necessary.itemBindings().getFirst();
        var captured = new HashMap<ItemResourceKey, Long>();
        clauses.forEach(clause -> clause.forEach(group -> captured.put(ItemResourceKey.ofMatcher(group.matcher(), group.selector()), 1L)));
        var index = ItemRecipeIndex.withBoundClauses(recipeSet(), necessary.itemBindings());

        assertEquals(256, clauses.size(), "Catalog proof stays bounded independently of each extension declaration");
        assertTrue(index.query(captured).matchesRank(0));
        var required = clauses.getFirst().getFirst();
        captured.remove(ItemResourceKey.ofMatcher(required.matcher(), required.selector()));
        assertTrue(!index.query(captured).matchesRank(0), "Retained independent conditions still exclude missing inputs");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void unsupportedIndependentExtensionDoesNotEraseKnownNecessaryInputs(GameTestHelper helper) {
        var matcher = new ItemInputMatcher.Exact(new ItemStack(Items.BRICK));
        var compilation = new RecipeSearchExtensionRegistry.Compilation(
                List.of(), List.of(List.of(
                        new RecipeSearchBinding(new RecipeSearchCondition.Unsupported(Set.of(
                                ResourceType.ITEM))),
                        new RecipeSearchBinding(List.of(new RecipeSearchBinding.ItemGroup("", matcher))))),
                new BitSet(), new BitSet(), true);
        var necessary = RecipeCatalog.compileNecessaryBindings(compilation, List.of(RECIPE_ID));
        var index = ItemRecipeIndex.withBoundClauses(recipeSet(), necessary.itemBindings());

        assertTrue(!index.query(Map.of()).matchesRank(0));
        assertTrue(index.query(Map.of(ItemResourceKey.ofMatcher(matcher, ""), 1L)).matchesRank(0));
        helper.succeed();
    }

    private static void assertTrue(boolean condition) {
        assertTrue(condition, "Necessary input condition assertion failed");
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new GameTestAssertException(message);
        }
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        assertTrue(Objects.equals(expected, actual), message + "; expected " + expected + ", actual " + actual);
    }

    private static RecipeCatalog.NecessaryBindings compile(RecipeSearchBinding binding) {
        var compilation = new RecipeSearchExtensionRegistry.Compilation(
                List.of(), List.of(List.of(binding)), new BitSet(), new BitSet(), false);
        return RecipeCatalog.compileNecessaryBindings(compilation, List.of(RECIPE_ID));
    }

    private static CompiledRecipeSet<ItemResourceKey> recipeSet() {
        return new CompiledRecipeSet<>(List.of(new RecipeCandidate<>(RECIPE_ID, 0, List.of(), List.of())));
    }

    private static RecipeSearchCondition.Fluid fluid(String selector, String id) {
        return new RecipeSearchCondition.Fluid(new RecipeSearchBinding.FluidGroup(
                selector, List.of(ResourceLocation.parse(id))));
    }
}
