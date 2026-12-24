package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeManager;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;

import java.util.List;
import java.util.Map;

/**
 * Real staging against a detached manager; run separately from resource reload
 * tests.
 */
@GameTestHolder("mmcece_staged_tag_publication")
@PrefixGameTestTemplate(false)
public final class StagedItemTagPublicationGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_recipe_resources");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("typed_test:staged_native_tag");
    private static final ResourceLocation TAG = ResourceLocation.parse("typed_test:staged_native_members");

    private StagedItemTagPublicationGameTests() {}

    @GameTest(template = "empty16", batch = "staged_tag_publication")
    public static void nativeStagedTagsReplaceTheInstalledHolderAndSkipAnEmptyMatcher(GameTestHelper helper) {
        var liveManager = helper.getLevel().getServer().getRecipeManager();
        var liveView = liveManager.getRecipes();
        long structureEpoch = StructureService.definitionEpoch();
        var manager = new RecipeManager(helper.getLevel().registryAccess());
        var machine = StructureService.definitionsSnapshot(manager).get(MACHINE);
        helper.assertTrue(
                machine != null && machine.recipeModifiers().isEmpty(),
                "Native staging fixture requires its unmodified resource-test machine");

        var symbolic = declaration(helper, List.of());
        var original = new RecipeHolder<>(RECIPE, MachineRecipeCompiler.compile(symbolic));
        stage(helper, manager, symbolic, List.of(Items.OAK_PLANKS));
        var first = installed(helper, manager);
        helper.assertTrue(
                first != original.value(),
                "Staged matcher resolution must install its new definition even without imports or default changes");
        assertMembers(helper, first, List.of(Items.OAK_PLANKS));
        helper.assertTrue(
                tag(original.value()).members().isEmpty(),
                "Staging must leave the original symbolic definition detached");

        // The native declaration and holder agree on the old snapshot. The next
        // staged tag snapshot remains authoritative even though its ID is unchanged.
        var previousMembers = declaration(helper, List.of(Items.OAK_PLANKS));
        helper.assertTrue(
                MachineRecipeCompiler.compile(previousMembers).sameDefinition(first),
                "Second-stage declaration must match the actually installed holder");
        manager = new RecipeManager(helper.getLevel().registryAccess());
        stage(helper, manager, previousMembers, List.of(Items.BIRCH_PLANKS));
        var second = installed(helper, manager);
        helper.assertTrue(second != first, "New tag members require a new installed definition");
        assertMembers(helper, second, List.of(Items.BIRCH_PLANKS));
        assertMembers(helper, first, List.of(Items.OAK_PLANKS));

        var rejecting = new RecipeManager(helper.getLevel().registryAccess());
        var currentMembers = declaration(helper, List.of(Items.BIRCH_PLANKS));
        helper.assertTrue(
                MachineRecipeCompiler.compile(currentMembers).sameDefinition(second),
                "Rejected-stage declaration must match the installed generation");
        stage(helper, rejecting, currentMembers, List.of());
        helper.assertTrue(
                rejecting.byKey(RECIPE).isEmpty() && rejecting.getAllRecipesFor(MachineRecipeRegistries.ITEM_TYPE.get()).isEmpty(),
                "Empty staged tag skips the recipe and stages an empty machine recipe table");
        helper.assertTrue(
                installed(helper, manager) == second,
                "Detached staging retains the previous manager's installed definition and table");
        assertMembers(helper, second, List.of(Items.BIRCH_PLANKS));
        helper.assertTrue(
                StructureService.definitionEpoch() == structureEpoch,
                "Detached staging must not publish another machine definition generation");
        helper.assertTrue(
                helper.getLevel().getServer().getRecipeManager() == liveManager && liveManager.getRecipes() == liveView,
                "Detached staging must not replace the live server recipe manager or its table");
        helper.succeed();
    }

    private static MachineRecipeDeclaration declaration(GameTestHelper helper, List<Item> members) {
        var json = JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,
                 "inputs":[{"ingredient":{"kind":"tag","id":"typed_test:staged_native_members"},"amount":2}],
                 "outputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}]}
                """).getAsJsonObject();
        var defaults = MachineRecipeCompiler.currentDefaults();
        json.addProperty("parallelized", defaults.parallelized());
        json.addProperty("failure_action", defaults.failureAction().serialized());
        if (!members.isEmpty()) {
            var captured = new JsonArray();
            members.forEach(item -> captured.add(BuiltInRegistries.ITEM.getKey(item).toString()));
            json.getAsJsonArray("inputs").get(0).getAsJsonObject().getAsJsonObject("ingredient").add("members", captured);
        }
        return RecipeTestDefinitions.decode(json, helper.getLevel().registryAccess());
    }

    private static void stage(GameTestHelper helper, RecipeManager manager, MachineRecipeDeclaration declaration, List<Item> members) {
        MachineRecipeService.stage(
                manager,
                new RecipeScriptSources.Snapshot(
                        List.of(new RecipeScriptSources.Candidate(RECIPE, declaration, RecipeScriptCallbacks.Bindings.EMPTY)),
                        RecipeScriptSources.NO_CALLBACK_GENERATION),
                helper.getLevel().registryAccess(),
                new RecipeAdapterTags(Map.of(TAG, members)));
    }

    private static MachineRecipe installed(GameTestHelper helper, RecipeManager manager) {
        helper.assertValueEqual(
                manager.getRecipes().size(),
                1,
                "Native regression must not be masked by imported or Java recipe additions: " + manager.getRecipeIds().sorted()
                        .toList());
        var holder = manager.byKey(RECIPE).orElseThrow();
        helper.assertTrue(holder.value() instanceof MachineRecipe, "Native machine recipe must remain installed");
        helper.assertTrue(
                manager.getAllRecipesFor(MachineRecipeRegistries.ITEM_TYPE.get()).getFirst() == holder,
                "ID and recipe-type views must share the actually installed holder");
        return (MachineRecipe) holder.value();
    }

    private static ItemInputMatcher.Tag tag(MachineRecipe recipe) {
        return (ItemInputMatcher.Tag) recipe.inputs().getFirst().matcher().orElseThrow();
    }

    private static void assertMembers(GameTestHelper helper, MachineRecipe recipe, List<Item> members) {
        helper.assertValueEqual(tag(recipe).id(), TAG, "Stable symbolic tag identity");
        helper.assertValueEqual(
                tag(recipe).members(),
                members.stream().map(BuiltInRegistries.ITEM::getKey).sorted().toList(),
                "Installed definition uses only its staged tag members");
    }
}
