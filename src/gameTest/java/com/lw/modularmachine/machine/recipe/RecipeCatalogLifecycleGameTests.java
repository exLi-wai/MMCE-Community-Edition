package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.controller.ControllerScriptDataApi;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.recipe.execution.AtomicRecipeStarter;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.BeforeBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * Isolated server tests for catalog scheduling, actual payment and
 * script-dependent admission.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_catalog_lifecycle")
@PrefixGameTestTemplate(false)
public final class RecipeCatalogLifecycleGameTests {

    private static final String THREAD = "active";
    private static final String SINGLE_VISIT_BATCH = "catalog_single_visit";
    private static final int DURATION = 20;
    private static final ResourceLocation RULE = ResourceLocation.parse("mmcece:catalog_duration");
    private static Integer savedBudget;

    private RecipeCatalogLifecycleGameTests() {}

    private static ResourceLocation machine(int count) {
        return ResourceLocation.parse("mmcece:test_catalog_" + count);
    }

    private static ResourceLocation recipe(int count, int index) {
        return ResourceLocation.parse("mmcece:test_catalog_" + count + "/recipe_" + index);
    }

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (!List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(","))
                .contains("mmcece_catalog_lifecycle")) {
            return;
        }
        for (int count : List.of(8, 9, 64)) {
            for (int index = 0; index < count; index++) {
                var input = index == 0 ? Items.IRON_INGOT : Items.GOLD_INGOT;
                event.add(
                        MachineRecipeBuilder.create(recipe(count, index), machine(count), DURATION).parallelized(false)
                                .itemInput(new ItemStack(input), 1L).itemOutput(new ItemStack(Items.DIAMOND), 1L));
            }
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void displayChangesWithEightRecipes(GameTestHelper helper) {
        start(helper, 8, 0);
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void displayChangesWithNineRecipes(GameTestHelper helper) {
        start(helper, 9, 0);
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void displayChangesWithSixtyFourRecipes(GameTestHelper helper) {
        start(helper, 64, 0);
    }

    @GameTest(template = "empty16", timeoutTicks = 300)
    public static void factoryDisplayChangesDuringCompilation(GameTestHelper helper) {
        start(helper, 9, 1);
    }

    @GameTest(template = "empty16", timeoutTicks = 1800)
    public static void factoryReturnsAfterTwoHundredTicks(GameTestHelper helper) {
        start(helper, 9, 800);
    }

    @GameTest(template = "empty16", timeoutTicks = 1800)
    public static void factoryReturnsAfterMoreThanTwoHundredTicks(GameTestHelper helper) {
        start(helper, 9, 804);
    }

    @GameTest(template = "empty16", timeoutTicks = 2800)
    public static void factoryKeepsProgressAcrossEightRounds(GameTestHelper helper) {
        start(helper, 64, 640);
    }

    @BeforeBatch(batch = SINGLE_VISIT_BATCH)
    public static void oneVisitPerTick(ServerLevel level) {
        savedBudget = MachineConfig.FACTORY_THREADS_PER_TICK.get();
        MachineConfig.FACTORY_THREADS_PER_TICK.set(1);
    }

    @AfterBatch(batch = SINGLE_VISIT_BATCH)
    public static void restoreVisitBudget(ServerLevel level) {
        if (savedBudget != null) {
            MachineConfig.FACTORY_THREADS_PER_TICK.set(savedBudget);
            savedBudget = null;
        }
    }

    @GameTest(template = "empty16", batch = SINGLE_VISIT_BATCH, timeoutTicks = 1800)
    public static void oneVisitAtIdleBoundary(GameTestHelper helper) {
        start(helper, 9, 200);
    }

    @GameTest(template = "empty16", batch = SINGLE_VISIT_BATCH, timeoutTicks = 1800)
    public static void oneVisitPastIdleBoundary(GameTestHelper helper) {
        start(helper, 9, 201);
    }

    private static BlockPos place(GameTestHelper helper, ResourceLocation machine, int threads) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                pos.offset(-1, 0, 1),
                MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                pos.offset(1, 0, 1),
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        if (threads == 0) {
            level.setBlockAndUpdate(pos, MachineRegistries.CONTROLLER.get().defaultBlockState());
            ((MachineControllerBlockEntity) level.getBlockEntity(pos)).bindMachine(machine);
        } else {
            helper.assertValueEqual(
                    MachineConfig.FACTORY_THREADS_PER_TICK.get(),
                    savedBudget == null ? 4 : 1,
                    "Visits per tick");
            level.setBlockAndUpdate(pos, MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState());
            var factory = (FactoryControllerBlockEntity) level.getBlockEntity(pos);
            factory.bindMachine(machine);
            var rows = IntStream.range(0, threads)
                    .mapToObj(
                            i -> new FactoryThreadPreset.Thread(i == 0 ? THREAD : "idle_" + i, null, i == 0, i == 0 ? 1 : 0, 1)
                                    .instantiate(machine))
                    .toList();
            factory.threadConfiguration().replaceThreads(rows);
            helper.assertValueEqual(factory.scheduler().roundOrder().getFirst(), THREAD, "First thread");
        }
        return pos;
    }

    private static MachineHatchBlockEntity input(GameTestHelper helper, BlockPos pos) {
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(pos.offset(-1, 0, 1));
    }

    private static void write(GameTestHelper helper, BlockPos pos, int value, Map<ResourceLocation, RecipeModifier> rules) {
        var level = helper.getLevel();
        var state = ControllerScriptDataApi.inspect(level, pos).orElseThrow();
        var result = ControllerScriptDataApi
                .replace(level, pos, state.stateId(), state.revision(), "{\"counter\":" + value + "}", rules);
        helper.assertValueEqual(result, ControllerScriptDataApi.Result.APPLIED, "Script data changed");
    }

    private static void start(GameTestHelper helper, int count, int threads) {
        var pos = place(helper, machine(count), threads);
        int visitBudget = MachineConfig.FACTORY_THREADS_PER_TICK.get();
        // Distinct duration rules keep the ordinary, short and long round controls on
        // independent keys.
        var duration = new RecipeModifier(
                RecipeModifier.Target.DURATION,
                RecipeModifier.Io.INPUT,
                RecipeModifier.Operation.ADD,
                threads + 1,
                false);
        var rules = Map.of(RULE, duration);
        write(helper, pos, 0, rules);
        input(helper, pos).resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT));
        var level = helper.getLevel();
        long initial = level.getGameTime();
        helper.runAfterDelay(1, new Runnable() {

            private int writes = 1;
            private int cursor;
            private final List<Long> visits = new ArrayList<>();

            @Override
            public void run() {
                var owner = level.getBlockEntity(pos);
                var factory = owner instanceof FactoryControllerBlockEntity host ? host : null;
                long elapsed = level.getGameTime() - initial;
                if (threads <= 1) {
                    helper.assertValueEqual(elapsed, (long) writes, "One display change per tick");
                    write(helper, pos, writes++, rules);
                } else {
                    int next = factory.scheduler().cursor();
                    if (next > 0 && (cursor == 0 || next < cursor)) {
                        visits.add(elapsed);
                    }
                    cursor = next;
                }
                var paid = factory == null ? ((MachineControllerBlockEntity) owner).runningRecipe() : factory.run(THREAD);
                if (paid.isEmpty()) {
                    // GameTestInfo removes the current Runnable by identity after it returns.
                    helper.runAfterDelay(1, this::run);
                    return;
                }
                var run = paid.orElseThrow();
                helper.assertValueEqual(run.recipeId(), recipe(count, 0), "Paid iron recipe");
                helper.assertValueEqual(run.duration(), DURATION + threads + 1, "Frozen modified duration");
                helper.assertTrue(input(helper, pos).resources().inventory().getStackInSlot(0).isEmpty(), "Iron was paid");
                if (threads > 1) {
                    helper.assertTrue(visits.size() >= (count + 7) / 8, "Premature start at visits " + visits);
                    helper.assertTrue(
                            visits.get(1) - visits.getFirst() >= threads / visitBudget,
                            "Short scheduler round " + visits);
                }
                // A lookup before payment could advance the compiler and conceal a starvation
                // bug.
                RecipeCatalog catalog;
                if (factory == null) {
                    catalog = MachineRecipeService.catalogFor((MachineControllerBlockEntity) owner).orElseThrow();
                } else {
                    var base = MachineRecipeService.catalogFor(factory).orElseThrow();
                    catalog = MachineRecipeService.catalogForFactory(factory, THREAD, base).orElseThrow();
                }
                helper.assertValueEqual(catalog.recipes().size(), count, "Effective recipe count");
                helper.assertTrue(catalog.isCurrent() && catalog.root() != catalog, "Live modified catalog");
                ModularMachine.LOGGER.info(
                        "Catalog start recipes={} threads={} visitBudget={} visits={} elapsed={} writes={} paid={} duration={}",
                        count,
                        threads,
                        factory == null ? 0 : visitBudget,
                        visits,
                        elapsed,
                        writes,
                        run.recipeId(),
                        run.duration());
                helper.succeed();
            }
        });
    }

    @GameTest(template = "empty16", batch = "catalog_factory_checks", timeoutTicks = 300)
    public static void factoryChecksRespectMultipleAllowedRecipes(GameTestHelper helper) {
        var pos = place(helper, machine(8), 1);
        var factory = (FactoryControllerBlockEntity) helper.getLevel().getBlockEntity(pos);
        helper.startSequence().thenWaitUntil(() -> {
            helper
                    .assertTrue(factory.canCommitStructure() && factory.upgradeRestrictionsCurrent(), "Waiting for the factory");
            helper.assertTrue(
                    MachineRecipeService.catalogFor(factory)
                            .flatMap(base -> MachineRecipeService.catalogForFactory(factory, THREAD, base)).isPresent(),
                    "Waiting for the thread catalog");
        }).thenExecute(() -> {
            var base = MachineRecipeService.catalogFor(factory).orElseThrow();
            var iron = recipe(8, 0).toString();
            var gold = recipe(8, 1).toString();
            var pre = recipe(8, 2).toString();
            var post = recipe(8, 3).toString();
            input(helper, pos).resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT));
            RecipePreparationHandlers.install(
                    List.of(
                            factoryCheck(0, RecipePreparationEvents.Type.PRE_TICK),
                            factoryCheck(2, RecipePreparationEvents.Type.PRE_CHECK),
                            factoryCheck(3, RecipePreparationEvents.Type.POST_CHECK)));
            try (var pure = RecipeSearch.beginFactory(factory, THREAD, base, Set.of(iron, gold)).orElseThrow();
                    var withPre = RecipeSearch.beginFactory(factory, THREAD, base, Set.of(iron, pre)).orElseThrow();
                    var withPost = RecipeSearch.beginFactory(factory, THREAD, base, Set.of(iron, post)).orElseThrow()) {
                helper.assertTrue(pure.advance(1).plan().isEmpty(), "Search must span more than one slice");
                write(helper, pos, 1, Map.of());
                helper.assertTrue(pure.dependenciesCurrent(), "Unrelated start checks or PRE_TICK invalidated the search");
                helper.assertTrue(!withPre.dependenciesCurrent(), "Allowed PRE_CHECK must observe changed data");
                helper.assertTrue(!withPost.dependenciesCurrent(), "Allowed POST_CHECK must observe changed data");
                helper.assertValueEqual(pure.advance(65536).plan().orElseThrow().recipe().id(), iron, "Resumed iron plan");
            } finally {
                RecipePreparationHandlers.install(List.of());
            }
        }).thenSucceed();
    }

    private static RecipePreparationHandlers.Handler factoryCheck(int index, RecipePreparationEvents.Type type) {
        return new RecipePreparationHandlers.Handler(
                ResourceLocation.parse("mmcece:catalog_factory_check_" + index),
                machine(8),
                recipe(8, index),
                type,
                true,
                event -> event.getContext().scriptData().orElseThrow());
    }

    @GameTest(template = "empty16", batch = "catalog_pre_check", timeoutTicks = 300)
    public static void changedDataCannotReviveCheckedPlan(GameTestHelper helper) {
        var machine = ResourceLocation.parse("mmcece:test_factory_free_lifecycle");
        var recipe = ResourceLocation.parse("mmcece:mmcece/test_factory_free_lifecycle");
        var pos = place(helper, machine, 0);
        var controller = (MachineControllerBlockEntity) helper.getLevel().getBlockEntity(pos);
        helper.startSequence().thenWaitUntil(() -> {
            helper.assertTrue(controller.canCommitProduction(), "Waiting for the test structure");
        }).thenExecute(() -> {
            var revisions = new ArrayList<Long>();
            var check = new RecipePreparationHandlers.Handler(
                    ResourceLocation.parse("mmcece:catalog_counter"),
                    machine,
                    recipe,
                    RecipePreparationEvents.Type.PRE_CHECK,
                    false,
                    event -> {
                        var data = event.getContext().scriptData().orElseThrow();
                        revisions.add(data.revision());
                        if (!data.customData().equals("{\"counter\":1}")) {
                            event.setFailed("Counter must be one");
                        }
                    });
            var inventory = input(helper, pos).resources().inventory();
            inventory.setStackInSlot(0, new ItemStack(Items.IRON_INGOT));
            // The isolated namespace has no other preparation handlers. Keep the callback
            // out of the round tests.
            RecipePreparationHandlers.install(List.of(check));
            try {
                write(helper, pos, 1, Map.of());
                try (var first = RecipeSearch.begin(controller).orElseThrow()) {
                    var stale = first.advance(65536).plan().orElseThrow();
                    write(helper, pos, 2, Map.of());
                    try (var rejected = RecipeSearch.begin(controller).orElseThrow()) {
                        helper.assertTrue(rejected.advance(65536).plan().isEmpty(), "PRE_CHECK must reject counter two");
                    }
                    write(helper, pos, 1, Map.of());
                    helper.assertValueEqual(stale.start(65536), AtomicRecipeStarter.Result.STALE, "A-B-A rejected old plan");
                    helper.assertTrue(
                            inventory.getStackInSlot(0).getCount() == 1 && controller.runningRecipe().isEmpty(),
                            "Stale plan paid or installed a run");
                }
                try (var fresh = RecipeSearch.begin(controller).orElseThrow()) {
                    var plan = fresh.advance(65536).plan().orElseThrow();
                    helper.assertValueEqual(plan.start(65536), AtomicRecipeStarter.Result.STARTED, "Fresh plan starts");
                }
                helper.assertValueEqual(revisions, List.of(1L, 2L, 3L), "Checks read the current revision");
                helper.assertTrue(
                        inventory.getStackInSlot(0).isEmpty() && controller.runningRecipe().orElseThrow().recipeId().equals(recipe),
                        "Fresh plan paid exactly once");
                ModularMachine.LOGGER.info("Catalog PRE_CHECK revisions={} stale=STALE fresh=STARTED", revisions);
            } finally {
                RecipePreparationHandlers.install(List.of());
            }
        }).thenSucceed();
    }
}
