package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.BufferedAmountRecipeData;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.buffered.BufferedRecipeResources;
import com.lw.modularmachine.machine.recipe.resource.buffered.RecipeBufferComponent;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.EntityBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Real long buffers, multi-slice registry planning and single-use transaction
 * witnesses.
 */
@GameTestHolder("mmcece_i4_buffered_planning")
@PrefixGameTestTemplate(false)
public final class BufferedPlanningGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_buffered_planning");

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void ordinaryStartupKeepsLongFrozenDemandAcrossTickAndRollsBack(GameTestHelper helper) {
        var owner = build(helper, false);
        helper.runAfterDelay(2, () -> {
            settle(helper, owner);
            var source = RecipeExecutionTicket.capture(owner).orElseThrow().forRecipeHatches(Set.of());
            var inputs = hatches(source, false);
            long capacity = inputs.getFirst().recipeBuffer().capacity();
            long total = Math.multiplyExact(capacity, inputs.size());
            helper.assertTrue(total > Integer.MAX_VALUE, "The real input fixture must exercise long totals");
            for (var hatch : inputs) {
                helper.assertValueEqual(
                        hatch.recipeBuffer().receive(capacity, false),
                        capacity,
                        "Fill one physical input buffer");
            }
            var plan = BufferedRecipeResources.HEAT.inputs(source, new BufferedAmountRecipeData(total, 0));
            helper.assertTrue(
                    plan.status() == RecipeResourcePlanning.Status.PENDING && plan.advance(0).workUsed() == 0 && plan.prepared(source) == null,
                    "Zero-work startup cannot scan buffers or expose a participant");
            helper.assertTrue(
                    plan.advance(1).status() == RecipeResourcePlanning.Status.PENDING,
                    "Frozen startup aggregation must retain its unfinished work");
            helper.runAfterDelay(1, () -> {
                finish(helper, plan);
                var fresh = source.refreshForPreparation().orElseThrow();
                var participant = plan.prepared(fresh);
                helper.assertTrue(
                        participant != null && participant.current() && total(inputs) == total,
                        "Fresh binding retains the chosen physical buffers without paying");
                participant.acquire();
                participant.resolve(false);
                helper.assertTrue(
                        total(inputs) == total && !participant.current(),
                        "A rolled-back long multi-buffer debit restores every buffer and consumes its witness");
                cannotAcquire(helper, participant);

                var start = frozen(helper, fresh, total, 0);
                var tooMany = RecipeResourceExecutionRegistry.prepareAdmission(fresh, start.startupResources(), 2);
                helper.assertTrue(
                        tooMany.advance(0).workUsed() == 0 && tooMany.status() == RecipeResourcePlanning.Status.PENDING,
                        "Insufficient buffered admission remains pending until it has actual work");
                int admissionVisits = 0;
                while (tooMany.status() == RecipeResourcePlanning.Status.PENDING && admissionVisits++ < 1024) {
                    helper.assertTrue(tooMany.advance(1).workUsed() <= 1, "Buffered admission exceeded its owner slice");
                }
                helper.assertTrue(
                        tooMany.status() == RecipeResourcePlanning.Status.REJECTED && admissionVisits > 65 && total(inputs) == total,
                        "A fully examined insufficient batch is rejected without paying its partial allocation");
                var starts = List.of(frozen(helper, fresh, capacity * 32, 0), frozen(helper, fresh, capacity * 33, 0));
                var progress = RecipeResourceExecutionRegistry.preparePaidStart(fresh, starts, null, 0);
                helper.assertTrue(
                        progress.status() == RecipeResourcePlanning.Status.PENDING && progress.prepared() == null,
                        "The actual registry keeps buffered startup pending with no owner work");
                int visits = 0;
                while (progress.status() == RecipeResourcePlanning.Status.PENDING && visits++ < 1024) {
                    progress = RecipeResourceExecutionRegistry.preparePaidStart(fresh, starts, progress.continuation(), 1);
                    helper.assertTrue(total(inputs) == total, "Pending registry planning cannot debit a buffer");
                }
                helper.assertTrue(
                        progress.status() == RecipeResourcePlanning.Status.READY && visits > 65,
                        "The registered buffered strategy must consume multiple one-work owner slices");
                var paid = progress.prepared();
                helper.assertTrue(paid != null && paid.current(), "The registry did not bind its ready startup witness");
                paid.acquire();
                paid.resolve(true);
                paid.publish();
                helper.assertTrue(total(inputs) == 0, "The common resource transaction did not debit exactly one long total");
                cannotAcquire(helper, paid);
                helper.succeed();
            });
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void factoryFinishScansLongHatchListAndRejectsReplacementWithoutReselection(GameTestHelper helper) {
        var owner = build(helper, true);
        helper.runAfterDelay(2, () -> {
            settle(helper, owner);
            var source = RecipeExecutionTicket.capture(owner).orElseThrow().forRecipeHatches(Set.of());
            var outputs = hatches(source, true);
            long capacity = outputs.getFirst().recipeBuffer().capacity();
            long before = 0;
            for (int index = 0; index < outputs.size() - 1; index++) {
                try (var lease = outputs.get(index).recipeBuffer().acquire()) {
                    helper.assertTrue(lease.insertExact(capacity), "Fill one real output buffer");
                    lease.resolve(true);
                }
                before += capacity;
            }
            var preparedStart = frozen(helper, source, 0, 7);
            var planning = RecipeResourceExecutionRegistry.prepareOutputs(source, List.of(preparedStart.run()));
            helper.assertTrue(
                    planning.advance(0).workUsed() == 0 && planning.status() == RecipePlanner.Status.BUDGET_EXHAUSTED,
                    "The actual finish registry does no buffered work with zero owner budget");
            int visits = 0;
            while (planning.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visits++ < 1024) {
                helper.assertTrue(planning.advance(1).workUsed() <= 1, "Buffered finish exceeded its owner slice");
                helper.assertTrue(total(outputs) == before, "Output planning wrote a buffer before the transaction");
            }
            helper.assertTrue(
                    planning.status() == RecipePlanner.Status.SELECTED && visits > 65,
                    "Finish must scan the full real output list before finding its last available buffer");
            var participant = planning.prepared(source);
            helper.assertTrue(participant.current(), "The finish registry did not preserve its output witness");
            participant.acquire();
            participant.resolve(false);
            helper.assertTrue(total(outputs) == before, "Buffered output rollback left a credit behind");
            cannotAcquire(helper, participant);

            var retry = (RecipeResourceExecution.Output) BufferedRecipeResources.HEAT
                    .outputs(source, new BufferedAmountRecipeData(0, 7));
            finish(helper, retry);
            var stale = retry.prepared(source);
            helper.assertTrue(stale != null && stale.current(), "The output retry did not bind its selected hatch");
            var selected = outputs.getLast();
            var position = selected.recipeBuffer().owner().getBlockPos();
            var state = helper.getLevel().getBlockState(position);
            var replacement = ((EntityBlock) state.getBlock()).newBlockEntity(position, state);
            helper.assertTrue(
                    replacement != null && replacement != selected,
                    "Create a distinct output BE at the same address");
            helper.getLevel().removeBlockEntity(position);
            helper.getLevel().setBlockEntity(replacement);
            helper.assertTrue(
                    !stale.current() && retry.prepared(source) == null,
                    "A prepared output cannot silently select the replacement hatch");
            cannotAcquire(helper, stale);
            stale.resolve(false);
            helper.assertTrue(
                    ((RecipeBufferComponent.Host) replacement).recipeBuffer().stored() == 0 && total(outputs) == before,
                    "Stale output rejection cannot write either the replacement or original buffers");
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 220)
    public static void zeroInputReplenishmentDoesNotReuseAnEarlierSliceMiss(GameTestHelper helper) {
        var owner = build(helper, false);
        helper.runAfterDelay(2, () -> {
            settle(helper, owner);
            var source = RecipeExecutionTicket.capture(owner).orElseThrow().forRecipeHatches(Set.of());
            var empty = BufferedRecipeResources.HEAT.inputs(source, new BufferedAmountRecipeData(7, 0));
            acrossTicks(helper, empty, 100, status -> {
                helper.assertTrue(
                        status == RecipeResourcePlanning.Status.REJECTED,
                        "One-work visits must finish a stable 65-buffer miss without resetting on every tick");
                empty.close();
                var retry = BufferedRecipeResources.HEAT.inputs(source, new BufferedAmountRecipeData(7, 0));
                helper.assertTrue(
                        retry.advance(8).status() == RecipeResourcePlanning.Status.PENDING,
                        "Capture the first zero buffer and leave the remaining candidates pending");
                helper.runAfterDelay(1, () -> {
                    var first = firstCandidate(source, false);
                    helper.assertValueEqual(
                            first.recipeBuffer().receive(7, false),
                            7L,
                            "Replenish only the already observed zero candidate");
                    acrossTicks(helper, retry, 100, result -> {
                        helper.assertTrue(
                                result == RecipeResourcePlanning.Status.READY && first.recipeBuffer().stored() == 7,
                                "A replenished earlier candidate must become READY without a stale insufficient result or debit");
                        retry.close();
                        helper.succeed();
                    });
                });
            });
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 140)
    public static void exhaustedScanDrainsAllQueuedChangesBeforeRejecting(GameTestHelper helper) {
        var owner = build(helper, false);
        helper.runAfterDelay(2, () -> {
            settle(helper, owner);
            helper.assertTrue(
                    MachineRecipeService.catalogFor(owner)
                            .filter(catalog -> catalog.isCurrent() && catalog.machineId().equals(MACHINE)).isPresent(),
                    "Cold startup must publish the current machine recipe catalog");
            var source = RecipeExecutionTicket.capture(owner).orElseThrow().forRecipeHatches(Set.of());
            var inputs = hatches(source, false);
            var plan = BufferedRecipeResources.HEAT.inputs(source, new BufferedAmountRecipeData(10, 0));
            // Aggregate one claim, initialize the block/position cursors, capture all
            // zero buffers and finish enumeration without making the final miss decision.
            helper.assertTrue(
                    plan.advance(inputs.size() + 4).status() == RecipeResourcePlanning.Status.PENDING,
                    "Yield immediately after exhausting the zero-buffer scan");
            helper.assertValueEqual(
                    inputs.get(0).recipeBuffer().receive(1, false),
                    1L,
                    "Queue a still-insufficient first update");
            helper.assertValueEqual(
                    inputs.get(1).recipeBuffer().receive(10, false),
                    10L,
                    "Queue enough stock in a later update");

            var progress = plan.advance(1);
            helper.assertTrue(
                    progress.workUsed() == 1 && progress.status() == RecipeResourcePlanning.Status.PENDING,
                    "The first dirty observation cannot reject while a later notification is pending");
            finish(helper, plan);
            var participant = plan.prepared(source);
            helper.assertTrue(
                    participant != null && participant.current() && total(inputs) == 11,
                    "All queued changes must contribute before rejecting, without paying during planning");
            participant.acquire();
            participant.resolve(true);
            participant.publish();
            helper.assertTrue(total(inputs) == 1, "The recovered selection must debit exactly the demand once");
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 140)
    public static void zeroOutputSpaceIsReobservedAndClosingPlanKeepsBoundWitness(GameTestHelper helper) {
        var owner = build(helper, true);
        helper.runAfterDelay(2, () -> {
            settle(helper, owner);
            var source = RecipeExecutionTicket.capture(owner).orElseThrow().forRecipeHatches(Set.of());
            var outputs = hatches(source, true);
            for (var hatch : outputs) {
                try (var lease = hatch.recipeBuffer().acquire()) {
                    helper.assertTrue(lease.insertExact(hatch.recipeBuffer().capacity()), "Fill each real output buffer");
                    lease.resolve(true);
                }
            }
            var plan = (RecipeResourceExecution.Output) BufferedRecipeResources.HEAT
                    .outputs(source, new BufferedAmountRecipeData(0, 7));
            helper.assertTrue(
                    plan.advance(8).status() == RecipeResourcePlanning.Status.PENDING,
                    "The first full output must be observed before the owner yields");
            helper.runAfterDelay(1, () -> {
                var first = firstCandidate(source, true);
                try (var lease = first.recipeBuffer().acquire()) {
                    helper.assertTrue(lease.extractExternalExact(7), "Free only an already observed output");
                    lease.resolve(true);
                }
                long before = total(outputs);
                acrossTicks(helper, plan, 100, status -> {
                    helper.assertTrue(
                            status == RecipeResourcePlanning.Status.READY,
                            "Recovered output space must not retain the earlier full-buffer miss");
                    var fresh = source.refreshForPreparation().orElseThrow();
                    var participant = plan.prepared(fresh);
                    helper.assertTrue(participant != null && participant.current(), "Bind the recovered output witness");
                    plan.close();
                    helper.assertTrue(
                            participant.current(),
                            "Closing planning cannot erase an already bound participant's changes");
                    participant.acquire();
                    participant.resolve(false);
                    helper.assertTrue(
                            total(outputs) == before,
                            "The participant's independent immutable changes still roll back after planning closes");
                    helper.succeed();
                });
            });
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 140)
    public static void transferAllowanceRecoveryInvalidatesOnlyTheLimitedObservations(GameTestHelper helper) {
        var owner = build(helper, false);
        helper.runAfterDelay(2, () -> {
            settle(helper, owner);
            var source = RecipeExecutionTicket.capture(owner).orElseThrow().forRecipeHatches(Set.of());
            var input = firstCandidate(source, false);
            var output = firstCandidate(source, true);
            var outputs = hatches(source, true);
            helper.assertValueEqual(
                    input.recipeBuffer().receive(input.recipeBuffer().capacity(), false),
                    input.recipeBuffer().capacity(),
                    "Fill one input before its turnover tick");
            helper.runAfterDelay(1, () -> {
                try (var lease = input.recipeBuffer().acquire()) {
                    helper.assertTrue(
                            lease.extractExact(input.recipeBuffer().capacity()) && lease.receiveExternalExact(input.recipeBuffer().capacity()),
                            "Restore input stock while exhausting its extraction allowance");
                    lease.resolve(true);
                }
                try (var lease = output.recipeBuffer().acquire()) {
                    helper.assertTrue(
                            lease.insertExact(output.recipeBuffer().capacity()) && lease.extractExternalExact(output.recipeBuffer().capacity()),
                            "Restore output space while exhausting its insertion allowance");
                    lease.resolve(true);
                }
                // Fill neighbors only after this turnover: native heat conduction during
                // the preceding tick would otherwise prefill the endpoint under test.
                for (var hatch : outputs) {
                    if (hatch != output) {
                        try (var lease = hatch.recipeBuffer().acquire()) {
                            helper
                                    .assertTrue(lease.insertExact(hatch.recipeBuffer().capacity()), "Block the other output candidates");
                            lease.resolve(true);
                        }
                    }
                }
                helper.assertTrue(
                        input.recipeBuffer().available() == 0 && output.recipeBuffer().space() == 0,
                        "Both observations must be limited by this tick's allowance, rather than stock or physical room");
                var debit = BufferedRecipeResources.HEAT.inputs(source, new BufferedAmountRecipeData(7, 0));
                var credit = BufferedRecipeResources.HEAT.outputs(source, new BufferedAmountRecipeData(0, 7));
                helper.assertTrue(
                        debit.advance(8).status() == RecipeResourcePlanning.Status.PENDING && credit.advance(8).status() == RecipeResourcePlanning.Status.PENDING,
                        "Capture zero allowances before crossing the tick boundary");
                helper.runAfterDelay(1, () -> {
                    helper.assertTrue(
                            input.recipeBuffer().available() > 0 && output.recipeBuffer().space() > 0,
                            "The actual input and output transfer allowances must recover on the following tick");
                    long beforeInput = input.recipeBuffer().stored();
                    long beforeOutput = output.recipeBuffer().stored();
                    finish(helper, debit);
                    finish(helper, credit);
                    helper.assertTrue(
                            input.recipeBuffer().stored() == beforeInput && output.recipeBuffer().stored() == beforeOutput,
                            "Observing natural allowance recovery never pays either side");
                    debit.close();
                    credit.close();
                    helper.succeed();
                });
            });
        });
    }

    private static PreparedRecipeStart frozen(GameTestHelper helper, RecipeExecutionTicket ticket, long input, long output) {
        var declaration = JsonParser.parseString("""
                {"machine":"mmcece:test_buffered_planning","duration":40,"inputs":[],"outputs":[]}
                """).getAsJsonObject();
        // A full recipe has both sides even when this test commits only its start or
        // finish phase.
        declaration.addProperty("heat_input", Math.max(1, input));
        declaration.addProperty("heat_output", Math.max(1, output));
        var recipe = MachineRecipeCompiler
                .compile(RecipeTestDefinitions.decode(declaration, helper.getLevel().registryAccess()));
        return FrozenRecipeFactory.prepare(
                ResourceLocation.parse("mmcece:buffered_planning"),
                recipe,
                ticket.definitionEpoch(),
                helper.getLevel().registryAccess(),
                ticket.hatches(),
                helper.getLevel().getGameTime(),
                UpgradeSnapshot.identity(0),
                InputGroup.SHARED,
                1,
                Map.of(),
                null);
    }

    private static StructureService.StructureSubject build(GameTestHelper helper, boolean factory) {
        helper.assertTrue(Mods.MEKANISM.isLoaded(), "The buffered integration fixture requires real Mekanism hatches");
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                factory ? FactoryControllerBlock.withOrientation(
                        MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                        MachineOrientation.IDENTITY) :
                        MachineControllerBlock
                                .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        for (int index = 0; index < 65; index++) {
            int x = index % 13 - 6;
            int z = index / 13 + 1;
            level.setBlockAndUpdate(origin.offset(x, 0, z), MachineRegistries.HEAT_INPUT.get().defaultBlockState());
            level.setBlockAndUpdate(origin.offset(x, 2, z), MachineRegistries.HEAT_OUTPUT.get().defaultBlockState());
        }
        var owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
        if (owner instanceof FactoryControllerBlockEntity controller) {
            controller.bindMachine(MACHINE);
        } else {
            ((MachineControllerBlockEntity) owner).bindMachine(MACHINE);
        }
        settle(helper, owner);
        return owner;
    }

    private static void settle(GameTestHelper helper, StructureService.StructureSubject owner) {
        for (int visit = 0; visit < 400; visit++) {
            var registration = owner.structureRegistration();
            if (registration != null && registration.canCommit(helper.getLevel())) {
                return;
            }
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
        }
        helper.fail("The 130-buffer fixture did not become structurally ready");
    }

    private static List<RecipeBufferComponent.Host> hatches(RecipeExecutionTicket ticket, boolean output) {
        var block = (output ? MachineRegistries.HEAT_OUTPUT : MachineRegistries.HEAT_INPUT).get();
        return ticket.componentPositions(block).stream()
                .map(position -> (RecipeBufferComponent.Host) ticket.level().getBlockEntity(position)).toList();
    }

    private static RecipeBufferComponent.Host firstCandidate(RecipeExecutionTicket ticket, boolean output) {
        var block = (output ? MachineRegistries.HEAT_OUTPUT : MachineRegistries.HEAT_INPUT).get();
        return (RecipeBufferComponent.Host) ticket.level()
                .getBlockEntity(ticket.indexedComponentCandidates(block).next().orElseThrow());
    }

    private static void acrossTicks(GameTestHelper helper, RecipeResourcePlanning plan, int remaining, Consumer<RecipeResourcePlanning.Status> complete) {
        helper.assertTrue(remaining > 0, "Buffered planning did not finish its retained one-work cursor");
        var progress = plan.advance(1);
        helper.assertTrue(progress.workUsed() <= 1, "A real tick exceeded the shared one-work owner budget");
        if (progress.status() == RecipeResourcePlanning.Status.PENDING) {
            helper.runAfterDelay(1, () -> acrossTicks(helper, plan, remaining - 1, complete));
        } else {
            complete.accept(progress.status());
        }
    }

    private static long total(List<RecipeBufferComponent.Host> hatches) {
        return hatches.stream().mapToLong(hatch -> hatch.recipeBuffer().stored()).sum();
    }

    private static void finish(GameTestHelper helper, RecipeResourcePlanning plan) {
        int visits = 0;
        while (plan.status() == RecipeResourcePlanning.Status.PENDING && visits++ < 1024) {
            helper.assertTrue(plan.advance(1).workUsed() <= 1, "Buffered allocation exceeded the shared one-work budget");
        }
        helper.assertTrue(plan.status() == RecipeResourcePlanning.Status.READY, "Buffered allocation did not finish");
    }

    private static void cannotAcquire(GameTestHelper helper, PreparedRecipeResource participant) {
        boolean rejected = false;
        try {
            participant.acquire();
        } catch (IllegalStateException expected) {
            rejected = true;
        }
        helper.assertTrue(rejected, "A stale or resolved buffered participant acquired twice");
    }

    private BufferedPlanningGameTests() {}
}
