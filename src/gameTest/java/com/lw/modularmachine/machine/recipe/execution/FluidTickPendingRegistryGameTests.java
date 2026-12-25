package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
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
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.List;
import java.util.Map;
import java.util.Random;

@GameTestHolder("mmcece_real_fluid_tick_pending")
@PrefixGameTestTemplate(false)
public final class FluidTickPendingRegistryGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_tick_pending_fluids");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:fluid_tick_pending_registry");

    private FluidTickPendingRegistryGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void fluidTickPendingOutputPlanningResumesThroughTheResourceRegistry(GameTestHelper helper) {
        try {
            var owner = buildController(helper);
            var ticket = RecipeExecutionTicket.capture(owner).orElseThrow();
            var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                    {"machine":"mmcece:test_tick_pending_fluids","duration":10,
                     "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                     "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                     "fluid_per_tick_outputs":[{"id":"minecraft:water","amount":1}]}
                    """).getAsJsonObject(), helper.getLevel().registryAccess()));
            var run = FrozenRecipeFactory.prepare(
                    RECIPE,
                    recipe,
                    0,
                    helper.getLevel().registryAccess(),
                    ticket.hatches(),
                    helper.getLevel().getGameTime(),
                    UpgradeSnapshot.identity(0),
                    InputGroup.SHARED,
                    1,
                    Map.of(),
                    null).run();

            var first = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
            helper.assertTrue(
                    first.status() == RecipeResourceExecution.TickStatus.PENDING && first.resource() == RecipeResourceDefinitions.FLUID && first.prepared() == null,
                    "A real fluid tick output with more ports than one owner slice must remain pending without a participant");
            helper.assertTrue(totalFluid(owner) == 0, "Pending output planning changed a fluid hatch");
            resumeUntilReady(helper, owner, run, 0);
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Fluid tick PENDING registry preparation: " + error);
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void fluidTickProbabilityDrawsShareTheOwnerBudgetAndRemainFrozenAcrossVisits(GameTestHelper helper) {
        try {
            var owner = buildController(helper);
            var ticket = RecipeExecutionTicket.capture(owner).orElseThrow();
            int instances = 128;
            long seed = 918273;
            var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                    {"machine":"mmcece:test_tick_pending_fluids","duration":10,"parallelized":true,"random_seed":918273,
                     "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                     "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                     "fluid_per_tick_outputs":[{"id":"minecraft:water","amount":1,"chance":0.5}]}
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
                    instances,
                    Map.of(),
                    null).run();
            var reference = new Random(seed ^ 0x1162BACE5D729FD1L);
            int expected = 0;
            for (int draw = 0; draw < instances; draw++) {
                if (reference.nextDouble() < 0.5) {
                    expected++;
                }
            }
            helper.assertTrue(
                    expected > 0 && expected < instances && run.parallelInstances() == instances,
                    "The Fluid probability fixture did not freeze a distinguishable parallel sample");
            var first = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
            helper.assertTrue(
                    first.status() == RecipeResourceExecution.TickStatus.PENDING && first.prepared() == null,
                    "Fluid capture and probability draws bypassed the first owner allowance");
            var repeat = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
            helper.assertTrue(
                    repeat.status() == RecipeResourceExecution.TickStatus.PENDING && repeat.prepared() == null && totalFluid(owner) == 0,
                    "The same-tick Fluid probability visit reopened work or wrote a partial output");
            resumeProbability(helper, owner, run, expected, 0);
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Fluid probability capture setup: " + error);
        }
    }

    private static void resumeProbability(GameTestHelper helper, MachineControllerBlockEntity owner, FrozenRecipeRun run, int expected, int visits) {
        helper.runAfterDelay(1, () -> {
            try {
                var result = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
                helper.assertTrue(
                        totalFluid(owner) == 0 && run.progress() == 0 && owner.runningRecipe().isEmpty(),
                        "A partial Fluid probability cursor wrote output or changed its run");
                if (result.status() == RecipeResourceExecution.TickStatus.PENDING) {
                    helper.assertTrue(
                            result.prepared() == null && visits < 15,
                            "Fluid probability capture exceeded the original 16-slice fixture bound");
                    var repeat = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
                    helper.assertTrue(
                            repeat.status() == RecipeResourceExecution.TickStatus.PENDING && repeat.prepared() == null,
                            "The pending same-tick Fluid visit reopened the shared owner work");
                    resumeProbability(helper, owner, run, expected, visits + 1);
                    return;
                }
                helper.assertTrue(
                        visits >= 2 && result.status() == RecipeResourceExecution.TickStatus.READY && result.prepared() != null && result.prepared().current(),
                        "Fluid probability capture did not retain its draws through fresh READY binding");
                var payment = result.prepared();
                payment.acquire();
                payment.resolve(true);
                payment.publish();
                helper.assertTrue(
                        totalFluid(owner) == expected,
                        "Fluid output differs from the independent original Random sequence");
                boolean rejected = false;
                try {
                    payment.acquire();
                } catch (IllegalStateException stale) {
                    rejected = true;
                }
                helper.assertTrue(
                        rejected && totalFluid(owner) == expected,
                        "The same Fluid probability participant committed twice");
                verifyProbabilityStable(helper, owner, expected, 0);
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Fluid probability capture resume: " + error);
            }
        });
    }

    private static void verifyProbabilityStable(GameTestHelper helper, MachineControllerBlockEntity owner, int expected, int visits) {
        helper.runAfterDelay(1, () -> {
            helper.assertTrue(
                    totalFluid(owner) == expected && owner.runningRecipe().isEmpty(),
                    "Fluid probability output replayed after commit");
            if (visits < 3) {
                verifyProbabilityStable(helper, owner, expected, visits + 1);
            } else {
                helper.succeed();
            }
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void fluidTickPendingOutputPlanningRebindsAfterHatchReplacement(GameTestHelper helper) {
        try {
            var owner = buildController(helper);
            var ticket = RecipeExecutionTicket.capture(owner).orElseThrow();
            var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                    {"machine":"mmcece:test_tick_pending_fluids","duration":10,
                     "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                     "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                     "fluid_per_tick_outputs":[{"id":"minecraft:water","amount":1}]}
                    """).getAsJsonObject(), helper.getLevel().registryAccess()));
            var run = FrozenRecipeFactory.prepare(
                    RECIPE,
                    recipe,
                    0,
                    helper.getLevel().registryAccess(),
                    ticket.hatches(),
                    helper.getLevel().getGameTime(),
                    UpgradeSnapshot.identity(0),
                    InputGroup.SHARED,
                    1,
                    Map.of(),
                    null).run();

            var first = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
            helper.assertTrue(
                    first.status() == RecipeResourceExecution.TickStatus.PENDING && first.prepared() == null,
                    "The replacement fixture did not enter real Fluid tick planning");
            var original = ticket.hatches().stream().filter(hatch -> hatch.kind() == HatchKind.FLUID_OUTPUT).findFirst()
                    .orElseThrow();
            var level = helper.getLevel();
            var oldHatch = (MachineHatchBlockEntity) level.getBlockEntity(original.position());
            var oldRevision = ticket.structureRevision();
            long resourceRevision = oldHatch.resources().resourceRevision();
            level.removeBlockEntity(original.position());
            var replacement = MachineRegistries.HATCH_ENTITY.get().create(original.position(), oldHatch.getBlockState());
            level.setBlockEntity(replacement);
            helper.assertTrue(level.getBlockEntity(original.position()) == replacement, "Fluid output port was not replaced");

            helper.runAfterDelay(1, () -> {
                try {
                    for (int attempt = 0; attempt < 400 && !owner.canCommitProduction(); attempt++) {
                        StructureService.advance(level, 1024, 128, 50_000_000L);
                    }
                    helper.assertTrue(owner.canCommitProduction(), "The structure did not re-prove after Fluid port replacement");
                    var fresh = RecipeExecutionTicket.capture(owner).orElseThrow();
                    var current = fresh.hatches().stream()
                            .filter(hatch -> hatch.kind() == HatchKind.FLUID_OUTPUT && hatch.position().equals(original.position()))
                            .findFirst().orElseThrow();
                    helper.assertTrue(
                            !original.physicalIdentity().equals(current.physicalIdentity()) && current.revision() == resourceRevision && fresh.structureRevision() != oldRevision,
                            "The replacement must preserve the empty tank image while changing physical and structure identity");
                    var resumed = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
                    helper.assertTrue(
                            resumed.status() == RecipeResourceExecution.TickStatus.PENDING && resumed.prepared() == null,
                            "A pending Fluid layout crossed a replaced output port instead of starting a fresh plan");
                    helper.assertTrue(totalFluid(owner) == 0, "Fluid replacement or fresh planning wrote output early");
                    resumeUntilReady(helper, owner, run, 0);
                } catch (RuntimeException | AssertionError error) {
                    helper.fail("Fluid tick PENDING replacement rebind: " + error);
                }
            });
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Fluid tick PENDING replacement preparation: " + error);
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void ordinaryControllerKeepsRunAtomicThroughFluidResourcePlanning(GameTestHelper helper) {
        try {
            var owner = buildController(helper);
            helper.runAfterDelay(2, () -> {
                try {
                    var ticket = RecipeExecutionTicket.capture(owner).orElseThrow();
                    var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                            {"machine":"mmcece:test_tick_pending_fluids","duration":100,
                             "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                             "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                             "energy_per_tick":3,
                             "fluid_per_tick_outputs":[{"id":"minecraft:water","amount":1}]}
                            """).getAsJsonObject(), helper.getLevel().registryAccess()));
                    var run = FrozenRecipeFactory.freeze(
                            RECIPE,
                            recipe,
                            ticket.definitionEpoch(),
                            helper.getLevel().registryAccess(),
                            ticket.hatches(),
                            helper.getLevel().getGameTime() - 1,
                            UpgradeSnapshot.identity(0));
                    var energy = energyInput(helper, owner);
                    helper.assertTrue(
                            energy.resources().energy().receiveEnergy(3, false) == 3,
                            "Could not seed the exact ordinary per-tick FE requirement");
                    var saved = new CompoundTag();
                    saved.put("run", run.save());
                    owner.runState().load(saved, helper.getLevel().registryAccess());
                    helper.assertTrue(
                            owner.runningRecipe().orElseThrow().runId().equals(run.runId()),
                            "The ordinary controller rejected its frozen paid-run fixture");
                    pollOrdinary(helper, owner, 0);
                } catch (RuntimeException | AssertionError error) {
                    helper.fail("Ordinary Fluid PENDING setup failed: " + error);
                }
            });
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Ordinary Fluid PENDING fixture failed: " + error);
        }
    }

    private static void pollOrdinary(GameTestHelper helper, MachineControllerBlockEntity owner, int observedPlanningTicks) {
        var planningTicks = new int[] { observedPlanningTicks };
        helper.runAfterDelay(1, () -> {
            try {
                var run = owner.runningRecipe().orElseThrow();
                helper.assertTrue(run.progress() <= 1, "Ordinary controller advanced more than once during Fluid planning");
                long energy = energyInput(helper, owner).resources().energy().stored();
                long water = totalFluid(owner);
                if (run.progress() == 0) {
                    helper.assertTrue(energy == 3 && water == 0, "An uncommitted ordinary tick changed FE or Fluid output");
                    if (owner.recipeRunStatus() == RecipeRunStatus.RESOURCE_PLANNING) {
                        planningTicks[0]++;
                    }
                    helper.assertTrue(
                            planningTicks[0] < 80,
                            "Ordinary Fluid output planning exceeded the bounded fixture poll count");
                    pollOrdinary(helper, owner, planningTicks[0]);
                    return;
                }

                helper.assertTrue(
                        planningTicks[0] >= 1,
                        "The ordinary coordinator did not expose RESOURCE_PLANNING before commit");
                helper.assertTrue(energy == 0 && water == 1, "The ordinary Fluid/FE tick did not commit exactly once");
                helper.assertTrue(
                        run.progress() == 1 && run.lastProgressTick() <= helper.getLevel().getGameTime(),
                        "The ordinary paid run did not advance by exactly one committed tick: progress=" + run
                                .progress() + ", lastProgressTick=" +
                                run
                                        .lastProgressTick() +
                                ", gameTime=" + helper.getLevel().getGameTime());
                helper.succeed();
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Ordinary Fluid PENDING coordinator failed: " + error);
            }
        });
    }

    private static void resumeUntilReady(GameTestHelper helper, MachineControllerBlockEntity owner, FrozenRecipeRun run, int visits) {
        helper.runAfterDelay(1, () -> {
            try {
                var resumed = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
                if (resumed.status() == RecipeResourceExecution.TickStatus.READY) {
                    helper.assertTrue(
                            resumed.resource() == null && resumed.prepared() != null && resumed.prepared().hasWork(),
                            "The concrete fluid adapter returned an incomplete READY result");
                    helper.assertTrue(totalFluid(owner) == 0, "A resumed plan wrote output before transaction resolution");
                    helper
                            .assertTrue(resumed.prepared().current(), "The resumed fluid output did not bind to its current ticket");
                    resumed.prepared().acquire();
                    resumed.prepared().resolve(true);
                    resumed.prepared().publish();
                    helper.assertTrue(totalFluid(owner) == 1, "The resumed fluid output did not commit exactly once");
                    helper.succeed();
                    return;
                }

                helper.assertTrue(
                        resumed.status() == RecipeResourceExecution.TickStatus.PENDING && resumed.resource() == RecipeResourceDefinitions.FLUID && resumed.prepared() == null,
                        "The concrete fluid adapter failed instead of retaining its pending output plan");
                helper.assertTrue(totalFluid(owner) == 0, "A pending continuation changed a fluid hatch");
                if (visits >= 15) {
                    helper.fail("The concrete fluid adapter did not finish its retained plan within 16 owner slices");
                    return;
                }
                resumeUntilReady(helper, owner, run, visits + 1);
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Fluid tick PENDING registry resume: " + error);
            }
        });
    }

    private static MachineControllerBlockEntity buildController(GameTestHelper helper) {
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
        level.setBlockAndUpdate(
                origin.offset(0, 1, 1),
                MachineRegistries.HATCHES.get("energy_input_hatch_normal").get().defaultBlockState());
        for (int index = 0; index < 65; index++) {
            int x = index % 11 - 5;
            int z = index / 11 + 2;
            level.setBlockAndUpdate(
                    origin.offset(x, 0, z),
                    MachineRegistries.HATCHES.get("fluid_output_hatch_normal").get().defaultBlockState());
        }
        var owner = (MachineControllerBlockEntity) level.getBlockEntity(origin);
        owner.bindMachine(MACHINE);
        for (int attempt = 0; attempt < 400 && !owner.canCommitProduction(); attempt++) {
            StructureService.advance(level, 1024, 128, 50_000_000L);
        }
        if (!owner.canCommitProduction()) {
            throw new IllegalStateException("The 65-hatch fluid output fixture did not become production-ready");
        }

        return owner;
    }

    private static long totalFluid(MachineControllerBlockEntity owner) {
        return RecipeExecutionTicket.capture(owner).orElseThrow().hatches().stream()
                .filter(hatch -> hatch.kind() == HatchKind.FLUID_OUTPUT).mapToLong(hatch -> hatch.fluid().getAmount()).sum();
    }

    private static MachineHatchBlockEntity energyInput(GameTestHelper helper, MachineControllerBlockEntity owner) {
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(owner.getBlockPos().offset(0, 1, 1));
    }
}
