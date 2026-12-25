package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;
import com.lw.modularmachine.api.recipe.search.RecipeSearchExtensionContract;
import com.lw.modularmachine.api.recipe.search.RecipeSearchExtensionId;
import com.lw.modularmachine.api.recipe.search.RecipeSearchExtensions;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.builtin.RecipeConditionLeafKeys;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.chemical.ChemicalRecipeIndex;
import com.lw.modularmachine.machine.recipe.search.index.energy.EnergyRecipeIndex;
import com.lw.modularmachine.machine.recipe.search.index.fluid.FluidRecipeIndex;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.mojang.serialization.Codec;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Public registration, physical capture and the production rank cursor share
 * one proof.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_i2_public_search_conditions")
@PrefixGameTestTemplate(false)
public final class RecipePublicConditionQueryGameTests {

    private static final String NAMESPACE = "mmcece_i2_public_search_conditions";
    private static final String RECIPE_NAMESPACE = "mmcece_i2_reference";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_recipe_resources");
    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("mekanism:hydrogen");
    private static final ItemInputMatcher ITEM = new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:brick"));
    private static final RecipeSearchCondition A = new RecipeSearchCondition.Item(
            new RecipeSearchBinding.ItemGroup("", ITEM));
    private static final RecipeSearchCondition F = new RecipeSearchCondition.Fluid(
            new RecipeSearchBinding.FluidGroup("", List.of(ResourceLocation.parse("minecraft:water"))));
    private static final RecipeSearchCondition C = new RecipeSearchCondition.Chemical(
            new RecipeSearchBinding.ChemicalGroup("", List.of(HYDROGEN)));
    private static final RecipeSearchCondition E = new RecipeSearchCondition.EnergyPort(
            new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, ""));
    private static boolean registered;

    private RecipePublicConditionQueryGameTests() {}

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (!List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(",")).contains(NAMESPACE)) {
            return;
        }
        event.add(
                MachineRecipeBuilder.create(ResourceLocation.parse(id("restart_or")), MACHINE, 5)
                        .itemInput(new ItemStack(Items.DIRT), 1).itemOutput(new ItemStack(Items.STONE), 1));
        if (registered) {
            return;
        }
        var resources = Set.of(ResourceType.ITEM, ResourceType.FLUID, ResourceType.CHEMICAL, ResourceType.ENERGY);
        var contract = new RecipeSearchExtensionContract(
                RecipeSearchExtensionContract.MatcherSemantics.AND,
                RecipeSearchExtensionContract.Proof.SOUND,
                resources,
                List.of(
                        new RecipeSearchExtensionContract.ResourcePresence(ResourceType.ITEM),
                        new RecipeSearchExtensionContract.ResourcePresence(ResourceType.FLUID),
                        new RecipeSearchExtensionContract.ResourcePresence(ResourceType.CHEMICAL),
                        new RecipeSearchExtensionContract.ItemMatcherLanguage(
                                Set.of(RecipeSearchExtensionContract.MatcherKind.ITEM)),
                        new RecipeSearchExtensionContract.FluidIdentityLanguage(),
                        new RecipeSearchExtensionContract.ChemicalIdentityLanguage(),
                        new RecipeSearchExtensionContract.EnergyHatchLanguage()),
                Set.of(RecipeSearchExtensionContract.MatcherSemantics.AND, RecipeSearchExtensionContract.MatcherSemantics.OR));
        for (String extension : List.of("primary", "secondary")) {
            RecipeSearchExtensions.register(
                    new RecipeSearchExtensionId<>(
                            ResourceLocation.fromNamespaceAndPath(RECIPE_NAMESPACE, extension),
                            Codec.STRING,
                            resources,
                            contract),
                    extension,
                    (recipe, declaration) -> {
                        if (!recipe.getNamespace().equals(RECIPE_NAMESPACE)) {
                            return Optional.empty();
                        }
                        var condition = conditions(recipe.getPath(), declaration.equals("secondary"));
                        return condition == null ? Optional.empty() : Optional.of(new RecipeSearchBinding(condition));
                    });
        }
        registered = true;
    }

    @GameTest(template = "empty16")
    public static void publicBindingRolesKeepTheirSelectorsAndNarrowCandidateTickets(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var catalog = catalog(List.of("roles", "fluid", "missing_energy"));
        var compilation = RecipeSearchExtensionRegistry.compile(catalog.recipes(), Map.of());
        var expected = Set.of(
                new RecipeResourceRequirements.RequiredHatch(HatchKind.ITEM_INPUT, "public_item"),
                new RecipeResourceRequirements.RequiredHatch(HatchKind.FLUID_INPUT, "public_fluid"),
                new RecipeResourceRequirements.RequiredHatch(HatchKind.CHEMICAL_INPUT, "public_chemical"),
                new RecipeResourceRequirements.RequiredHatch(HatchKind.ENERGY_INPUT, "public_energy_in"),
                new RecipeResourceRequirements.RequiredHatch(HatchKind.ENERGY_OUTPUT, "public_energy_out"));
        helper.assertTrue(
                compilation.providerHatches().get(id("roles")).equals(expected),
                "Accepted provider bindings lost a resource role, energy direction or exact selector");
        var candidate = catalog.recipes().candidate(id("fluid")).orElseThrow();
        var narrowed = catalog.ticketForRecipe(ticket, candidate, null);
        helper.assertTrue(
                !narrowed.hatches().isEmpty() && narrowed.hatches().stream()
                        .allMatch(hatch -> hatch.kind() == HatchKind.FLUID_INPUT && hatch.selector().isEmpty()),
                "Provider-only fluid input was dropped or unrelated native roles survived candidate narrowing");
        var missing = catalog
                .ticketForRecipe(ticket, catalog.recipes().candidate(id("missing_energy")).orElseThrow(), null);
        helper.assertTrue(missing.hatches().isEmpty(), "A provider selector matched an unmarked energy input");
        helper.assertTrue(catalog.supportsLockedRestart(), "A typed immutable provider disabled all locked restarts");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void publicCrossResourceOrIsRecheckedOnLockedRestart(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, true);
        var factory = (FactoryControllerBlockEntity) ticket.owner();
        var recipe = ResourceLocation.parse(id("restart_or"));
        String thread = "main";
        factory.threadConfiguration().replaceThreads(
                List.of(
                        new FactoryThreadState(
                                thread,
                                MACHINE,
                                recipe,
                                true,
                                0,
                                2,
                                0,
                                FactoryThreadState.State.IDLE,
                                FactoryThreadState.Reason.NONE,
                                0,
                                new UpgradeSnapshot(0, 2, 1, 1, 1, 1, 1, 1))));
        var inputImage = ticket.hatches().stream().filter(hatch -> hatch.kind() == HatchKind.ITEM_INPUT).findFirst()
                .orElseThrow();
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(inputImage.position());
        helper.assertTrue(
                input.resources().inventory().getSlots() >= 2,
                "The native and provider input fixture requires two slots");
        input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 2));
        input.resources().inventory().setStackInSlot(1, new ItemStack(Items.BRICK));
        var catalog = MachineRecipeService.catalogFor(factory).orElseThrow();
        RecipeSearch.LockedRestart hint;
        try (var cold = RecipeSearch.beginFactory(factory, thread, catalog, Set.of(recipe.toString())).orElseThrow()) {
            helper.assertTrue(
                    resumeSearch(helper, cold).plan().isPresent(),
                    "Cold provider OR did not observe the item branch");
            hint = cold.lockedRestart(recipe.toString(), factory.threadConfiguration().revision());
            helper.assertTrue(hint != null, "Typed provider OR did not retain its locked candidate hint");
        }
        try (var hot = RecipeSearch.beginFactory(factory, thread, catalog, Set.of(recipe.toString()), hint).orElseThrow()) {
            helper.assertTrue(
                    resumeSearch(helper, hot).plan().isPresent(),
                    "Locked item capture omitted a provider-only matcher that is still present");
        }
        input.resources().inventory().setStackInSlot(1, ItemStack.EMPTY);
        try (var hot = RecipeSearch.beginFactory(factory, thread, catalog, Set.of(recipe.toString()), hint).orElseThrow()) {
            var result = resumeSearch(helper, hot);
            helper.assertTrue(
                    result.status() == RecipePlanner.Status.NO_MATCH && result.plan().isEmpty(),
                    "Locked restart bypassed the original cross-resource OR when both branches were absent");
        }
        helper.assertTrue(
                factory.run(thread).isEmpty() && input.resources().inventory().getStackInSlot(0).is(Items.DIRT) && input.resources().inventory().getStackInSlot(0).getCount() == 2 && input.resources().inventory().getStackInSlot(1).isEmpty(),
                "Read-only provider rechecks installed a paid run or changed input stock");
        helper.succeed();
    }

    private static RecipeSearch.Result resumeSearch(GameTestHelper helper, RecipeSearch search) {
        var result = search.advance(0);
        for (int visit = 0; result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visit < 4096; visit++) {
            result = search.advance(1);
            helper.assertTrue(result.workUsed() <= 1, "Locked provider proof exceeded the original owner work slice");
        }
        helper.assertTrue(
                result.status() != RecipePlanner.Status.BUDGET_EXHAUSTED,
                "Locked provider proof failed to resume within the fixture work ceiling");
        return result;
    }

    @GameTest(template = "empty16")
    public static void publicOnlyResourcesActivatePhysicalQueriesAndLockedCapture(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var catalog = catalog(List.of("fluid", "chemical", "energy", "missing_energy"));
        var resources = new RecipeSearchResources(catalog);
        var group = resources.new GroupItems(ticket);
        while (!group.complete()) {
            helper.assertTrue(group.advance(1) <= 1, "Port bootstrap exceeded its shared work slice");
        }
        var items = group.snapshot().inputs();
        var fluid = catalog.captureForRecipe(id("fluid"), ticket, resources);
        var chemical = catalog.captureForRecipe(id("chemical"), ticket, resources);
        var energy = catalog.captureForRecipe(id("energy"), ticket, resources);
        var missingEnergy = catalog.captureForRecipe(id("missing_energy"), ticket, resources);
        helper.assertTrue(
                fluid.size() == 1 && chemical.size() == 1 && energy.size() == 1,
                "Public-only resource conditions were omitted from locked physical capture");
        assertSelected(helper, catalog, items, fluid, "fluid", false);
        assertSelected(helper, catalog, items, chemical, "chemical", false);
        assertSelected(helper, catalog, items, energy, "energy", true);
        assertSelected(helper, catalog, items, missingEnergy, "missing_energy", false);

        var hatch = ticket.hatches().stream().filter(candidate -> candidate.kind() == HatchKind.FLUID_INPUT).findFirst().orElseThrow();
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(hatch.position());
        setFluid(input.resources(), new FluidStack(Fluids.WATER, 1));
        var fresh = RecipeExecutionTicket.capture(ticket.owner()).orElseThrow();
        var refreshed = new RecipeSearchResources(catalog);
        assertSelected(helper, catalog, Map.of(), catalog.captureForRecipe(id("fluid"), fresh, refreshed), "fluid", true);
        helper.assertTrue(
                input.resources().fluidTank().getFluidAmount() == 1,
                "Necessary-condition capture consumed fluid or granted payment authority");

        var unbootstrappedEnergy = catalog.captureForRecipe(id("missing_energy"), fresh, refreshed);
        assertSelected(helper, catalog, Map.of(), unbootstrappedEnergy, "missing_energy", true);
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void oneWorkCatalogQueryMatchesNaiveFullBooleanProofAcrossResources(GameTestHelper helper) {
        var catalog = catalog(
                List.of(
                        "all",
                        "cross_or",
                        "split",
                        "item_fluid",
                        "item",
                        "fluid",
                        "chemical",
                        "energy",
                        "neutral",
                        "independent"));
        var recipes = catalog.recipes();
        var ids = recipes.candidates().stream().map(RecipeCandidate::id).toList();
        var fluids = FluidRecipeIndex
                .withBoundClauses(ids, ignored -> List.of(), ignored -> RecipeSelectors.NONE, catalog::fluidSearchBindings);
        var chemicals = ChemicalRecipeIndex.withBoundClauses(ids, Map.of(), catalog::chemicalSearchBindings);
        var energy = EnergyRecipeIndex.withBoundClauses(ids, catalog::energySearchBindings);
        for (int mask = 0; mask < 16; mask++) {
            var itemValues = (mask & 1) == 0 ? Map.<ItemResourceKey, Long>of() : Map
                    .of(ItemResourceKey.ofMatcher(ITEM, ""), 1L);
            var queries = List.<ResourceInputQuery>of(
                    // The catalog supplies the same public Item proof through candidateQuery.
                    new RequiredInputQuery<>(
                            fluids.inputs(),
                            (mask & 2) == 0 ? Set.<FluidRecipeIndex.Key>of() : Set.of(new FluidRecipeIndex.Key(Fluids.WATER, "")))
                            .withLeafKeys(RecipeConditionLeafKeys.fluids(catalog.conditionLeaves(ResourceType.FLUID))),
                    new RequiredInputQuery<>(
                            chemicals.inputs(),
                            (mask & 4) == 0 ? Set.<ChemicalResourceKey>of() : Set.of(new ChemicalResourceKey(HYDROGEN, "")))
                            .withLeafKeys(RecipeConditionLeafKeys.chemicals(catalog.conditionLeaves(ResourceType.CHEMICAL))),
                    new RequiredInputQuery<>(
                            energy.inputs(),
                            (mask & 8) == 0 ? Set.<RecipeSearchBinding.EnergyPort>of() : Set
                                    .of(new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, "")))
                            .withLeafKeys(RecipeConditionLeafKeys.energy(catalog.conditionLeaves(ResourceType.ENERGY))));
            for (int mode = 0; mode < 3; mode++) {
                Set<String> allowed = mode == 1 ? Set.of(id("all"), id("fluid"), id("neutral"), id("split")) : null;
                var rejected = new BitSet();
                if (mode == 2) {
                    rejected.set(1);
                    rejected.set(4);
                }
                int rankLimit = mode == 2 ? recipes.size() - 2 : recipes.size();
                var captured = queries.stream().map(RecipePublicConditionQueryGameTests::capture).toList();
                var query = catalog.candidateQuery(itemValues, captured, catalog.candidateFilter(allowed), rankLimit, rejected);
                helper.assertTrue(query.advance(0) == 0 && !query.complete(), "Zero work completed a nonempty catalog query");
                finish(helper, query);
                var expected = new ArrayList<String>();
                for (int rank = 0; rank < rankLimit; rank++) {
                    var recipe = recipes.candidates().get(rank);
                    if ((allowed == null || allowed.contains(recipe.id())) && !rejected.get(rank) && reference(recipe.id(), mask)) {
                        expected.add(recipe.id());
                    }
                }
                var actual = query.candidates().stream().map(RecipeCandidate::id).toList();
                helper.assertTrue(
                        actual.equals(expected),
                        "Catalog query disagreed with naive full Boolean proof at snapshot " + mask + ", mode " + mode + ": expected=" + expected + ", actual=" + actual);
            }
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void physicalCaptureObservesItemLeavesInsideCrossResourceOr(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var catalog = catalog(List.of("item_fluid", "cross_or", "split", "independent"));
        assertPhysical(helper, catalog, ticket, "item_fluid", false);
        assertPhysical(helper, catalog, ticket, "cross_or", false);
        var hatch = ticket.hatches().stream().filter(value -> value.kind() == HatchKind.ITEM_INPUT).findFirst().orElseThrow();
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(hatch.position());
        input.resources().inventory().setStackInSlot(0, new ItemStack(Items.BRICK));
        var fresh = RecipeExecutionTicket.capture(ticket.owner()).orElseThrow();
        assertPhysical(helper, catalog, fresh, "item_fluid", true);
        assertPhysical(helper, catalog, fresh, "cross_or", false);
        assertPhysical(helper, catalog, fresh, "split", true);
        assertPhysical(helper, catalog, fresh, "independent", true);
        var fluidHatch = fresh.hatches().stream().filter(value -> value.kind() == HatchKind.FLUID_INPUT).findFirst()
                .orElseThrow();
        var fluidInput = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(fluidHatch.position());
        setFluid(fluidInput.resources(), new FluidStack(Fluids.WATER, 1));
        var finalTicket = RecipeExecutionTicket.capture(ticket.owner()).orElseThrow();
        assertPhysical(helper, catalog, finalTicket, "cross_or", true);
        helper.assertTrue(
                input.resources().inventory().getStackInSlot(0).getCount() == 1 && fluidInput.resources().fluidTank().getFluidAmount() == 1,
                "Cross-resource necessary conditions acquired or consumed actual stock");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void uncapturedResourceInAnOrKeepsCandidateWithoutAnExtraHatchScan(GameTestHelper helper) {
        var catalog = catalog(List.of("cross_or", "split", "item"));
        assertSelected(helper, catalog, Map.of(), List.of(), "cross_or", true);
        assertSelected(helper, catalog, Map.of(), List.of(), "split", true);
        assertSelected(helper, catalog, Map.of(), List.of(), "item", false);
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void partialCapturedProofMatchesEveryPossibleCompletionOfUnknownResources(GameTestHelper helper) {
        var catalog = catalog(List.of("cross_or", "split", "independent"));
        var ids = catalog.recipes().candidates().stream().map(RecipeCandidate::id).toList();
        var fluids = FluidRecipeIndex
                .withBoundClauses(ids, ignored -> List.of(), ignored -> RecipeSelectors.NONE, catalog::fluidSearchBindings);
        var chemicals = ChemicalRecipeIndex.withBoundClauses(ids, Map.of(), catalog::chemicalSearchBindings);
        var energy = EnergyRecipeIndex.withBoundClauses(ids, catalog::energySearchBindings);
        for (int known = 1; known < 16; known += 2) {
            for (int values = 0; values < 16; values++) {
                if ((values & ~known) != 0) {
                    continue;
                }
                var captures = new ArrayList<RecipeSearchResource.Captured>();
                if ((known & 2) != 0) {
                    captures.add(
                            capture(
                                    new RequiredInputQuery<>(
                                            fluids.inputs(),
                                            (values & 2) == 0 ? Set.<FluidRecipeIndex.Key>of() : Set
                                                    .of(new FluidRecipeIndex.Key(Fluids.WATER, "")))
                                            .withLeafKeys(RecipeConditionLeafKeys.fluids(catalog.conditionLeaves(ResourceType.FLUID)))));
                }
                if ((known & 4) != 0) {
                    captures.add(
                            capture(
                                    new RequiredInputQuery<>(
                                            chemicals.inputs(),
                                            (values & 4) == 0 ? Set.<ChemicalResourceKey>of() : Set.of(new ChemicalResourceKey(HYDROGEN, "")))
                                            .withLeafKeys(
                                                    RecipeConditionLeafKeys.chemicals(catalog.conditionLeaves(ResourceType.CHEMICAL)))));
                }
                if ((known & 8) != 0) {
                    captures.add(
                            capture(
                                    new RequiredInputQuery<>(
                                            energy.inputs(),
                                            (values & 8) == 0 ? Set.<RecipeSearchBinding.EnergyPort>of() : Set
                                                    .of(new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, "")))
                                            .withLeafKeys(RecipeConditionLeafKeys.energy(catalog.conditionLeaves(ResourceType.ENERGY)))));
                }
                var itemValues = (values & 1) == 0 ? Map.<ItemResourceKey, Long>of() : Map
                        .of(ItemResourceKey.ofMatcher(ITEM, ""), 1L);
                var query = catalog.candidateQuery(itemValues, captures, catalog.candidateFilter(null), ids.size(), null);
                helper.assertTrue(
                        query.advance(0) == 0 && !query.complete(),
                        "Zero work must retain the partial proof as pending");
                boolean pendingReadRejected = false;
                try {
                    query.candidates();
                } catch (IllegalStateException expected) {
                    pendingReadRejected = true;
                }
                helper.assertTrue(pendingReadRejected, "A pending partial proof exposed candidates");
                finish(helper, query);
                var expected = new ArrayList<String>();
                for (var id : ids) {
                    for (int completion = 0; completion < 16; completion++) {
                        if ((completion & known) == values && reference(id, completion)) {
                            expected.add(id);
                            break;
                        }
                    }
                }
                helper.assertTrue(
                        query.candidates().stream().map(RecipeCandidate::id).toList().equals(expected),
                        "Partial evidence rejected a possible completion or retained a disproven branch: known=" + known + ", values=" + values);
            }
        }
        helper.succeed();
    }

    private static void assertPhysical(GameTestHelper helper, RecipeCatalog catalog, RecipeExecutionTicket ticket, String path, boolean expected) {
        var resources = new RecipeSearchResources(catalog);
        var group = resources.new GroupItems(ticket);
        while (!group.complete()) {
            helper.assertTrue(group.advance(1) <= 1, "Cross-resource item capture exceeded its owner work slice");
        }
        assertSelected(
                helper,
                catalog,
                group.snapshot().inputs(),
                catalog.captureForRecipe(id(path), ticket, resources),
                path,
                expected);
    }

    private static RecipeSearchResource.Captured capture(ResourceInputQuery query) {
        return new RecipeSearchResource.Captured() {

            @Override
            public ResourceInputQuery inputs() {
                return query;
            }

            @Override
            public RecipeResourcePlanning outputs(String recipeId, MachineRecipe definition) {
                throw new AssertionError("Candidate screening must not prepare an output or acquire payment authority");
            }
        };
    }

    private static void assertSelected(GameTestHelper helper, RecipeCatalog catalog, Map<ItemResourceKey, Long> items, List<RecipeSearchResource.Captured> resources, String path, boolean expected) {
        var query = catalog
                .candidateQuery(items, resources, catalog.candidateFilter(Set.of(id(path))), catalog.recipes().size(), null);
        finish(helper, query);
        helper.assertTrue(
                !query.candidates().isEmpty() == expected,
                "Public-only " + path + " condition did not use its physical captured query");
    }

    private static void finish(GameTestHelper helper, RecipeCatalog.CandidateQuery query) {
        for (int visit = 0; !query.complete() && visit < 4096; visit++) {
            helper.assertTrue(query.advance(1) <= 1, "Catalog candidate query exceeded one owner work unit");
        }
        helper.assertTrue(query.complete(), "Catalog candidate query failed to resume its detached cursor");
    }

    private static RecipeCatalog catalog(List<String> paths) {
        var candidates = new ArrayList<RecipeCandidate<ItemResourceKey>>();
        for (int row = 0; row < paths.size(); row++) {
            candidates.add(new RecipeCandidate<>(id(paths.get(row)), row % 3, List.of(), List.of()));
        }
        return new RecipeCatalog(MACHINE, candidates);
    }

    private static String id(String path) {
        return RECIPE_NAMESPACE + ":" + path;
    }

    private static RecipeSearchCondition conditions(String path, boolean secondary) {
        if (secondary) {
            return path.equals("independent") ? RecipeSearchCondition.any(List.of(C, E)) : null;
        }
        return switch (path) {
            case "all" -> RecipeSearchCondition.all(List.of(A, F, C, E));
            case "cross_or" -> RecipeSearchCondition
                    .any(List.of(RecipeSearchCondition.all(List.of(A, F)), RecipeSearchCondition.all(List.of(C, E))));
            case "split" -> RecipeSearchCondition
                    .all(List.of(RecipeSearchCondition.any(List.of(A, C)), RecipeSearchCondition.any(List.of(F, E))));
            case "item_fluid", "independent", "restart_or" -> RecipeSearchCondition.any(List.of(A, F));
            case "roles" -> RecipeSearchCondition.all(
                    List.of(
                            new RecipeSearchCondition.Item(new RecipeSearchBinding.ItemGroup("public_item", ITEM)),
                            new RecipeSearchCondition.Fluid(
                                    new RecipeSearchBinding.FluidGroup(
                                            "public_fluid",
                                            List.of(ResourceLocation.parse("minecraft:water")))),
                            new RecipeSearchCondition.Chemical(
                                    new RecipeSearchBinding.ChemicalGroup("public_chemical", List.of(HYDROGEN))),
                            new RecipeSearchCondition.EnergyPort(
                                    new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, "public_energy_in")),
                            new RecipeSearchCondition.EnergyPort(
                                    new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.OUTPUT, "public_energy_out"))));
            case "item" -> A;
            case "fluid" -> F;
            case "chemical" -> C;
            case "energy" -> E;
            case "missing_energy" -> new RecipeSearchCondition.EnergyPort(
                    new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, "public_missing"));
            case "neutral" -> RecipeSearchCondition.all(List.of());
            default -> null;
        };
    }

    private static boolean reference(String recipeId, int mask) {
        String path = ResourceLocation.parse(recipeId).getPath();
        for (boolean secondary : List.of(false, true)) {
            var condition = conditions(path, secondary);
            if (condition != null && !evaluate(condition, mask)) {
                return false;
            }
        }
        return true;
    }

    private static boolean evaluate(RecipeSearchCondition condition, int mask) {
        return switch (condition) {
            case RecipeSearchCondition.All all -> all.conditions().stream().allMatch(child -> evaluate(child, mask));
            case RecipeSearchCondition.Any any -> any.conditions().stream().anyMatch(child -> evaluate(child, mask));
            case RecipeSearchCondition.Item ignored -> (mask & 1) != 0;
            case RecipeSearchCondition.Fluid ignored -> (mask & 2) != 0;
            case RecipeSearchCondition.Chemical ignored -> (mask & 4) != 0;
            case RecipeSearchCondition.EnergyPort ignored -> (mask & 8) != 0;
            case RecipeSearchCondition.Unsupported ignored -> true;
        };
    }
}
