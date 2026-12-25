package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchInvalidation;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalogService;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Focused search-proof regressions, separate from production acceptance. */
@GameTestHolder("mmcece_search_liveness")
@PrefixGameTestTemplate(false)
public final class RecipeSearchLivenessGameTests {

    private RecipeSearchLivenessGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void topLevelItemMatcherUsesStagedTagSnapshot(GameTestHelper helper) {
        var json = JsonParser.parseString("""
                {"type":"mmcece:machine","machine":"mmcece:test_recipe_resources","duration":20,
                 "inputs":[{"amount":1,
                            "ingredient":{"kind":"any_of","values":[{"kind":"tag","id":"test:search_input"}]}}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """).getAsJsonObject();
        var registries = helper.getLevel().registryAccess();
        var source = RecipeTestDefinitions.decode(json, registries);
        var members = new RecipeAdapterTags(Map.of(ResourceLocation.parse("test:search_input"), List.of(Items.DIRT)));
        var resolved = RecipeItemMatcherCompilation.resolve(source, members);
        var input = resolved.resources().get(RecipeResourceDefinitions.ITEM).inputs().getFirst();
        helper.assertTrue(
                input.matcher().orElseThrow().matches(new ItemStack(Items.DIRT)),
                "Staged tag member did not resolve");
        helper.assertTrue(
                !input.matcher().orElseThrow().matches(new ItemStack(Items.STONE)),
                "A non-member passed the resolved matcher");

        var changed = RecipeItemMatcherCompilation.resolve(
                source,
                new RecipeAdapterTags(Map.of(ResourceLocation.parse("test:search_input"), List.of(Items.STONE))));
        helper.assertTrue(
                !resolved.resources().equals(changed.resources()),
                "Tag member changes did not alter recipe definition identity");
        boolean rejectedEmptyTag = false;
        try {
            RecipeItemMatcherCompilation.resolve(source, new RecipeAdapterTags(Map.of()));
        } catch (IllegalArgumentException expected) {
            rejectedEmptyTag = true;
        }
        helper.assertTrue(rejectedEmptyTag, "An empty tag snapshot was published as an unmatchable input");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void staged_tag_or_query_reaches_real_search_and_keeps_and_rows_required(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var owner = (MachineControllerBlockEntity) ticket.owner();
        var id = ResourceLocation.parse("mmcece:search_index_tag_or_and");
        var json = JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":20,
                 "inputs":[
                   {"amount":1,
                    "ingredient":{"kind":"tag","id":"test:search_index_input"}},
                   {"stack":{"id":"minecraft:diamond"},"amount":1}
                 ],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """).getAsJsonObject();
        var registries = helper.getLevel().registryAccess();
        var declaration = RecipeTestDefinitions.decode(json, registries);
        var stagedTags = new RecipeAdapterTags(
                Map.of(ResourceLocation.parse("test:search_index_input"), List.of(Items.DIRT, Items.STONE)));
        var definition = MachineRecipeCompiler.compile(RecipeItemMatcherCompilation.resolve(declaration, stagedTags));
        var candidate = definition.compile(id, registries);
        var catalog = RecipeCatalog.fromDefinitions(
                definition.machineId(),
                List.of(candidate),
                Map.of(id.toString(), definition),
                () -> true,
                null,
                List.of());

        var input = hatch(helper, ticket, HatchKind.ITEM_INPUT);
        input.resources().inventory().setStackInSlot(0, new ItemStack(Items.STONE));
        var missingAndRow = searchToTerminal(helper, RecipeSearch.begin(owner, catalog).orElseThrow());
        helper.assertTrue(
                missingAndRow.status() == RecipePlanner.Status.NO_MATCH,
                "A missing AND row passed the Tag OR index");

        input.resources().inventory().setStackInSlot(1, new ItemStack(Items.DIAMOND));
        var matched = searchToTerminal(helper, RecipeSearch.begin(owner, catalog).orElseThrow());
        helper.assertTrue(
                matched.status() == RecipePlanner.Status.SELECTED && matched.plan().orElseThrow().recipe().id().equals(id.toString()),
                "The staged Tag member present only in physical inventory was excluded before the real matcher");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void changed_input_is_a_lost_proof_not_a_complete_no_match(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var owner = (MachineControllerBlockEntity) ticket.owner();
        var id = ResourceLocation.parse("mmcece:search_liveness_exact");
        var json = JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":20,
                 "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """).getAsJsonObject();
        var registries = helper.getLevel().registryAccess();
        var definition = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(json, registries));
        var catalog = RecipeCatalog.fromDefinitions(
                definition.machineId(),
                List.of(definition.compile(id, registries)),
                Map.of(id.toString(), definition),
                () -> true,
                null,
                List.of());
        // The shared fixture seeds two dirt. A two-to-three update now preserves
        // scoped quantity-only preparation, so capture an empty key domain here.
        hatch(helper, ticket, HatchKind.ITEM_INPUT).resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
        helper.assertTrue(
                !RecipeSearch.wakesOnHatchChange(catalog, HatchKind.ENERGY_INPUT) && !RecipeSearch.wakesOnHatchChange(catalog, HatchKind.ENERGY_OUTPUT) && RecipeSearch.wakesOnHatchChange(catalog, HatchKind.ITEM_INPUT),
                "The native catalog must wake on material changes and keep its retry deadline during FE transfers");
        try (var charging = RecipeSearch.begin(owner, catalog).orElseThrow()) {
            var energy = hatch(helper, ticket, HatchKind.ENERGY_INPUT);
            helper.assertTrue(energy.resources().energy().receiveEnergy(1, false) == 1, "Energy fixture did not change");
            var miss = searchToTerminal(helper, charging);
            helper.assertTrue(
                    miss.status() == RecipePlanner.Status.NO_MATCH && !charging.resourcesChangedAtCompletion(),
                    "Charging alone forced a new search for the same missing input");
        }
        var search = RecipeSearch.begin(owner, catalog).orElseThrow();
        hatch(helper, ticket, HatchKind.ITEM_INPUT).resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 3));
        var result = search.advance(1);
        for (int visit = 0; result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visit < 16_384; visit++) {
            result = search.advance(1);
        }
        helper.assertTrue(
                result.status() == RecipePlanner.Status.NO_MATCH && result.plan().isEmpty(),
                "The captured empty input pass must finish within finite work without granting a payment plan");
        helper.assertTrue(
                search.resourcesChangedAtCompletion() && search.missingInputs() == null,
                "A changed completed pass cannot retain a current missing-input conclusion");
        helper.assertTrue(owner.runningRecipe().isEmpty(), "The captured empty pass cannot install a paid run");
        helper.assertValueEqual(
                hatch(helper, ticket, HatchKind.ITEM_INPUT).resources().inventory().getStackInSlot(0).getCount(),
                3,
                "The obsolete empty pass cannot debit the current refill");
        search.close();
        var fresh = RecipeSearch.begin(owner, catalog).orElseThrow().advance(16_384);
        helper
                .assertTrue(fresh.status() == RecipePlanner.Status.SELECTED, "A fresh search did not recover the legal recipe");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 512)
    public static void candidate_query_budget_resumes_across_server_ticks(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var owner = (MachineControllerBlockEntity) ticket.owner();
        var input = hatch(helper, ticket, HatchKind.ITEM_INPUT);
        input.resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
        var registries = helper.getLevel().registryAccess();
        var definition = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":20,
                 "inputs":[{"stack":{"id":"minecraft:diamond"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """).getAsJsonObject(), registries));
        var candidates = new ArrayList<RecipeCandidate<ItemResourceKey>>();
        var definitions = new HashMap<String, MachineRecipe>();
        // Keep enough candidates to force resumable work while allowing the full
        // preparation/planner path to complete inside this focused fixture.
        for (int index = 0; index < 24; index++) {
            var id = ResourceLocation.parse("mmcece:budgeted_" + String.format("%03d", index));
            candidates.add(definition.compile(id, registries));
            definitions.put(id.toString(), definition);
        }
        var catalog = RecipeCatalog
                .fromDefinitions(definition.machineId(), candidates, definitions, () -> true, null, List.of());
        // Let the controller's first normal server tick reconcile its structure
        // registration before capturing the multi-tick search proof.
        helper.runAfterDelay(2, () -> {
            advanceStructureUntilCommitted(helper, owner);
            // Keep the live machine's native dirt recipes ineligible while this
            // independent search fixture exercises the resumable candidate query.
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIAMOND));
            var started = RecipeSearch.begin(owner, catalog);
            helper.assertTrue(
                    started.isPresent(),
                    "Search unavailable after structure settle: registration=" + owner
                            .structureRegistration() + ", structure=" + owner.canCommitStructure() + ", production=" +
                            owner
                                    .canCommitProduction() +
                            ", verification=" + owner.verificationState() + ", machine=" + owner
                                    .structureMachineId() +
                            ", catalogMachine=" + catalog
                                    .machineId() +
                            ", catalogCurrent=" + catalog.isCurrent());
            var search = started.orElseThrow();
            // begin() refreshes ordinary upgrade sources as part of the capture. Take
            // the diagnostic baseline after that publication, not before it.
            long upgradeEpoch = UpgradeCatalogService.snapshot().epoch();
            var upgradeState = owner.upgradeStartState("main");
            var registration = owner.structureRegistration();
            var upgradeBuses = List.copyOf(owner.upgradeCallbackBuses());
            var visits = new int[1];
            Runnable[] advance = new Runnable[1];
            advance[0] = () -> {
                RecipeSearch.Result result;
                try {
                    result = search.advance(1);
                } catch (RecipeSearchInvalidation invalidation) {
                    var currentUpgradeState = owner.upgradeStartState("main");
                    var currentSnapshot = owner.upgradeSnapshot();
                    helper.assertTrue(
                            false,
                            invalidation.getMessage() + "; upgradeEpoch=" + upgradeEpoch + "/" + UpgradeCatalogService.snapshot()
                                    .epoch() + ", baselineUpgradeRevision=" +
                                    upgradeState.upgradeSnapshot()
                                            .revision() +
                                    ", currentUpgradeRevision=" + currentUpgradeState.upgradeSnapshot()
                                            .revision() +
                                    ", snapshotSame=" + (upgradeState
                                            .upgradeSnapshot() == currentSnapshot) +
                                    ", snapshotEqual=" + upgradeState
                                            .upgradeSnapshot().equals(currentSnapshot) +
                                    ", expectedSnapshotCurrent=" + owner
                                            .upgradeSnapshotCurrent(
                                                    upgradeState.upgradeSnapshot()) +
                                    ", registration=" + (registration == owner
                                            .structureRegistration()) +
                                    ", structure=" + owner
                                            .canCommitStructure() +
                                    ", runIdle=" + owner
                                            .upgradeRunIdle("main") +
                                    ", buses=" + upgradeBuses
                                            .size() +
                                    "/" + owner.upgradeCallbackBuses().size());
                    return;
                }
                visits[0]++;
                helper.assertTrue(result.workUsed() <= 1, "Candidate query exceeded its per-visit work budget");
                if (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
                    helper.assertTrue(result.workUsed() > 0, "Candidate query reported budget exhaustion without progress");
                    helper.assertTrue(result.plan().isEmpty(), "An unfinished candidate query exposed a plan");
                    helper.assertTrue(visits[0] < 500, "Candidate query did not finish within the bounded tick count");
                    // GameTest removes the currently iterated Runnable after invoking it;
                    // register a fresh wrapper so the next slice is not removed with it.
                    helper.runAfterDelay(1, () -> advance[0].run());
                    return;
                }
                helper.assertTrue(visits[0] > 10, "The candidate query did not actually span multiple server ticks");
                helper.assertTrue(
                        result.status() == RecipePlanner.Status.SELECTED && result.plan().orElseThrow().recipe().id().equals("mmcece:budgeted_000"),
                        "A budget-limited candidate query returned an incorrect terminal result: " + result.status());
                helper.succeed();
            };
            helper.runAfterDelay(1, () -> advance[0].run());
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void unrelated_fe_transfers_preserve_the_pure_search_context(GameTestHelper helper) {
        var original = RecipeResourceRegressionGameTests.build(helper, false);
        var roles = Set.of(
                new RecipeResourceRequirements.RequiredHatch(HatchKind.ITEM_INPUT, ""),
                new RecipeResourceRequirements.RequiredHatch(HatchKind.ITEM_OUTPUT, ""));
        var scoped = original.forRecipeHatches(roles);
        var energy = hatch(helper, original, HatchKind.ENERGY_INPUT);
        helper.assertTrue(energy.resources().energy().receiveEnergy(1, false) == 1, "Energy fixture did not change");
        helper.assertTrue(original.searchContextCurrent(), "FE transfer discarded the detached search");
        helper.assertTrue(scoped.preparationDependenciesCurrent(), "An unrelated FE port discarded recipe-scoped work");
        helper.assertTrue(scoped.preparationInvalidation().isEmpty(), "An unrelated FE port became the first failed fence");
        helper.assertTrue(!original.dependenciesCurrent(), "The old full ticket retained commit authority");
        helper.assertTrue(original.builtinSearchMissCurrent(), "Charging alone invalidated the idle retry deadline");
        hatch(helper, original, HatchKind.ITEM_INPUT).resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 3));
        helper.assertTrue(!original.builtinSearchMissCurrent(), "A same-key item refill was hidden by an FE transfer");
        helper.succeed();
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, RecipeExecutionTicket ticket, HatchKind kind) {
        var snapshot = ticket.hatches().stream().filter(value -> value.kind() == kind).findFirst()
                .orElseThrow(() -> new IllegalStateException("Missing " + kind + " port in symbolic fixture"));
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(snapshot.position());
    }

    private static void advanceStructureUntilCommitted(GameTestHelper helper, StructureService.StructureSubject owner) {
        var level = (ServerLevel) owner.structureLevel();
        // Reconcile any definition generation published during GameTest startup
        // before capturing a proof that must survive later server ticks.
        StructureService.register(owner);
        for (int attempt = 0; attempt < 200; attempt++) {
            var registration = owner.structureRegistration();
            if (registration != null && registration.canCommit(level)) {
                return;
            }
            StructureService.advance(level, 512, 64, 50_000_000L);
        }
        var registration = owner.structureRegistration();
        helper.assertTrue(
                registration != null && owner.structureRegistration() == registration && registration.canCommit(level),
                "Structure did not regain commit authority before the next search-budget slice");
    }

    private static RecipeSearch.Result searchToTerminal(GameTestHelper helper, RecipeSearch search) {
        var result = search.advance(1);
        for (int visit = 0; result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visit < 16_384; visit++) {
            result = search.advance(1);
        }
        helper.assertTrue(
                result.status() != RecipePlanner.Status.BUDGET_EXHAUSTED,
                "The indexed search did not finish within the test bound");
        return result;
    }
}
