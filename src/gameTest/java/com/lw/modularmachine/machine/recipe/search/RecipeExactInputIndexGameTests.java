package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.index.item.ItemRecipeIndex;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Full physical capture and logical-condition queries for exact component keys.
 */
@GameTestHolder("mmcece_exact_input_index")
@PrefixGameTestTemplate(false)
public final class RecipeExactInputIndexGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_recipe_resources");

    private RecipeExactInputIndexGameTests() {}

    @GameTest(templateNamespace = "mmcece_input_preparation", template = "empty16", timeoutTicks = 100)
    public static void fourThousandComponentVariantsDoNotAddPhysicalCaptureWork(GameTestHelper helper) {
        var candidates = new ArrayList<RecipeCandidate<ItemResourceKey>>();
        var registries = helper.getLevel().registryAccess();
        for (int variant = 0; variant < 4096; variant++) {
            candidates
                    .add(candidate(String.format("variant_%04d", variant), ItemResourceKey.of(marker(variant), registries)));
        }
        var catalog = new RecipeCatalog(MACHINE, candidates);
        var ticket = supplied(helper, marker(4095));
        var capture = new RecipeSearchResources(catalog).new GroupItems(ticket);
        int physicalWork = ticket.hatches().size() + ticket.hatches().stream().mapToInt(hatch -> hatch.itemSlotCount()).sum();
        int work = 0;
        helper.assertValueEqual(capture.advance(0), 0, "No physical capture work with zero owner budget");
        while (!capture.complete() && work < physicalWork + 32) {
            helper.assertValueEqual(capture.advance(1), 1, "Physical capture respects one-work slices");
            work++;
        }
        helper.assertTrue(capture.complete(), "Exact variants added a same-item matcher scan to physical capture");
        helper.assertTrue(
                catalog.itemInputMatchers(Items.PAPER).isEmpty(),
                "Top-level exact keys entered the broad item bucket");
        var query = catalog
                .candidateQuery(capture.snapshot().inputs(), List.of(), catalog.candidateFilter(null), 4096, null);
        int queryWork = 0;
        while (!query.complete() && queryWork < 128) {
            helper.assertTrue(query.advance(1) <= 1, "Exact posting query exceeded its remaining owner budget");
            queryWork++;
        }
        helper.assertTrue(query.complete(), "A unique exact key walked the complete candidate rank space");
        helper.assertTrue(
                query.candidates().stream().map(RecipeCandidate::id).toList().equals(List.of("test:variant_4095")),
                "Full exact component identity did not select only the supplied variant");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_input_preparation", template = "empty16", timeoutTicks = 100)
    public static void exactLookupKeepsComponentsSelectorsAndPrivatePrototype(GameTestHelper helper) {
        var source = marker(7);
        var matcher = new ItemInputMatcher.Exact(source);
        var group = new RecipeSearchBinding.ItemGroup("marked", matcher);
        var index = ItemRecipeIndex.withBoundClauses(singleRecipeSet(), List.of(List.of(List.of(group))));
        source.set(DataComponents.CUSTOM_NAME, Component.literal("edited source"));
        matcher.prototype().item().orElseThrow().set(DataComponents.CUSTOM_NAME, Component.literal("edited public view"));
        var physical = ItemResourceKey.of(marker(7), helper.getLevel().registryAccess()).withSelector("marked");
        var found = index.exactMatcher(physical);
        helper
                .assertTrue(found != null && found.matches(physical), "Private exact lookup changed after public stack edits");
        helper.assertTrue(
                index.exactMatcher(physical.withSelector("other")) == null,
                "Exact lookup ignored the resource selector");
        helper.assertTrue(
                index.exactMatcher(
                        ItemResourceKey.of(marker(8), helper.getLevel().registryAccess()).withSelector("marked")) == null,
                "Exact lookup conflated distinct components of the same item");
        helper.assertTrue(
                index.query(Map.of(found.condition(), 1L)).matchesRank(0),
                "The lookup lost its original logical condition key");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_input_preparation", template = "empty16", timeoutTicks = 100)
    public static void exactAndBroadConditionsReceiveOnePhysicalCountEach(GameTestHelper helper) {
        var paper = ResourceLocation.parse("minecraft:paper");
        var exact = new ItemInputMatcher.Exact(marker(4));
        var item = new ItemInputMatcher.ItemId(paper);
        var tag = new ItemInputMatcher.Tag(ResourceLocation.parse("test:paper"), List.of(paper));
        var union = new ItemInputMatcher.AnyOf(
                List.of(exact, new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:iron_ingot"))));
        var declarations = List.<ItemInputMatcher>of(exact, item, tag, union);
        var candidates = new ArrayList<RecipeCandidate<ItemResourceKey>>();
        for (int row = 0; row < declarations.size(); row++) {
            candidates.add(candidate("mixed_" + row, ItemResourceKey.ofMatcher(declarations.get(row), "")));
        }
        var catalog = new RecipeCatalog(MACHINE, candidates);
        var supplied = marker(4);
        supplied.setCount(5);
        var ticket = supplied(helper, supplied);
        var capture = new RecipeSearchResources(catalog).new GroupItems(ticket);
        int work = 0;
        while (!capture.complete() && work < 128) {
            helper.assertTrue(capture.advance(1) <= 1, "Mixed capture exceeded one-work slices");
            work++;
        }
        helper.assertTrue(capture.complete(), "Mixed exact/ItemId/Tag/AnyOf capture failed to finish");
        var snapshot = capture.snapshot();
        for (var declaration : declarations) {
            helper.assertValueEqual(
                    snapshot.inputCount(ItemResourceKey.ofMatcher(declaration, "")),
                    5L,
                    "One physical stack must count once for each independent necessary condition");
        }
        var query = catalog.candidateQuery(snapshot.inputs(), List.of(), catalog.candidateFilter(null), 4, null);
        for (int visit = 0; !query.complete() && visit < 128; visit++) {
            helper.assertTrue(query.advance(1) <= 1, "Mixed query exceeded one-work slices");
        }
        helper.assertTrue(
                query.complete() && query.candidates().size() == 4,
                "Exact lookup changed broad condition membership or mixed query results");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_input_preparation", template = "empty16", timeoutTicks = 100)
    public static void newlyAvailableItemKeyFindsEveryAffectedConditionRank(GameTestHelper helper) {
        var brick = new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:brick"));
        var feather = new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:feather"));
        var iron = new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:iron_ingot"));
        var choice = new ItemInputMatcher.AnyOf(List.of(feather, iron));
        var candidates = new CompiledRecipeSet<ItemResourceKey>(
                List.of(
                        new RecipeCandidate<ItemResourceKey>("test:conjunctive", 2, List.of(), List.of()),
                        new RecipeCandidate<ItemResourceKey>("test:choice", 1, List.of(), List.of())));
        var clauses = List.of(
                List.of(
                        List.of(new RecipeSearchBinding.ItemGroup("", brick)),
                        List.of(new RecipeSearchBinding.ItemGroup("", feather))),
                List.of(List.of(new RecipeSearchBinding.ItemGroup("", choice))));
        var index = ItemRecipeIndex.withBoundClauses(candidates, clauses);

        var newlyAvailableFeather = ItemResourceKey.ofMatcher(feather, "");
        var newlyAvailableIron = ItemResourceKey.ofMatcher(iron, "");
        var affectedByFeather = index.potentiallyAffectedRanks(Set.of(newlyAvailableFeather));
        helper.assertTrue(affectedByFeather.get(0), "A non-anchor AND condition must add its recipe rank");
        helper.assertTrue(affectedByFeather.get(1), "A newly satisfied AnyOf member must add its recipe rank");
        helper.assertTrue(
                !index.potentiallyAffectedRanks(Set.of(newlyAvailableIron)).get(0),
                "An unrelated key must not add a recipe whose matching AND condition remains absent");
        helper.succeed();
    }

    @GameTest(templateNamespace = "mmcece_input_preparation", template = "empty16", timeoutTicks = 100)
    public static void unknownFallbackRemainsEligibleBesideAnExactLookup(GameTestHelper helper) {
        var matcher = new ItemInputMatcher.Exact(marker(1));
        var candidates = new CompiledRecipeSet<ItemResourceKey>(
                List.of(
                        new RecipeCandidate<>("test:a_fallback", 0, List.of(), List.of()),
                        new RecipeCandidate<>("test:b_exact", 0, List.of(), List.of())));
        var index = new ItemRecipeIndex(
                candidates,
                List.of(
                        new RecipeSearchBinding(new RecipeSearchCondition.Unsupported(Set.of(ResourceType.ITEM))),
                        new RecipeSearchBinding(List.of(new RecipeSearchBinding.ItemGroup("", matcher)))));
        helper.assertTrue(index.fallbackRanks().get(0), "Unsupported input lost its conservative fallback rank");
        var empty = index.query(Map.of()).select(null);
        helper.assertTrue(
                empty.cardinality() == 1 && empty.get(0),
                "Absent exact input excluded an unrelated unknown fallback");
        var exact = index.exactMatcher(ItemResourceKey.of(marker(1), helper.getLevel().registryAccess()));
        helper.assertTrue(exact != null, "Exact membership beside fallback was not compiled");
        helper.assertTrue(
                index.query(Map.of(exact.condition(), 1L)).select(null).cardinality() == 2,
                "Exact membership incorrectly strengthened or replaced the unknown fallback");
        helper.succeed();
    }

    private static RecipeCandidate<ItemResourceKey> candidate(String name, ItemResourceKey key) {
        return new RecipeCandidate<>("test:" + name, 0, List.of(new RecipeCandidate.Input<>(key, 1)), List.of());
    }

    private static CompiledRecipeSet<ItemResourceKey> singleRecipeSet() {
        return new CompiledRecipeSet<>(List.of(new RecipeCandidate<>("test:one", 0, List.of(), List.of())));
    }

    private static ItemStack marker(int variant) {
        var stack = new ItemStack(Items.PAPER);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Exact Candidate " + variant));
        return stack;
    }

    private static RecipeExecutionTicket supplied(GameTestHelper helper, ItemStack stack) {
        var owner = RecipeResourceRegressionGameTests.build(helper, false).owner();
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(owner.structurePosition().offset(-1, 0, 1));
        input.resources().inventory().setStackInSlot(0, stack);
        return RecipeExecutionTicket.capture(owner).orElseThrow();
    }
}
