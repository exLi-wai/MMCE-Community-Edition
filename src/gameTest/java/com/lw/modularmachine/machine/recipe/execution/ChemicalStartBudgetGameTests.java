package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.structure.StructureService;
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
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setChemical;

/**
 * Real Chemical admission, frozen startup continuation and ordinary startup
 * caller.
 */
@GameTestHolder("mmcece_chemical_start_budgeted")
@PrefixGameTestTemplate(false)
public final class ChemicalStartBudgetGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_chemical_start_budgeted");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_chemical_start_budgeted");
    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("mekanism:hydrogen");
    private static final String CALLER_BATCH = "chemical_start_budgeted_caller";
    private static final long SEED = 918273;
    private static Integer savedOutputWork;

    private ChemicalStartBudgetGameTests() {}

    @BeforeBatch(batch = CALLER_BATCH)
    public static void setIsolatedStartupBudget(ServerLevel level) {
        savedOutputWork = MachineConfig.RECIPE_OUTPUT_WORK.get();
        MachineConfig.RECIPE_OUTPUT_WORK.set(64);
    }

    @AfterBatch(batch = CALLER_BATCH)
    public static void restoreStartupBudget(ServerLevel level) {
        if (savedOutputWork != null) {
            MachineConfig.RECIPE_OUTPUT_WORK.set(savedOutputWork);
            savedOutputWork = null;
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 400)
    public static void paid_start_retains_sampling_identity_across_start_tick_rebinding(GameTestHelper helper) {
        checked(helper, "Chemical registry setup", () -> {
            var fixture = build(helper);
            helper.runAfterDelay(2, () -> checked(helper, "Chemical admission and zero draw", () -> {
                settle(helper, fixture.owner());
                setChemical(fixture.other().resources(), new ChemicalStackData(HYDROGEN, 9));
                var source = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
                var zeroDraw = prepared(helper, source, 4, 0);
                try (var admission = RecipeResourceExecutionRegistry.prepareAdmission(source, zeroDraw.startupResources(), 1)) {
                    helper.assertTrue(
                            admission.advance(0).workUsed() == 0 && admission.status() == RecipeResourcePlanning.Status.PENDING,
                            "Zero-work Chemical admission completed without examining the full demand");
                    int visits = 0;
                    while (admission.status() == RecipeResourcePlanning.Status.PENDING && visits++ < 1024) {
                        helper.assertTrue(
                                admission.advance(1).workUsed() <= 1,
                                "Chemical input admission exceeded its one-work allowance");
                        assertUnpaid(helper, fixture, 0);
                    }
                    helper.assertTrue(
                            visits > 64 && admission.status() == RecipeResourcePlanning.Status.REJECTED,
                            "Chance-zero Chemical input bypassed full selector-qualified availability");
                }
                var rejected = finishPaidInOneTick(helper, source, List.of(zeroDraw), fixture, 0);
                helper.assertTrue(
                        rejected.status() == RecipeResourcePlanning.Status.REJECTED && rejected.prepared() == null,
                        "Chance-zero paid startup accepted Chemical stock from another selector");
                rejected.continuation().close();

                var last = lastFeed(helper, fixture.owner());
                setChemical(last.resources(), new ChemicalStackData(HYDROGEN, 4));
                var funded = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
                var fundedZero = prepared(helper, funded, 4, 0);
                var zeroReady = finishPaidInOneTick(helper, funded, List.of(fundedZero), fixture, 4);
                helper.assertTrue(
                        zeroReady.status() == RecipeResourcePlanning.Status.READY && zeroReady.prepared() != null && zeroReady.prepared().current(),
                        "A fully funded chance-zero Chemical start did not bind its empty debit");
                var zeroPayment = zeroReady.prepared();
                zeroPayment.acquire();
                zeroPayment.resolve(true);
                zeroPayment.publish();
                assertUnpaid(helper, fixture, 4);
                cannotAcquire(helper, zeroPayment);
                zeroReady.continuation().close();

                var origin = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
                var starts = List.of(prepared(helper, origin, 2, 1), prepared(helper, origin, 2, 1));
                helper.assertTrue(
                        !starts.getFirst().run().runId().equals(starts.getLast().run().runId()),
                        "The two frozen Chemical starts unexpectedly share an identity");
                var pending = RecipeResourceExecutionRegistry.preparePaidStart(origin, starts, null, 0);
                helper.assertTrue(
                        pending.status() == RecipeResourcePlanning.Status.PENDING && pending.prepared() == null,
                        "Zero-work paid preparation exposed a usable Chemical participant");
                continuePaid(helper, fixture, origin, starts, pending.continuation(), 0);
            }));
        });
    }

    @GameTest(template = "empty16", batch = CALLER_BATCH, timeoutTicks = 200)
    public static void ordinary_startup_caller_keeps_item_and_chemical_payment_atomic_while_pending(GameTestHelper helper) {
        checked(helper, "Ordinary Chemical startup setup", () -> {
            helper.assertTrue(
                    MachineConfig.RECIPE_OUTPUT_WORK.get() == 64,
                    "The isolated ordinary startup fixture did not receive its bounded work budget");
            var fixture = build(helper);
            helper.runAfterDelay(2, () -> checked(helper, "Ordinary Chemical startup stock", () -> {
                settle(helper, fixture.owner());
                setChemical(lastFeed(helper, fixture.owner()).resources(), new ChemicalStackData(HYDROGEN, 2));
                setChemical(fixture.other().resources(), new ChemicalStackData(HYDROGEN, 9));
                fixture.itemsIn().resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT));
                pollCaller(helper, fixture, 0);
            }));
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 400)
    public static void probabilistic_parallel_paid_start_preserves_draws_and_requires_full_supply(GameTestHelper helper) {
        checked(helper, "Probabilistic Chemical startup setup", () -> {
            var fixture = build(helper);
            helper.runAfterDelay(2, () -> checked(helper, "Probabilistic Chemical full availability", () -> {
                settle(helper, fixture.owner());
                int instances = 8;
                double chance = 0.5;
                var independentRandom = new Random(SEED ^ 0x16A8B348C96AC3BFL);
                int sampled = 0;
                for (int attempt = 0; attempt < instances; attempt++) {
                    if (independentRandom.nextDouble() < chance) {
                        sampled++;
                    }
                }
                helper.assertTrue(
                        sampled > 0 && sampled < instances,
                        "The probabilistic fixture must distinguish full supply from a nonzero sampled debit");
                setChemical(fixture.other().resources(), new ChemicalStackData(HYDROGEN, 9));
                var last = lastFeed(helper, fixture.owner());
                setChemical(last.resources(), new ChemicalStackData(HYDROGEN, sampled));
                var shortTicket = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
                var shortStart = prepared(helper, shortTicket, 1, chance, instances);
                var rejected = finishPaidInOneTick(helper, shortTicket, List.of(shortStart), fixture, sampled);
                helper.assertTrue(
                        rejected.status() == RecipeResourcePlanning.Status.REJECTED && rejected.prepared() == null,
                        "A sampled debit fitting the tank bypassed the complete parallel Chemical demand");
                rejected.continuation().close();

                setChemical(last.resources(), new ChemicalStackData(HYDROGEN, instances));
                var funded = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
                var start = prepared(helper, funded, 1, chance, instances);
                helper.assertTrue(
                        start.run().parallelInstances() == instances && start.run().randomSeed() == SEED,
                        "The actual startup freeze changed the parallel sampling scope");
                var pending = RecipeResourceExecutionRegistry.preparePaidStart(funded, List.of(start), null, 0);
                helper.assertTrue(
                        pending.status() == RecipeResourcePlanning.Status.PENDING && pending.prepared() == null,
                        "Zero work exposed a probabilistic Chemical payment participant");
                continueProbabilisticPaid(helper, fixture, funded, start, pending.continuation(), instances, sampled, 0);
            }));
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 400)
    public static void probabilistic_tick_input_rechecks_shortage_before_resuming_exact_sample(GameTestHelper helper) {
        checked(helper, "Probabilistic Chemical tick input setup", () -> {
            var fixture = build(helper);
            helper.runAfterDelay(2, () -> checked(helper, "Probabilistic Chemical tick input freeze", () -> {
                settle(helper, fixture.owner());
                int instances = 128;
                var reference = new Random(SEED ^ 0x16A8B348C96AC3BFL ^ 0x9E3779B97F4A7C15L);
                long sampled = 0;
                for (int draw = 0; draw < instances; draw++) {
                    if (reference.nextDouble() < 0.5) {
                        sampled++;
                    }
                }
                helper.assertTrue(
                        sampled > 0 && sampled < instances,
                        "Tick input fixture must distinguish its complete supply proof from the sampled debit");
                setChemical(fixture.other().resources(), new ChemicalStackData(HYDROGEN, 9));
                setChemical(lastFeed(helper, fixture.owner()).resources(), new ChemicalStackData(HYDROGEN, sampled));
                var ticket = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
                var json = JsonParser.parseString("""
                        {"machine":"mmcece:test_chemical_start_budgeted","duration":100,"parallelized":true,"random_seed":918273,
                         "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                         "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                         "chemicals":{"per_tick":[{"chemical":"mekanism:hydrogen","amount":1,"selector":"feed","chance":0.5}]}}
                        """).getAsJsonObject();
                var recipe = MachineRecipeCompiler
                        .compile(RecipeTestDefinitions.decode(json, helper.getLevel().registryAccess()));
                var run = FrozenRecipeFactory.prepare(
                        RECIPE,
                        recipe,
                        ticket.definitionEpoch(),
                        helper.getLevel().registryAccess(),
                        ticket.hatches(),
                        helper.getLevel().getGameTime(),
                        UpgradeSnapshot.identity(0),
                        InputGroup.SHARED,
                        instances,
                        Map.of(),
                        null).run();
                var first = RecipeResourceExecutionRegistry.prepareTick(fixture.owner(), List.of(run));
                helper.assertTrue(
                        first.status() == RecipeResourceExecution.TickStatus.PENDING && first.prepared() == null,
                        "Chemical tick input capture/128 draws bypassed one shared owner slice");
                pollProbabilityTickInput(helper, fixture, run, instances, sampled, false, 0);
            }));
        });
    }

    private static void pollProbabilityTickInput(GameTestHelper helper, Fixture fixture, FrozenRecipeRun run, long full, long sampled, boolean funded, int visits) {
        helper.runAfterDelay(1, () -> checked(helper, "Probabilistic Chemical tick input continuation", () -> {
            helper.assertTrue(visits < 360, "Chemical tick input capture exceeded its retained one-owner-work fixture bound");
            var result = RecipeResourceExecutionRegistry.prepareTick(fixture.owner(), List.of(run));
            assertUnpaid(helper, fixture, funded ? full : sampled);
            helper.assertTrue(run.progress() == 0, "Chemical input planning advanced its frozen run");
            if (result.status() == RecipeResourceExecution.TickStatus.PENDING) {
                helper.assertTrue(result.prepared() == null, "Partial Chemical input draws exposed a participant");
                pollProbabilityTickInput(helper, fixture, run, full, sampled, funded, visits + 1);
                return;
            }
            if (!funded) {
                helper.assertTrue(
                        result.status() == RecipeResourceExecution.TickStatus.INSUFFICIENT && result.prepared() == null,
                        "Chemical tick accepted the sampled quantity without proving its full parallel requirement");
                helper.assertTrue(
                        RecipeResourceExecutionRegistry
                                .stillUnavailable(fixture.owner(), List.of(run), RecipeResourceDefinitions.CHEMICAL),
                        "An unchanged completed shortage could not be rechecked within the same owner tick");
                setChemical(lastFeed(helper, fixture.owner()).resources(), new ChemicalStackData(HYDROGEN, full));
                helper.assertTrue(
                        !RecipeResourceExecutionRegistry
                                .stillUnavailable(fixture.owner(), List.of(run), RecipeResourceDefinitions.CHEMICAL),
                        "A replenished input retained an old shortage proof for failure policy");
                pollProbabilityTickInput(helper, fixture, run, full, sampled, true, visits + 1);
                return;
            }
            helper.assertTrue(
                    result.status() == RecipeResourceExecution.TickStatus.READY && result.prepared() != null && result.prepared().current(),
                    "A replenished Chemical tick did not bind its sampled debit to fresh input tanks");
            var payment = result.prepared();
            payment.acquire();
            payment.resolve(true);
            payment.publish();
            assertUnpaid(helper, fixture, full - sampled);
            cannotAcquire(helper, payment);
            helper.runAfterDelay(4, () -> checked(helper, "Chemical tick input replay guard", () -> {
                assertUnpaid(helper, fixture, full - sampled);
                helper.succeed();
            }));
        }));
    }

    private static void continueProbabilisticPaid(GameTestHelper helper, Fixture fixture, RecipeExecutionTicket origin, PreparedRecipeStart start, RecipeResourceExecutionRegistry.PaidStartPlanning continuation, long fullAmount, long sampledAmount, int visits) {
        helper.runAfterDelay(1, () -> checked(helper, "Probabilistic Chemical cross-tick preparation", () -> {
            helper.assertTrue(visits < 360, "Probabilistic Chemical startup did not retain its bounded one-work cursor");
            var fresh = origin.refreshForPreparation().orElseThrow();
            var starts = List.of(start.atStartTick(helper.getLevel().getGameTime()));
            var zero = RecipeResourceExecutionRegistry.preparePaidStart(fresh, starts, continuation, 0);
            helper.assertTrue(
                    zero.continuation() == continuation && zero.status() == RecipeResourcePlanning.Status.PENDING && zero.prepared() == null,
                    "A zero-work rebinding advanced or replaced the retained probabilistic cursor");
            var progress = RecipeResourceExecutionRegistry.preparePaidStart(fresh, starts, continuation, 1);
            helper.assertTrue(
                    progress.continuation() == continuation,
                    "Changing only the commit tick reset the probabilistic sampling sequence");
            assertUnpaid(helper, fixture, fullAmount);
            if (progress.status() == RecipeResourcePlanning.Status.PENDING) {
                helper.assertTrue(progress.prepared() == null, "Partial probability draws exposed a Chemical participant");
                continueProbabilisticPaid(helper, fixture, origin, start, continuation, fullAmount, sampledAmount, visits + 1);
                return;
            }
            helper.assertTrue(
                    visits > 64 && progress.status() == RecipeResourcePlanning.Status.READY && progress.prepared() != null && progress.prepared().current(),
                    "Funded probabilistic Chemical startup did not finish with a fresh exact payment witness");
            helper
                    .assertTrue(!RecipeCommitGuard.validate(origin), "The first capture retained authority across startup ticks");
            var payment = progress.prepared();
            payment.acquire();
            payment.resolve(true);
            payment.publish();
            assertUnpaid(helper, fixture, fullAmount - sampledAmount);
            cannotAcquire(helper, payment);
            continuation.close();
            helper.runAfterDelay(4, () -> checked(helper, "Probabilistic Chemical replay guard", () -> {
                assertUnpaid(helper, fixture, fullAmount - sampledAmount);
                helper.succeed();
            }));
        }));
    }

    private static void continuePaid(GameTestHelper helper, Fixture fixture, RecipeExecutionTicket origin, List<PreparedRecipeStart> starts, RecipeResourceExecutionRegistry.PaidStartPlanning continuation, int visits) {
        helper.runAfterDelay(1, () -> checked(helper, "Chemical cross-tick paid preparation", () -> {
            helper.assertTrue(visits < 360, "Chemical paid-start continuation restarted or exceeded its bounded slices");
            var fresh = origin.refreshForPreparation().orElseThrow();
            long tick = helper.getLevel().getGameTime();
            var currentStarts = starts.stream().map(start -> start.atStartTick(tick)).toList();
            for (int index = 0; index < starts.size(); index++) {
                var original = starts.get(index).run();
                var current = currentStarts.get(index).run();
                helper.assertTrue(
                        current != original && current.runId().equals(original.runId()) && current.randomSeed() == original.randomSeed() && current.lastProgressTick() == tick,
                        "Updating the final startup tick changed the frozen run's sampling identity");
            }
            var progress = RecipeResourceExecutionRegistry.preparePaidStart(fresh, currentStarts, continuation, 1);
            helper.assertTrue(
                    progress.continuation() == continuation,
                    "Changing only atStartTick discarded the retained Chemical paid-start cursor");
            assertUnpaid(helper, fixture, 4);
            if (progress.status() == RecipeResourcePlanning.Status.PENDING) {
                helper.assertTrue(
                        progress.prepared() == null,
                        "An unfinished Chemical paid-start allocation exposed a participant");
                continuePaid(helper, fixture, origin, starts, continuation, visits + 1);
                return;
            }
            helper.assertTrue(
                    visits > 64 && progress.status() == RecipeResourcePlanning.Status.READY && progress.prepared() != null && progress.prepared().current(),
                    "Two full Chemical demands did not retain their multi-tick selection and fresh commit binding");
            helper
                    .assertTrue(!RecipeCommitGuard.validate(origin), "The original tick unexpectedly retained payment authority");
            var payment = progress.prepared();
            payment.acquire();
            payment.resolve(true);
            payment.publish();
            assertUnpaid(helper, fixture, 0);
            cannotAcquire(helper, payment);
            continuation.close();
            helper.runAfterDelay(4, () -> checked(helper, "Chemical startup replay guard", () -> {
                assertUnpaid(helper, fixture, 0);
                helper.succeed();
            }));
        }));
    }

    private static RecipeResourceExecutionRegistry.PaidStartProgress finishPaidInOneTick(GameTestHelper helper, RecipeExecutionTicket source, List<PreparedRecipeStart> starts, Fixture fixture, long expectedFeed) {
        var progress = RecipeResourceExecutionRegistry.preparePaidStart(source, starts, null, 0);
        helper.assertTrue(
                progress.status() == RecipeResourcePlanning.Status.PENDING && progress.prepared() == null,
                "Zero-work Chemical startup should retain only planning state");
        var continuation = progress.continuation();
        for (int visits = 0; progress.status() == RecipeResourcePlanning.Status.PENDING && visits < 1024; visits++) {
            var current = starts.stream().map(start -> start.atStartTick(helper.getLevel().getGameTime())).toList();
            progress = RecipeResourceExecutionRegistry.preparePaidStart(source, current, progress.continuation(), 1);
            helper.assertTrue(
                    progress.continuation() == continuation,
                    "The Chemical registry discarded unchanged startup data and sampling identity");
            if (progress.status() == RecipeResourcePlanning.Status.PENDING) {
                helper.assertTrue(progress.prepared() == null, "Pending Chemical startup exposed a debit participant");
            }
            assertUnpaid(helper, fixture, expectedFeed);
        }
        helper.assertTrue(
                progress.status() != RecipeResourcePlanning.Status.PENDING,
                "The real Chemical startup strategy did not finish its bounded one-work visits");

        return progress;
    }

    private static void pollCaller(GameTestHelper helper, Fixture fixture, int waiting) {
        helper.runAfterDelay(1, () -> checked(helper, "Ordinary Chemical startup caller", () -> {
            var run = fixture.owner().runningRecipe().orElse(null);
            if (run == null) {
                helper.assertTrue(waiting < 150, "The ordinary startup caller failed to finish retained Chemical planning");
                helper.assertTrue(
                        fixture.itemsIn().resources().inventory().getStackInSlot(0).is(Items.DIRT) && fixture.itemsIn().resources().inventory().getStackInSlot(0).getCount() == 1,
                        "Pending Chemical startup consumed its item input before the shared commit");
                assertBalances(helper, fixture, 2);
                pollCaller(helper, fixture, waiting + 1);
                return;
            }
            helper.assertTrue(
                    waiting > 0 && run.recipeId().equals(RECIPE) && run.randomSeed() == SEED && run.parallelInstances() == 1,
                    "The actual ordinary caller changed the frozen recipe, sampling identity or instance count");
            helper.assertTrue(
                    fixture.itemsIn().resources().inventory().getStackInSlot(0).isEmpty(),
                    "Chemical startup committed without its ordinary item input");
            assertBalances(helper, fixture, 0);
            verifyCallerNoReplay(helper, fixture, run.runId(), 0);
        }));
    }

    private static void verifyCallerNoReplay(GameTestHelper helper, Fixture fixture, UUID runId, int visits) {
        helper.runAfterDelay(1, () -> checked(helper, "Ordinary Chemical startup replay guard", () -> {
            helper.assertTrue(
                    fixture.owner().runningRecipe().orElseThrow().runId().equals(runId) && fixture.itemsIn().resources().inventory().getStackInSlot(0).isEmpty(),
                    "The ordinary caller replaced or repaid its newly started run");
            assertBalances(helper, fixture, 0);
            if (visits < 3) {
                verifyCallerNoReplay(helper, fixture, runId, visits + 1);
            } else {
                helper.succeed();
            }
        }));
    }

    private static PreparedRecipeStart prepared(GameTestHelper helper, RecipeExecutionTicket ticket, long amount, double chance) {
        return prepared(helper, ticket, amount, chance, 1);
    }

    private static PreparedRecipeStart prepared(GameTestHelper helper, RecipeExecutionTicket ticket, long amount, double chance, int instances) {
        var json = JsonParser.parseString("""
                {"machine":"mmcece:test_chemical_start_budgeted","duration":100,"parallelized":%s,
                 "random_seed":918273,
                 "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                 "chemicals":{"inputs":[{"chemical":"mekanism:hydrogen","amount":%s,
                   "selector":"feed","chance":%s}]}}
                """.formatted(Boolean.toString(instances > 1), Long.toString(amount), Double.toString(chance)))
                .getAsJsonObject();
        var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(json, helper.getLevel().registryAccess()));

        return FrozenRecipeFactory.prepare(
                RECIPE,
                recipe,
                ticket.definitionEpoch(),
                helper.getLevel().registryAccess(),
                ticket.hatches(),
                helper.getLevel().getGameTime(),
                UpgradeSnapshot.identity(0),
                InputGroup.SHARED,
                instances,
                Map.of(),
                null);
    }

    private static void assertUnpaid(GameTestHelper helper, Fixture fixture, long feed) {
        helper.assertTrue(
                fixture.owner().runningRecipe().isEmpty() && fixture.itemsIn().resources().inventory().getStackInSlot(0).isEmpty(),
                "Resource-only registry planning changed the owner's run or ordinary item input");
        assertBalances(helper, fixture, feed);
    }

    private static void assertBalances(GameTestHelper helper, Fixture fixture, long feed) {
        for (var hatch : fixture.feeds()) {
            var stack = hatch.resources().chemicalTank().getStack();
            helper.assertTrue(
                    stack.isEmpty() || stack.chemical().equals(HYDROGEN),
                    "Chemical startup changed a selected input's exact resource identity");
        }
        helper.assertTrue(
                fixture.feeds().stream().mapToLong(hatch -> hatch.resources().chemicalTank().getAmount()).sum() == feed,
                "Chemical preparation paid partially, lost stock, or repeated its sampled debit");
        helper.assertTrue(
                fixture.other().resources().chemicalTank().getStack().equals(new ChemicalStackData(HYDROGEN, 9)),
                "Chemical preparation used or changed another selector's stock");
        for (int slot = 0; slot < fixture.itemsOut().resources().inventory().getSlots(); slot++) {
            helper.assertTrue(
                    fixture.itemsOut().resources().inventory().getStackInSlot(slot).isEmpty(),
                    "An unfinished startup fixture emitted final item output");
        }
    }

    private static void cannotAcquire(GameTestHelper helper, PreparedRecipeResource participant) {
        boolean refused = false;
        try {
            participant.acquire();
        } catch (IllegalStateException consumed) {
            refused = true;
        }
        helper.assertTrue(refused, "A resolved Chemical paid-start participant acquired twice");
    }

    private static MachineHatchBlockEntity lastFeed(GameTestHelper helper, MachineControllerBlockEntity owner) {
        var hatches = RecipeExecutionTicket.captureChemicalInputs(owner).orElseThrow().hatches().stream()
                .filter(hatch -> hatch.kind() == HatchKind.CHEMICAL_INPUT).toList();
        helper.assertTrue(hatches.size() == 65, "The actual Chemical capture did not contain all 65 input hatches");
        var selected = hatches.stream().filter(hatch -> hatch.selector().equals("feed")).toList().getLast();

        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(selected.position());
    }

    private static Fixture build(GameTestHelper helper) {
        helper.assertTrue(
                ChemicalPlatform.available() && ChemicalPlatform.contains(HYDROGEN),
                "Chemical startup planning requires actual Mekanism hydrogen");
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                MachineControllerBlock
                        .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        level.setBlockAndUpdate(
                origin.offset(-1, 0, 0),
                MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(1, 0, 0),
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        var feeds = new ArrayList<MachineHatchBlockEntity>();
        MachineHatchBlockEntity other = null;
        for (int index = 0; index < 65; index++) {
            var position = origin.offset(index % 11 - 5, 0, index / 11 + 2);
            level.setBlockAndUpdate(
                    position,
                    MachineRegistries.HATCHES.get("chemical_input_hatch_normal").get().defaultBlockState());
            var hatch = (MachineHatchBlockEntity) level.getBlockEntity(position);
            if (index < 64) {
                feeds.add(hatch);
            } else {
                other = hatch;
            }
        }
        var owner = (MachineControllerBlockEntity) level.getBlockEntity(origin);
        owner.bindMachine(MACHINE);
        settle(helper, owner);

        return new Fixture(
                owner,
                (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 0, 0)),
                (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(1, 0, 0)),
                List.copyOf(feeds),
                other);
    }

    private static void settle(GameTestHelper helper, MachineControllerBlockEntity owner) {
        for (int visit = 0; visit < 400 && !owner.canCommitProduction(); visit++) {
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
        }
        helper.assertTrue(owner.canCommitProduction(), "The 65-hatch Chemical startup structure did not become ready");
    }

    private static void checked(GameTestHelper helper, String context, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException | AssertionError failure) {
            helper.fail(context + ": " + failure);
        }
    }

    private record Fixture(
                           MachineControllerBlockEntity owner,
                           MachineHatchBlockEntity itemsIn,
                           MachineHatchBlockEntity itemsOut,
                           List<MachineHatchBlockEntity> feeds,
                           MachineHatchBlockEntity other) {}
}
