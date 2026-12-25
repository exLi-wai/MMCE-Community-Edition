package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;
import com.lw.modularmachine.machine.factory.run.FactoryRunSetCodec;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setChemical;
import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Real factory tick input/output continuation with shared physical input
 * capacity.
 */
@GameTestHolder("mmcece_tick_input_budgeted")
@PrefixGameTestTemplate(false)
public final class TickInputBudgetGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_tick_input_budgeted");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_tick_input_budgeted");
    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("mekanism:hydrogen");
    private static final String THREAD = "tick_inputs";
    private static final int MAX_POLLS = 300;

    private TickInputBudgetGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void energyPlanningSkipsUnrelatedHatchesWithinOneTick(GameTestHelper helper) {
        var fixture = build(helper);
        var energy = fixture.energy().resources().energy();
        helper.assertTrue(energy.receiveEnergy(3, false) == 3, "Could not seed one FE payment");
        var ticket = RecipeExecutionTicket.capture(fixture.factory()).orElseThrow();
        var run = FrozenRecipeFactory.freeze(
                RECIPE,
                recipe(helper),
                ticket.definitionEpoch(),
                helper.getLevel().registryAccess(),
                ticket.hatches(),
                helper.getLevel().getGameTime());

        // The 260 fluid and chemical hatches alone exceed the shared tick budget.
        var result = EnergyTickPlanning.prepare(fixture.factory(), run, List.of(run));
        helper.assertTrue(!result.pending(), "Unrelated hatches consumed the FE planning budget");
        helper.assertTrue(
                result.inputStatus() == EnergyTickPlanning.InputStatus.READY && result.debits().size() == 1 && result.debits().getFirst().hatch().position().equals(fixture.energy().getBlockPos()) && result.debits().getFirst().amount() == 3,
                "Expected a single debit from the matched energy input");
        helper.assertTrue(energy.stored() == 3 && run.progress() == 0, "Planning alone paid or advanced the run");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void chemical_io_capture_retains_role_scoped_freshness_proofs(GameTestHelper helper) {
        try {
            helper.assertTrue(
                    ChemicalPlatform.available() && ChemicalPlatform.contains(HYDROGEN),
                    "The role-scoped Chemical capture fixture requires actual Mekanism hydrogen");
            var fixture = build(helper);
            var captured = RecipeExecutionTicket.captureChemicalIo(fixture.factory()).orElseThrow();
            helper.assertTrue(
                    captured.hatches().size() == 130 && captured.hatches().stream()
                            .allMatch(hatch -> hatch.kind() == HatchKind.CHEMICAL_INPUT || hatch.kind() == HatchKind.CHEMICAL_OUTPUT),
                    "One Chemical IO capture must include all 65 input and 65 output tanks without unrelated resource ports");
            var inputs = captured.forHatchKind(HatchKind.CHEMICAL_INPUT);
            var outputs = captured.forHatchKind(HatchKind.CHEMICAL_OUTPUT);
            helper.assertTrue(
                    inputs.hatches().size() == 65 && outputs.hatches().size() == 65 && RecipeCommitGuard.validate(inputs) && RecipeCommitGuard.validate(outputs),
                    "The two Chemical role views did not retain fresh role-specific authority");

            setChemical(fixture.chemicalsIn().getLast().resources(), new ChemicalStackData(HYDROGEN, 1));
            helper.assertTrue(
                    !RecipeCommitGuard.validate(inputs) && RecipeCommitGuard.validate(outputs),
                    "An input mutation must reject the Chemical input proof without invalidating the output proof");

            var refreshed = RecipeExecutionTicket.captureChemicalIo(fixture.factory()).orElseThrow();
            var freshInputs = refreshed.forHatchKind(HatchKind.CHEMICAL_INPUT);
            var freshOutputs = refreshed.forHatchKind(HatchKind.CHEMICAL_OUTPUT);
            helper.assertTrue(
                    RecipeCommitGuard.validate(freshInputs) && RecipeCommitGuard.validate(freshOutputs),
                    "A new Chemical IO capture did not bind both roles after the input mutation");
            setChemical(fixture.chemicalsOut().getLast().resources(), new ChemicalStackData(HYDROGEN, 2));
            helper.assertTrue(
                    RecipeCommitGuard.validate(freshInputs) && !RecipeCommitGuard.validate(freshOutputs),
                    "An output mutation must reject the Chemical output proof without invalidating the input proof");
            helper.succeed();
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Chemical IO role-scoped freshness proof: " + error);
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 400)
    public static void probabilistic_fluid_tick_rechecks_full_supply_before_exact_sample_payment(GameTestHelper helper) {
        try {
            var fixture = build(helper);
            var ticket = RecipeExecutionTicket.capture(fixture.factory()).orElseThrow();
            var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                    {"machine":"mmcece:test_tick_input_budgeted","duration":100,"parallelized":true,"random_seed":918273,
                     "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                     "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                     "fluid_per_tick_inputs":[{"id":"minecraft:water","amount":1,"chance":0.5}]}
                    """).getAsJsonObject(), helper.getLevel().registryAccess()));
            var run = FrozenRecipeFactory.prepare(
                    RECIPE,
                    recipe,
                    ticket.definitionEpoch(),
                    helper.getLevel().registryAccess(),
                    ticket.hatches(),
                    helper.getLevel().getGameTime(),
                    UpgradeSnapshot.identity(0),
                    InputGroup.SHARED,
                    128,
                    Map.of(),
                    null).run();
            var reference = new Random(918273 ^ 0x3E48F1FC41A27D63L);
            int expected = 0;
            for (int draw = 0; draw < 128; draw++) {
                if (reference.nextDouble() < 0.5) {
                    expected++;
                }
            }
            helper.assertTrue(expected > 0 && expected < 128, "The Fluid shortage fixture has no distinct sampled quantity");
            var input = fixture.fluidsIn().getLast();
            setFluid(input.resources(), new FluidStack(Fluids.WATER, expected));
            var first = RecipeResourceExecutionRegistry.prepareTick(fixture.factory(), List.of(run));
            helper.assertTrue(
                    first.status() == RecipeResourceExecution.TickStatus.PENDING && first.prepared() == null,
                    "The probability input capture bypassed the existing shared owner allowance");
            resumeProbabilityInput(helper, fixture, input, run, expected, false, 0);
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Fluid full/sample input setup: " + error);
        }
    }

    private static void resumeProbabilityInput(GameTestHelper helper, Fixture fixture, MachineHatchBlockEntity input, FrozenRecipeRun run, int sampled, boolean replenished, int visits) {
        helper.runAfterDelay(1, () -> {
            try {
                var result = RecipeResourceExecutionRegistry.prepareTick(fixture.factory(), List.of(run));
                helper.assertTrue(
                        fluidTotal(helper, fixture.fluidsIn()) == (replenished ? 128 : sampled) && fluidTotal(helper, fixture.fluidsOut()) == 0 && run.progress() == 0 && fixture.factory().runSet(THREAD).runs().isEmpty(),
                        "An unfinished probability input plan wrote Fluid or installed/advanced a run");
                if (result.status() == RecipeResourceExecution.TickStatus.PENDING) {
                    helper.assertTrue(
                            result.prepared() == null && visits < MAX_POLLS,
                            "The probability input cursor exceeded the original bounded continuation count");
                    var repeat = RecipeResourceExecutionRegistry.prepareTick(fixture.factory(), List.of(run));
                    helper.assertTrue(
                            repeat.status() == RecipeResourceExecution.TickStatus.PENDING && repeat.prepared() == null,
                            "A same-tick probability input visit reopened its owner work");
                    resumeProbabilityInput(helper, fixture, input, run, sampled, replenished, visits + 1);
                    return;
                }
                if (!replenished) {
                    helper.assertTrue(
                            result.status() == RecipeResourceExecution.TickStatus.INSUFFICIENT && result.prepared() == null,
                            "Only funding the sampled Fluid quantity incorrectly proved the complete demand");
                    helper.assertTrue(
                            RecipeResourceExecutionRegistry
                                    .stillUnavailable(fixture.factory(), List.of(run), RecipeResourceDefinitions.FLUID),
                            "Same-tick FailurePolicy recheck lost an unchanged completed Fluid shortage");
                    setFluid(input.resources(), new FluidStack(Fluids.WATER, 128));
                    helper.assertTrue(
                            !RecipeResourceExecutionRegistry
                                    .stillUnavailable(fixture.factory(), List.of(run), RecipeResourceDefinitions.FLUID),
                            "Replenishment retained the old same-tick shortage authorization");
                    resumeProbabilityInput(helper, fixture, input, run, sampled, true, visits + 1);
                    return;
                }
                helper.assertTrue(
                        result.status() == RecipeResourceExecution.TickStatus.READY && result.prepared() != null && result.prepared().current(),
                        "The funded Fluid probability input did not bind a fresh complete witness");
                var payment = result.prepared();
                payment.acquire();
                payment.resolve(true);
                payment.publish();
                helper.assertTrue(
                        fluidTotal(helper, fixture.fluidsIn()) == 128 - sampled,
                        "Fluid probability input did not debit the independent original Random sample exactly once");
                boolean rejected = false;
                try {
                    payment.acquire();
                } catch (IllegalStateException stale) {
                    rejected = true;
                }
                helper.assertTrue(
                        rejected && fluidTotal(helper, fixture.fluidsIn()) == 128 - sampled,
                        "The same probability input participant charged twice");
                helper.runAfterDelay(4, () -> {
                    helper.assertTrue(
                            fluidTotal(helper, fixture.fluidsIn()) == 128 - sampled && fluidTotal(helper, fixture.fluidsOut()) == 0,
                            "Fluid probability input replayed after its resolved transaction");
                    helper.succeed();
                });
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Fluid full/sample input continuation: " + error);
            }
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 400)
    public static void parallel_tick_combines_native_and_triggered_inputs_without_partial_payment(GameTestHelper helper) {
        try {
            helper.assertTrue(
                    ChemicalPlatform.available() && ChemicalPlatform.contains(HYDROGEN),
                    "The mixed-resource tick fixture requires actual Mekanism hydrogen");
            var fixture = build(helper);
            helper.runAfterDelay(2, () -> {
                try {
                    var fluidHatches = RecipeExecutionTicket.captureFluidInputs(fixture.factory()).orElseThrow().hatches().stream()
                            .filter(hatch -> hatch.kind() == HatchKind.FLUID_INPUT).toList();
                    var chemicalHatches = RecipeExecutionTicket.captureChemicalInputs(fixture.factory()).orElseThrow().hatches()
                            .stream().filter(hatch -> hatch.kind() == HatchKind.CHEMICAL_INPUT).toList();
                    helper.assertTrue(
                            fluidHatches.size() == 65 && chemicalHatches.size() == 65,
                            "The real capture did not contain all 65 input tanks per resource");
                    var lastFluid = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(fluidHatches.getLast().position());
                    var lastChemical = (MachineHatchBlockEntity) helper.getLevel()
                            .getBlockEntity(chemicalHatches.getLast().position());
                    setFluid(lastFluid.resources(), new FluidStack(Fluids.WATER, 3));
                    setChemical(lastChemical.resources(), new ChemicalStackData(HYDROGEN, 3));
                    helper.assertTrue(
                            fixture.energy().resources().energy().receiveEnergy(6, false) == 6,
                            "Could not seed exactly one combined paid tick's FE");
                    var ticket = RecipeExecutionTicket.capture(fixture.factory()).orElseThrow();
                    var recipe = recipe(helper);
                    var upgrades = new UpgradeSnapshot(0, 2, 1, 1, 1, 1, 1, 1);
                    long tick = helper.getLevel().getGameTime() - 1;
                    var first = FrozenRecipeFactory.freeze(
                            RECIPE,
                            recipe,
                            ticket.definitionEpoch(),
                            helper.getLevel().registryAccess(),
                            ticket.hatches(),
                            tick,
                            upgrades,
                            InputGroup.SHARED,
                            1,
                            Map.of());
                    var second = FrozenRecipeFactory.freeze(
                            RECIPE,
                            recipe,
                            ticket.definitionEpoch(),
                            helper.getLevel().registryAccess(),
                            ticket.hatches(),
                            tick,
                            upgrades,
                            InputGroup.SHARED,
                            1,
                            Map.of());
                    install(helper, fixture.factory(), first, second, upgrades);
                    var ids = fixture.factory().runSet(THREAD).runs().stream().map(FrozenRecipeRun::runId).toList();
                    helper.assertTrue(
                            ids.size() == 2 && !ids.getFirst().equals(ids.getLast()),
                            "The actual factory loader rejected or merged the two independent paid runs");
                    assertResources(helper, fixture, 3, 0, 6);
                    poll(helper, fixture, lastFluid, lastChemical, ids, false, 0, 0, 0);
                } catch (RuntimeException | AssertionError error) {
                    helper.fail("Mixed-resource tick setup failed: " + error);
                }
            });
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Mixed-resource tick fixture failed: " + error);
        }
    }

    private static void poll(GameTestHelper helper, Fixture fixture, MachineHatchBlockEntity lastFluid, MachineHatchBlockEntity lastChemical, List<UUID> ids, boolean replenished, int visits, int pendingBefore, int pendingAfter) {
        helper.runAfterDelay(1, () -> {
            try {
                var runs = fixture.factory().runSet(THREAD).runs();
                helper.assertTrue(
                        runs.size() == 2 && runs.stream().map(FrozenRecipeRun::runId).toList().equals(ids),
                        "Tick planning changed or lost one of the two paid run identities");
                int progress = runs.getFirst().progress();
                helper.assertTrue(
                        runs.stream().allMatch(run -> run.progress() == progress && !run.pendingOutput()),
                        "The paid runs progressed separately or unexpectedly reached final output");
                helper.assertTrue(progress <= 1, "One exact FE allocation advanced the paid batch more than once");
                if (progress == 1) {
                    helper.assertTrue(
                            replenished && pendingBefore > 0 && pendingAfter > 0,
                            "The real parallel coordinator did not expose planning before shortage and after replenishment");
                    assertResources(helper, fixture, 0, 2, 0);
                    verifyNoReplay(helper, fixture, ids, 0);
                    return;
                }

                assertResources(helper, fixture, replenished ? 4 : 3, 0, 6);
                var channel = fixture.factory().threadConfiguration().scheduler().channel(THREAD);
                boolean planning = channel.reason() == FactoryThreadState.Reason.RESOURCE_PLANNING;
                if (planning) {
                    helper.assertTrue(
                            channel.state() == FactoryThreadState.State.WAITING,
                            "RESOURCE_PLANNING did not expose the real factory thread as WAITING");
                }
                int before = pendingBefore + (!replenished && planning ? 1 : 0);
                int after = pendingAfter + (replenished && planning ? 1 : 0);
                boolean supplied = replenished;
                if (!replenished && (channel.reason() == FactoryThreadState.Reason.WAITING_FLUID || channel.reason() == FactoryThreadState.Reason.WAITING_CHEMICAL)) {
                    helper.assertTrue(
                            channel.state() == FactoryThreadState.State.WAITING && before > 0,
                            "The fixture did not first finish its bounded input proof before reporting actual shortage");
                    setFluid(lastFluid.resources(), new FluidStack(Fluids.WATER, 4));
                    setChemical(lastChemical.resources(), new ChemicalStackData(HYDROGEN, 4));
                    assertResources(helper, fixture, 4, 0, 6);
                    supplied = true;
                }
                helper.assertTrue(
                        visits < MAX_POLLS,
                        "The 260-hatch mixed-resource tick did not finish within the bounded poll count");
                poll(helper, fixture, lastFluid, lastChemical, ids, supplied, visits + 1, before, after);
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Mixed-resource parallel tick failed: " + error);
            }
        });
    }

    private static void verifyNoReplay(GameTestHelper helper, Fixture fixture, List<UUID> ids, int visits) {
        helper.runAfterDelay(1, () -> {
            try {
                var runs = fixture.factory().runSet(THREAD).runs();
                helper.assertTrue(
                        runs.size() == 2 && runs.stream().map(FrozenRecipeRun::runId).toList().equals(ids) && runs.stream().allMatch(run -> run.progress() == 1 && !run.pendingOutput()),
                        "The completed resource tick replayed or replaced one paid run");
                assertResources(helper, fixture, 0, 2, 0);
                if (visits < 3) {
                    verifyNoReplay(helper, fixture, ids, visits + 1);
                    return;
                }
                helper.succeed();
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Mixed-resource tick replay guard failed: " + error);
            }
        });
    }

    private static void assertResources(GameTestHelper helper, Fixture fixture, long inputs, long outputs, long energy) {
        helper.assertTrue(
                fixture.energy().resources().energy().stored() == energy,
                "The uncommitted/committed mixed-resource tick has an incorrect FE balance");
        helper.assertTrue(
                fluidTotal(helper, fixture.fluidsIn()) == inputs && chemicalTotal(helper, fixture.chemicalsIn()) == inputs,
                "Native plus triggered inputs were paid partially, reused, or charged more than once");
        helper.assertTrue(
                fluidTotal(helper, fixture.fluidsOut()) == outputs && chemicalTotal(helper, fixture.chemicalsOut()) == outputs,
                "The mixed-resource output was emitted before/after its batch commit incorrectly");
        for (int slot = 0; slot < fixture.items().resources().inventory().getSlots(); slot++) {
            helper.assertTrue(
                    fixture.items().resources().inventory().getStackInSlot(slot).isEmpty(),
                    "An incomplete run emitted its final item output");
        }
    }

    private static long fluidTotal(GameTestHelper helper, List<MachineHatchBlockEntity> hatches) {
        long amount = 0;
        for (var hatch : hatches) {
            var stack = hatch.resources().fluidTank().getFluid();
            helper.assertTrue(
                    stack.isEmpty() || stack.getFluid() == Fluids.WATER,
                    "The mixed-resource fixture observed an unexpected Fluid identity");
            amount += stack.getAmount();
        }
        return amount;
    }

    private static long chemicalTotal(GameTestHelper helper, List<MachineHatchBlockEntity> hatches) {
        long amount = 0;
        for (var hatch : hatches) {
            var stack = hatch.resources().chemicalTank().getStack();
            helper.assertTrue(
                    stack.isEmpty() || stack.chemical().equals(HYDROGEN),
                    "The mixed-resource fixture observed an unexpected Chemical identity");
            amount += stack.amount();
        }
        return amount;
    }

    private static MachineRecipe recipe(GameTestHelper helper) {
        var json = JsonParser.parseString("""
                {"machine":"mmcece:test_tick_input_budgeted","duration":100,"parallelized":true,
                 "failure_action":"still","energy_per_tick":3,
                 "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                 "fluid_per_tick_inputs":[{"id":"minecraft:water","amount":1}],
                 "fluid_per_tick_outputs":[{"id":"minecraft:water","amount":1}],
                 "chemicals":{"per_tick":[{"chemical":"mekanism:hydrogen","amount":1}],
                   "per_tick_outputs":[{"chemical":"mekanism:hydrogen","amount":1}]},
                 "triggered_resources":[
                   {"resource":"fluid","io":"input","tick":1,"amount":1,
                     "fluid":{"id":"minecraft:water","amount":1}},
                   {"resource":"chemical","io":"input","tick":1,"amount":1,"chemical":"mekanism:hydrogen"}]}
                """).getAsJsonObject();
        return MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(json, helper.getLevel().registryAccess()));
    }

    private static void install(GameTestHelper helper, FactoryControllerBlockEntity factory, FrozenRecipeRun first, FrozenRecipeRun second, UpgradeSnapshot upgrades) {
        factory.threadConfiguration().replaceThreads(
                List.of(
                        new FactoryThreadState(
                                THREAD,
                                MACHINE,
                                RECIPE,
                                true,
                                0,
                                2,
                                0,
                                FactoryThreadState.State.IDLE,
                                FactoryThreadState.Reason.NONE,
                                0,
                                upgrades)));
        var entry = new CompoundTag();
        entry.putString("thread", THREAD);
        entry.put("set", FactoryRunSetCodec.write(FactoryRunSet.ofRuns(List.of(first, second))));
        var entries = new ListTag();
        entries.add(entry);
        var saved = new CompoundTag();
        saved.put("runs", entries);
        factory.runState().load(saved, helper.getLevel().registryAccess());
    }

    private static Fixture build(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 3, 7));
        level.setBlockAndUpdate(
                origin,
                FactoryControllerBlock.withOrientation(
                        MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                        MachineOrientation.IDENTITY));
        level.setBlockAndUpdate(
                origin.offset(-1, 0, 0),
                MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(1, 0, 0),
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(0, 1, 1),
                MachineRegistries.HATCHES.get("energy_input_hatch_normal").get().defaultBlockState());
        var groups = new ArrayList<List<MachineHatchBlockEntity>>();
        var blocks = List.of(
                "fluid_input_hatch_normal",
                "chemical_input_hatch_normal",
                "fluid_output_hatch_normal",
                "chemical_output_hatch_normal");
        for (int layer = 0; layer < blocks.size(); layer++) {
            var hatches = new ArrayList<MachineHatchBlockEntity>();
            for (int index = 0; index < 65; index++) {
                var position = origin.offset(index % 11 - 5, layer, index / 11 + 2);
                level.setBlockAndUpdate(position, MachineRegistries.HATCHES.get(blocks.get(layer)).get().defaultBlockState());
                hatches.add((MachineHatchBlockEntity) level.getBlockEntity(position));
            }
            groups.add(List.copyOf(hatches));
        }
        var factory = (FactoryControllerBlockEntity) level.getBlockEntity(origin);
        factory.bindMachine(MACHINE);
        for (int attempt = 0; attempt < 800 && !factory.canCommitStructure(); attempt++) {
            StructureService.advance(level, 4096, 256, 50_000_000L);
        }
        helper.assertTrue(factory.canCommitStructure(), "The 260 typed hatches did not form the actual factory structure");
        var items = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(1, 0, 0));
        var energy = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(0, 1, 1));
        return new Fixture(factory, items, energy, groups.get(0), groups.get(1), groups.get(2), groups.get(3));
    }

    private record Fixture(
                           FactoryControllerBlockEntity factory,
                           MachineHatchBlockEntity items,
                           MachineHatchBlockEntity energy,
                           List<MachineHatchBlockEntity> fluidsIn,
                           List<MachineHatchBlockEntity> chemicalsIn,
                           List<MachineHatchBlockEntity> fluidsOut,
                           List<MachineHatchBlockEntity> chemicalsOut) {}
}
