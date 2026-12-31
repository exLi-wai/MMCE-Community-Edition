package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.BeforeBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Startup sampling yields before the same original resource/run transaction.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_startup_fluid_budgeted")
@PrefixGameTestTemplate(false)
public final class StartupFluidBudgetGameTests {

    private static final String NAMESPACE = "mmcece_startup_fluid_budgeted";
    private static final String BATCH = "startup_fluid_callers";
    private static final String THREAD = "startup_fluid";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_startup_fluid_budgeted");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:startup_fluid_budgeted");
    private static final ResourceLocation MODIFIER = ResourceLocation.parse("mmcece_test:startup_fluid_callback_once");
    private static final ResourceLocation WEIGHTED_MODIFIER = ResourceLocation
            .parse("mmcece_test:startup_weighted_callback_once");
    private static final int ROWS = 65;
    private static final int WORK = 64;
    private static final long SEED = 918273;
    private static final int SENTINEL = 1100;
    private static final int[][] OFFSETS = { { -1, 0, 1 }, { 1, 0, 1 }, { 0, 1, 1 }, { 1, 1, 1 }, { -1, 1, 1 } };
    private static Integer savedOrdinaryWork;
    private static Integer savedFactoryWork;

    private StartupFluidBudgetGameTests() {}

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(",")).contains(NAMESPACE)) {
            event.add(RECIPE, RecipeTestDefinitions.decode(declaration(false), event.registries()));
        }
    }

    @BeforeBatch(batch = BATCH)
    public static void boundOriginalCallerWork(ServerLevel level) {
        savedOrdinaryWork = MachineConfig.RECIPE_OUTPUT_WORK.get();
        savedFactoryWork = MachineConfig.FACTORY_SEARCH_WORK.get();
        MachineConfig.RECIPE_OUTPUT_WORK.set(WORK);
        MachineConfig.FACTORY_SEARCH_WORK.set(WORK);
    }

    @AfterBatch(batch = BATCH)
    public static void restoreOriginalCallerWork(ServerLevel level) {
        if (savedOrdinaryWork != null) {
            MachineConfig.RECIPE_OUTPUT_WORK.set(savedOrdinaryWork);
            savedOrdinaryWork = null;
        }
        if (savedFactoryWork != null) {
            MachineConfig.FACTORY_SEARCH_WORK.set(savedFactoryWork);
            savedFactoryWork = null;
        }
    }

    @GameTest(template = "empty16", batch = "startup_fluid_draft", timeoutTicks = 100)
    public static void draft_keeps_one_callback_uuid_and_seed_while_each_draw_and_decode_yields(GameTestHelper helper) {
        checked(helper, () -> {
            var fixture = build(helper, false);
            var ticket = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
            var recipe = MachineRecipeCompiler
                    .compile(RecipeTestDefinitions.decode(declaration(true), helper.getLevel().registryAccess()));
            var callbacks = new AtomicInteger();
            RecipeItemCallbackService.registerModifier(MODIFIER, (context, item) -> {
                callbacks.incrementAndGet();
                return item.copy();
            });
            try {
                var context = RecipeItemPreparation.context(ticket, RECIPE, Optional.empty(), 8);
                var draft = FrozenRecipeFactory.beginPrepare(
                        RECIPE,
                        recipe,
                        ticket.definitionEpoch(),
                        helper.getLevel().registryAccess(),
                        ticket.allHatches(),
                        helper.getLevel().getGameTime(),
                        UpgradeSnapshot.identity(0),
                        InputGroup.SHARED,
                        8,
                        Map.of(),
                        context);
                UUID id = draft.runId();
                helper.assertTrue(
                        callbacks.get() == 0 && draft.randomSeed() == SEED,
                        "Startup construction invoked callbacks before receiving owner work");
                expectExecutionUnavailable(helper, draft);
                helper.assertTrue(
                        draft.advance(0) == 0 && !draft.complete() && callbacks.get() == 0,
                        "Zero work advanced startup preparation or invoked callbacks");
                expectIncomplete(helper, draft);
                int used = 0;
                while (!draft.complete() && used < 2048) {
                    helper.assertTrue(
                            draft.advance(1) == 1 && draft.runId().equals(id) && draft.randomSeed() == SEED && callbacks.get() <= 1,
                            "Startup continuation reopened work, callbacks, identity or random seed");
                    if (callbacks.get() == 0) {
                        expectExecutionUnavailable(helper, draft);
                    } else {
                        helper.assertTrue(
                                draft.run().runId().equals(id) && draft.run().randomSeed() == SEED,
                                "Prepared execution changed the single startup identity or random seed");
                    }
                    used++;
                    if (!draft.complete()) {
                        expectIncomplete(helper, draft);
                    }
                    assertResources(helper, fixture, 0, 0);
                }
                helper.assertTrue(
                        draft.complete() && used > ROWS * 8,
                        "Startup draw/decode continuation failed to finish or charged an entire run as one work");
                var prepared = draft.result();
                helper.assertTrue(
                        prepared.run().runId().equals(id) && prepared.fluidInputClaims().stream().mapToInt(row -> row.stack().getAmount()).sum() == sampled(8) && draft.advance(1) == 0 && callbacks.get() == 1,
                        "Completed startup claims differ from the original independent INPUT stream");
                draft.close();
                boolean refused = false;
                try {
                    draft.result();
                } catch (IllegalStateException expected) {
                    refused = true;
                }
                helper.assertTrue(
                        refused && prepared.run().runId().equals(id),
                        "Closing the detached draft exposed scratch or changed its already published value");
            } finally {
                RecipeItemCallbackService.removeModifier(MODIFIER);
            }
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", batch = "native_startup_epoch", timeoutTicks = 100)
    public static void native_startup_rejects_a_changed_callback_generation_before_execution(GameTestHelper helper) {
        checked(helper, () -> {
            var fixture = build(helper, false);
            var ticket = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
            var recipe = MachineRecipeCompiler
                    .compile(RecipeTestDefinitions.decode(declaration(true), helper.getLevel().registryAccess()));
            var callbacks = new AtomicInteger();
            RecipeItemCallbackService.registerModifier(MODIFIER, (context, item) -> {
                callbacks.incrementAndGet();
                return item.copy();
            });
            try {
                var context = RecipeItemPreparation.context(ticket, RECIPE, Optional.empty(), 8);
                try (var draft = FrozenRecipeFactory.beginPrepare(
                        RECIPE,
                        recipe,
                        ticket.definitionEpoch(),
                        helper.getLevel().registryAccess(),
                        ticket.allHatches(),
                        helper.getLevel().getGameTime(),
                        UpgradeSnapshot.identity(0),
                        InputGroup.SHARED,
                        8,
                        Map.of(),
                        context)) {
                    helper.assertTrue(
                            draft.advance(0) == 0 && !draft.complete() && callbacks.get() == 0,
                            "A zero-work native startup visit invoked callbacks or published an execution");
                    expectExecutionUnavailable(helper, draft);
                    helper.assertTrue(
                            draft.advance(1) == 1 && callbacks.get() == 0 && draft.callbacksCurrent(),
                            "Native definition setup invoked output callbacks before row preparation completed");
                    RecipeItemCallbackService.invalidateModifier(MODIFIER);
                    helper.assertTrue(
                            !draft.callbacksCurrent() && draft.advance(0) == 0,
                            "A zero-work visit revived an obsolete native callback generation");
                    boolean stale = false;
                    try {
                        draft.advance(1);
                    } catch (UpgradeRecipeCheckHandlers.StaleException expected) {
                        stale = true;
                    }
                    helper.assertTrue(
                            stale && callbacks.get() == 0 && !draft.complete(),
                            "Native startup invoked a stale callback or published a partially upgraded definition");
                    expectExecutionUnavailable(helper, draft);
                    expectIncomplete(helper, draft);
                    assertResources(helper, fixture, 0, 0);
                }
            } finally {
                RecipeItemCallbackService.removeModifier(MODIFIER);
            }
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void plan_publishes_only_complete_starts_and_rebinds_the_same_identity_on_a_later_tick(GameTestHelper helper) {
        checked(helper, () -> {
            var fixture = build(helper, false);
            helper.runAfterDelay(2, () -> checked(helper, () -> {
                settle(helper, fixture.owner());
                var ticket = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
                var recipe = MachineRecipeCompiler
                        .compile(RecipeTestDefinitions.decode(declaration(false), helper.getLevel().registryAccess()));
                var candidate = recipe.compile(RECIPE, helper.getLevel().registryAccess());
                var catalog = RecipeCatalog.fromDefinitions(
                        MACHINE,
                        List.of(candidate),
                        Map.of(RECIPE.toString(), recipe),
                        () -> true,
                        null,
                        List.of());
                var plan = RecipeStartPlan.prepared(ticket, catalog, candidate, List.of(), List.of(), SEED, null);
                var progress = plan.prepareStarts(recipe, ticket, UpgradeSnapshot.identity(0), 1, 8, null, 0);
                helper.assertTrue(
                        !progress.complete() && progress.starts().isEmpty() && progress.workUsed() == 0,
                        "Zero work exposed a partial frozen startup");
                int visits = 0;
                while (!progress.complete() && visits++ < 2048) {
                    progress = plan.prepareStarts(recipe, ticket, UpgradeSnapshot.identity(0), 1, 8, null, 1);
                    helper.assertTrue(
                            progress.workUsed() <= 1 && (progress.complete() || progress.starts().isEmpty()),
                            "One-work startup progress exposed partial batch values or reopened its allowance");
                    assertResources(helper, fixture, 0, 0);
                }
                helper.assertTrue(
                        progress.complete() && progress.starts().size() == 1 && visits > ROWS * 8,
                        "The plan did not retain its complete startup draft across sampling visits");
                var first = progress.starts().getFirst();
                long tick = helper.getLevel().getGameTime();
                helper.runAfterDelay(1, () -> checked(helper, () -> {
                    var fresh = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
                    var rebound = plan.prepareStarts(recipe, fresh, UpgradeSnapshot.identity(0), 1, 8, null, 0);
                    helper.assertTrue(
                            rebound.complete() && rebound.workUsed() == 0 && rebound.starts().getFirst().run().runId().equals(first.run().runId()) && rebound.starts().getFirst().run().randomSeed() == SEED && rebound.starts().getFirst().fluidInputClaims().equals(first.fluidInputClaims()) && rebound.starts().getFirst().run().save().getLong("last_progress_tick") > tick,
                            "Final commit-tick rebinding regenerated startup identity, claims or sampling");
                    assertResources(helper, fixture, 0, 0);
                    plan.close();
                    helper.succeed();
                }));
            }));
        });
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 260)
    public static void ordinary_caller_waits_then_pays_the_eight_instance_sample_once(GameTestHelper helper) {
        startCaller(helper, false, 1, 8, false);
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void physical_allocation_yields_per_work_and_rejects_a_fresh_component_replacement(GameTestHelper helper) {
        checked(helper, () -> {
            var fixture = build(helper, false);
            int full = ROWS * 8;
            setFluid(fixture.feed().resources(), new FluidStack(Fluids.WATER, full));
            var source = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
            var recipe = MachineRecipeCompiler
                    .compile(RecipeTestDefinitions.decode(declaration(false), helper.getLevel().registryAccess()));
            var start = FrozenRecipeFactory.prepare(
                    RECIPE,
                    recipe,
                    source.definitionEpoch(),
                    helper.getLevel().registryAccess(),
                    source.allHatches(),
                    helper.getLevel().getGameTime(),
                    UpgradeSnapshot.identity(0),
                    InputGroup.SHARED,
                    8,
                    Map.of(),
                    null);
            try (var planning = new StartupFluidAllocation.Planning(source, recipe, List.of(start), true)) {
                var progress = planning.advance(source, 0);
                helper.assertTrue(
                        progress.status() == StartupFluidAllocation.Status.PENDING && progress.workUsed() == 0 && progress.debits().isEmpty(),
                        "Zero-work physical allocation exposed a partial startup debit");
                int visits = 0;
                while (progress.status() == StartupFluidAllocation.Status.PENDING && visits++ < 2048) {
                    progress = planning.advance(source, 1);
                    helper.assertTrue(
                            progress.workUsed() == 1 && (progress.status() == StartupFluidAllocation.Status.READY || progress.debits().isEmpty()),
                            "Physical startup allocation reopened work or published incomplete deductions");
                    assertResources(helper, fixture, full, 0);
                }
                helper.assertTrue(
                        progress.status() == StartupFluidAllocation.Status.READY && visits > ROWS && progress.debits().stream().mapToInt(debit -> debit.amount().getAmount()).sum() == sampled(8) && progress.debits().stream().allMatch(debit -> debit.hatch().identity() == fixture.feed()),
                        "The completed physical reservation differs from the original sampled/exact selected demand");
                setFluid(fixture.feed().resources(), namedWater(full));
                var replaced = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
                var invalid = planning.advance(replaced, 0);
                helper.assertTrue(
                        invalid.status() == StartupFluidAllocation.Status.STALE && invalid.workUsed() == 0 && invalid.debits().isEmpty() && FluidStack.matches(fixture.feed().resources().fluidTank().getFluid(), namedWater(full)),
                        "A cached startup debit survived a fresh exact-component replacement or modified its new stock");
                assertResources(helper, fixture, full, 0);
            }
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 260)
    public static void factory_single_caller_waits_then_pays_its_original_sample_once(GameTestHelper helper) {
        startCaller(helper, true, 1, 1, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 260)
    public static void factory_parallel_caller_keeps_both_independent_startup_samples_atomic(GameTestHelper helper) {
        startCaller(helper, true, 2, 1, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 260)
    public static void sampled_quantity_cannot_replace_full_supply_or_borrow_other_components_and_selectors(GameTestHelper helper) {
        startCaller(helper, false, 1, 1, true);
    }

    @GameTest(template = "empty16", batch = "weighted_startup_sampling", timeoutTicks = 100)
    public static void weighted_startup_keeps_original_stream_rows_and_one_callback_per_selected_row(GameTestHelper helper) {
        checked(helper, () -> {
            var fixture = build(helper, false);
            var ticket = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
            var recipe = MachineRecipeCompiler
                    .compile(RecipeTestDefinitions.decode(weightedDeclaration(), helper.getLevel().registryAccess()));
            var ordinaryCallbacks = new AtomicInteger();
            var weightedRows = new ArrayList<Integer>();
            var weightedAmounts = new ArrayList<Long>();
            RecipeItemCallbackService.registerModifier(MODIFIER, (context, item) -> {
                helper.assertTrue(
                        context.row() == 0 && context.amount() == 1,
                        "The original output callback changed its logical row");
                ordinaryCallbacks.incrementAndGet();
                return item.copy();
            });
            RecipeItemCallbackService.registerModifier(WEIGHTED_MODIFIER, (context, item) -> {
                weightedRows.add(context.row());
                weightedAmounts.add(context.amount());
                return item.copy();
            });
            try {
                var context = RecipeItemPreparation.context(ticket, RECIPE, Optional.empty(), 128);
                try (var draft = FrozenRecipeFactory.beginPrepare(
                        RECIPE,
                        recipe,
                        ticket.definitionEpoch(),
                        helper.getLevel().registryAccess(),
                        ticket.allHatches(),
                        helper.getLevel().getGameTime(),
                        UpgradeSnapshot.identity(0),
                        InputGroup.SHARED,
                        128,
                        Map.of(),
                        context)) {
                    UUID id = draft.runId();
                    helper.assertTrue(
                            draft.randomSeed() == SEED && draft.advance(0) == 0 && !draft.complete() && ordinaryCallbacks.get() == 0 && weightedRows.isEmpty(),
                            "Zero-work weighted startup published execution or ran callbacks");
                    expectExecutionUnavailable(helper, draft);
                    expectIncomplete(helper, draft);
                    int work = 0;
                    while (!draft.complete() && work < 5000) {
                        helper.assertTrue(
                                draft.advance(0) == 0 && draft.advance(1) == 1 && draft.runId().equals(id) && draft.randomSeed() == SEED && draft.callbacksCurrent(),
                                "Weighted startup refreshed identity, callback generation or its one-work allowance");
                        work++;
                        if (!draft.complete()) {
                            expectIncomplete(helper, draft);
                        }
                        assertResources(helper, fixture, 0, 0);
                    }
                    long[] expected = originalWeightedAmounts(128);
                    helper.assertTrue(
                            expected[0] == 0 && expected[1] > 0 && expected[2] > 0,
                            "Weighted reference must exercise both live choices and the disabled choice");
                    helper.assertTrue(
                            draft.complete() && work > 128 && ordinaryCallbacks.get() == 1 && weightedRows.equals(List.of(1, 2)) && weightedAmounts.equals(List.of(expected[1], expected[2])),
                            "Weighted output callbacks were repeated or lost the selected output row and amount");
                    var run = draft.result().run();
                    var rows = run.definition().getList("outputs", Tag.TAG_COMPOUND);
                    helper.assertTrue(
                            run.runId().equals(id) && run.randomSeed() == SEED && rows.size() == 3 && rows.getCompound(0).getCompound("stack").getString("id").equals("minecraft:stone") && rows.getCompound(0).getLong("amount") == 1 && rows.getCompound(1).getCompound("stack").getString("id").equals("minecraft:emerald") && rows.getCompound(1).getLong("amount") == expected[1] && rows.getCompound(2).getCompound("stack").getString("id").equals("minecraft:gold_ingot") && rows.getCompound(2).getLong("amount") == expected[2] && rows.getCompound(1).getBoolean("parallel_unaffected") && rows.getCompound(2).getBoolean("parallel_unaffected") && !run.definition().contains("random_item_outputs") && draft.advance(1) == 0,
                            "Frozen weighted outputs changed original stream amounts, row order or fixed selected quantities");
                    assertResources(helper, fixture, 0, 0);
                }
            } finally {
                RecipeItemCallbackService.removeModifier(WEIGHTED_MODIFIER);
                RecipeItemCallbackService.removeModifier(MODIFIER);
            }
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", batch = "weighted_startup_epoch", timeoutTicks = 100)
    public static void weighted_startup_rejects_a_changed_callback_generation_before_any_callback(GameTestHelper helper) {
        checked(helper, () -> {
            var fixture = build(helper, false);
            var ticket = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
            var recipe = MachineRecipeCompiler
                    .compile(RecipeTestDefinitions.decode(weightedDeclaration(), helper.getLevel().registryAccess()));
            var callbacks = new AtomicInteger();
            RecipeItemCallbackService.registerModifier(MODIFIER, (context, item) -> {
                callbacks.incrementAndGet();
                return item.copy();
            });
            RecipeItemCallbackService.registerModifier(WEIGHTED_MODIFIER, (context, item) -> {
                callbacks.incrementAndGet();
                return item.copy();
            });
            try {
                var context = RecipeItemPreparation.context(ticket, RECIPE, Optional.empty(), 128);
                try (var draft = FrozenRecipeFactory.beginPrepare(
                        RECIPE,
                        recipe,
                        ticket.definitionEpoch(),
                        helper.getLevel().registryAccess(),
                        ticket.allHatches(),
                        helper.getLevel().getGameTime(),
                        UpgradeSnapshot.identity(0),
                        InputGroup.SHARED,
                        128,
                        Map.of(),
                        context)) {
                    helper.assertTrue(
                            draft.advance(1) == 1 && !draft.complete() && draft.callbacksCurrent() && callbacks.get() == 0,
                            "Weighted startup did not remain unpublished before callback setup");
                    expectExecutionUnavailable(helper, draft);
                    RecipeItemCallbackService.invalidateModifier(WEIGHTED_MODIFIER);
                    helper.assertTrue(
                            !draft.callbacksCurrent() && draft.advance(0) == 0,
                            "An invalidated callback generation remained current during weighted continuation");
                    boolean stale = false;
                    for (int work = 0; work < 5000 && !stale; work++) {
                        try {
                            helper.assertTrue(
                                    draft.advance(1) == 1,
                                    "Stale weighted startup silently stopped without rejecting its generation");
                        } catch (UpgradeRecipeCheckHandlers.StaleException expected) {
                            stale = true;
                        }
                        helper.assertTrue(
                                callbacks.get() == 0 && !draft.complete(),
                                "A changed callback generation was invoked or published a startup result");
                        assertResources(helper, fixture, 0, 0);
                    }
                    helper.assertTrue(
                            stale && callbacks.get() == 0,
                            "Weighted continuation did not reject the obsolete callback generation");
                    expectIncomplete(helper, draft);
                    expectExecutionUnavailable(helper, draft);
                }
            } finally {
                RecipeItemCallbackService.removeModifier(WEIGHTED_MODIFIER);
                RecipeItemCallbackService.removeModifier(MODIFIER);
            }
            helper.succeed();
        });
    }

    private static void startCaller(GameTestHelper helper, boolean factory, int count, int instances, boolean shortage) {
        checked(helper, () -> {
            var fixture = build(helper, factory);
            helper.runAfterDelay(2, () -> checked(helper, () -> {
                settle(helper, fixture.owner());
                helper.assertTrue(
                        MachineRecipeService.catalogFor(fixture.owner()).orElseThrow().definition(RECIPE.toString()) != null,
                        "The real startup recipe was not published");
                if (factory) {
                    ((FactoryControllerBlockEntity) fixture.owner()).threadConfiguration().replaceThreads(
                            List.of(
                                    new FactoryThreadState(
                                            THREAD,
                                            MACHINE,
                                            RECIPE,
                                            true,
                                            0,
                                            count,
                                            0,
                                            FactoryThreadState.State.IDLE,
                                            FactoryThreadState.Reason.NONE,
                                            0,
                                            new UpgradeSnapshot(0, count, 1, 1, 1, 1, 1, 1))));
                }
                setFluid(fixture.named().resources(), namedWater(SENTINEL));
                setFluid(fixture.other().resources(), new FluidStack(Fluids.WATER, SENTINEL));
                fixture.input().resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD, count));
                int full = ROWS * instances * count;
                int debit = sampled(instances) * count;
                helper.assertTrue(debit > 0 && debit < full, "The INPUT stream must distinguish full supply and sampled debit");
                setFluid(fixture.feed().resources(), new FluidStack(Fluids.WATER, shortage ? debit : full));
                if (shortage) {
                    verifyShortage(helper, fixture, full, debit, 0);
                } else {
                    pollCaller(helper, fixture, count, instances, full, debit, 0);
                }
            }));
        });
    }

    private static void verifyShortage(GameTestHelper helper, Fixture fixture, int full, int debit, int visits) {
        helper.runAfterDelay(1, () -> checked(helper, () -> {
            helper.assertTrue(runs(fixture).isEmpty(), "Sample-sized supply bypassed complete startup demand");
            assertResources(helper, fixture, debit, 1);
            if (visits < 7) {
                verifyShortage(helper, fixture, full, debit, visits + 1);
            } else {
                setFluid(fixture.feed().resources(), new FluidStack(Fluids.WATER, full));
                pollCaller(helper, fixture, 1, 1, full, debit, 0);
            }
        }));
    }

    private static void pollCaller(GameTestHelper helper, Fixture fixture, int count, int instances, int full, int debit, int visits) {
        helper.runAfterDelay(1, () -> checked(helper, () -> {
            helper.assertTrue(
                    MachineConfig.RECIPE_OUTPUT_WORK.get() == WORK && MachineConfig.FACTORY_SEARCH_WORK.get() == WORK,
                    "Startup continuation changed the original owner work allowance");
            var active = runs(fixture);
            if (active.isEmpty()) {
                assertResources(helper, fixture, full, count);
                helper.assertTrue(visits < 220, "The actual startup caller did not finish its retained budgeted draft");
                pollCaller(helper, fixture, count, instances, full, debit, visits + 1);
                return;
            }
            helper.assertTrue(
                    visits > 0 && active.size() == count && active.stream().allMatch(run -> run.parallelInstances() == instances && run.randomSeed() == SEED),
                    "The actual startup caller skipped waiting or changed its frozen parallel/sample scope");
            assertResources(helper, fixture, full - debit, 0);
            var ids = active.stream().map(FrozenRecipeRun::runId).toList();
            helper.assertTrue(ids.stream().distinct().count() == count, "Independent factory starts share a run identity");
            helper.runAfterDelay(4, () -> checked(helper, () -> {
                helper.assertTrue(
                        runs(fixture).stream().map(FrozenRecipeRun::runId).toList().equals(ids),
                        "A paid startup was recreated or removed before its long recipe completed");
                assertResources(helper, fixture, full - debit, 0);
                helper.succeed();
            }));
        }));
    }

    private static List<FrozenRecipeRun> runs(Fixture fixture) {
        return fixture.owner() instanceof FactoryControllerBlockEntity factory ? factory.runSet(THREAD)
                .runs() : ((MachineControllerBlockEntity) fixture.owner()).runningRecipe().stream().toList();
    }

    private static int sampled(int instances) {
        var reference = new Random(SEED ^ 0x52AA06AB184ECB22L);
        int amount = 0;
        for (int row = 0; row < ROWS; row++) {
            for (int draw = 0; draw < instances; draw++) {
                if (reference.nextDouble() < 0.5) {
                    amount++;
                }
            }
        }
        return amount;
    }

    private static JsonObject declaration(boolean callback) {
        var json = JsonParser.parseString("""
                {"machine":"mmcece:test_startup_fluid_budgeted","duration":100,"parallelized":true,"random_seed":918273,
                 "inputs":[{"stack":{"id":"minecraft:echo_shard"},"amount":1,"parallel_unaffected":true}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1,"parallel_unaffected":true}]}
                """).getAsJsonObject();
        var rows = new JsonArray();
        for (int index = 0; index < ROWS; index++) {
            var row = new JsonObject();
            row.addProperty("id", "minecraft:water");
            row.addProperty("amount", 1);
            row.addProperty("selector", "feed");
            row.addProperty("chance", 0.5);
            rows.add(row);
        }
        json.add("fluid_inputs", rows);
        if (callback) {
            json.add("item_callbacks", JsonParser.parseString("""
                    [{"io":"output","row":0,"modifiers":["mmcece_test:startup_fluid_callback_once"]}]
                    """));
        }
        return json;
    }

    private static JsonObject weightedDeclaration() {
        var json = declaration(true);
        json.remove("fluid_inputs");
        json.add("random_item_outputs", JsonParser.parseString("""
                [{"chance":0.65,"alternatives":[
                  {"resource":"item","item":{"id":"minecraft:diamond"},"amount":9,"chance":0},
                  {"resource":"item","item":{"id":"minecraft:emerald"},"amount":3,"min_amount":1,"max_amount":3,
                   "chance":0.75,"modifiers":["mmcece_test:startup_weighted_callback_once"]},
                  {"resource":"item","item":{"id":"minecraft:gold_ingot"},"amount":2,
                   "chance":0.25,"modifiers":["mmcece_test:startup_weighted_callback_once"]}]}]
                """));
        return json;
    }

    /**
     * Original sequential stream, independent of the production sampling cursor.
     */
    private static long[] originalWeightedAmounts(int instances) {
        var random = RandomSource.create(SEED ^ 0x696E677265646965L);
        double[] weights = { 0, 0.75, 0.25 };
        long[] result = new long[weights.length];
        for (int attempt = 0; attempt < instances; attempt++) {
            if (random.nextDouble() >= 0.65) {
                continue;
            }
            double selected = random.nextDouble();
            int selectedIndex = -1;
            for (int index = 0; index < weights.length; index++) {
                if (weights[index] == 0) {
                    continue;
                }
                selectedIndex = index;
                selected -= weights[index];
                if (selected < 0) {
                    break;
                }
            }
            long amount = 2;
            if (selectedIndex == 1) {
                long bits;
                long value;
                do {
                    bits = random.nextLong() >>> 1;
                    value = bits % 3;
                } while (bits - value + 2 < 0);
                amount = value + 1;
            }
            result[selectedIndex] += amount;
        }
        return result;
    }

    private static void expectExecutionUnavailable(GameTestHelper helper, FrozenRecipeFactory.Preparation draft) {
        boolean refused = false;
        try {
            draft.run();
        } catch (IllegalStateException expected) {
            refused = true;
        }
        helper.assertTrue(refused, "An unfinished weighted startup exposed an executable paid definition");
    }

    private static void expectIncomplete(GameTestHelper helper, FrozenRecipeFactory.Preparation draft) {
        boolean refused = false;
        try {
            draft.result();
        } catch (IllegalStateException expected) {
            refused = true;
        }
        helper.assertTrue(refused, "A partial startup draft exposed sampled payment claims");
    }

    private static void assertResources(GameTestHelper helper, Fixture fixture, int feed, int items) {
        helper.assertTrue(
                fixture.feed().resources().fluidTank().getFluidAmount() == feed,
                "Startup preparation changed the exact selected Fluid balance: " + fixture.feed().resources().fluidTank()
                        .getFluidAmount());
        var input = fixture.input().resources().inventory().getStackInSlot(0);
        helper.assertTrue(
                input.getCount() == items && (input.isEmpty() || input.is(Items.ECHO_SHARD)),
                "Startup preparation partially paid or repeated its ordinary item input");
        helper.assertTrue(
                FluidStack.matches(fixture.named().resources().fluidTank().getFluid(), namedWater(SENTINEL)) && FluidStack
                        .matches(fixture.other().resources().fluidTank().getFluid(), new FluidStack(Fluids.WATER, SENTINEL)),
                "Startup borrowed another component identity or selector's stock");
        for (int slot = 0; slot < fixture.output().resources().inventory().getSlots(); slot++) {
            helper.assertTrue(
                    fixture.output().resources().inventory().getStackInSlot(slot).isEmpty(),
                    "Startup planning emitted final outputs");
        }
    }

    private static FluidStack namedWater(int amount) {
        var stack = new FluidStack(Fluids.WATER, amount);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Startup exact sentinel"));
        return stack;
    }

    private static Fixture build(GameTestHelper helper, boolean factory) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                factory ? FactoryControllerBlock.withOrientation(
                        MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                        MachineOrientation.IDENTITY) :
                        MachineControllerBlock
                                .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        var hatches = new ArrayList<MachineHatchBlockEntity>();
        for (int index = 0; index < OFFSETS.length; index++) {
            var offset = OFFSETS[index];
            var position = origin.offset(offset[0], offset[1], offset[2]);
            String hatch = switch (index) {
                case 0 -> "item_input_bus_normal";
                case 1 -> "item_output_bus_normal";
                // The 1,100 mB sentinel must fit without bypassing the tank's capacity.
                default -> "fluid_input_hatch_reinforced";
            };
            level.setBlockAndUpdate(position, MachineRegistries.HATCHES.get(hatch).get().defaultBlockState());
            hatches.add((MachineHatchBlockEntity) level.getBlockEntity(position));
        }
        var owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
        if (owner instanceof FactoryControllerBlockEntity controller) {
            controller.bindMachine(MACHINE);
        } else {
            ((MachineControllerBlockEntity) owner).bindMachine(MACHINE);
        }
        setFluid(hatches.get(3).resources(), namedWater(SENTINEL));
        setFluid(hatches.get(4).resources(), new FluidStack(Fluids.WATER, SENTINEL));
        settle(helper, owner);
        return new Fixture(owner, hatches.get(0), hatches.get(1), hatches.get(2), hatches.get(3), hatches.get(4));
    }

    private static void settle(GameTestHelper helper, StructureService.StructureSubject owner) {
        for (int visit = 0; visit < 400 && !ready(owner); visit++) {
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
        }
        helper.assertTrue(ready(owner), "Startup Fluid fixture structure did not settle");
    }

    private static boolean ready(StructureService.StructureSubject owner) {
        return owner instanceof FactoryControllerBlockEntity factory ? factory
                .canCommitStructure() : ((MachineControllerBlockEntity) owner).canCommitProduction();
    }

    private static void checked(GameTestHelper helper, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Startup Fluid budget fixture failed: " + error);
        }
    }

    private record Fixture(
                           StructureService.StructureSubject owner,
                           MachineHatchBlockEntity input,
                           MachineHatchBlockEntity output,
                           MachineHatchBlockEntity feed,
                           MachineHatchBlockEntity named,
                           MachineHatchBlockEntity other) {}
}
