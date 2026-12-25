package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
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
import java.util.UUID;

@GameTestHolder("mmcece_real_chemical_tick_pending")
@PrefixGameTestTemplate(false)
public final class ChemicalTickPendingRegistryGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_tick_pending_chemicals");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:chemical_tick_pending_registry");
    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("mekanism:hydrogen");

    private ChemicalTickPendingRegistryGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void chemicalTickPendingOutputPlanningResumesThroughTheResourceRegistry(GameTestHelper helper) {
        try {
            helper.assertTrue(
                    ChemicalPlatform.available() && ChemicalPlatform.contains(HYDROGEN),
                    "The concrete Chemical tick fixture requires Mekanism hydrogen");
            var owner = buildController(helper);
            var ticket = RecipeExecutionTicket.capture(owner).orElseThrow();
            var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                    {"machine":"mmcece:test_tick_pending_chemicals","duration":10,
                     "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                     "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                     "chemicals":{"per_tick_outputs":[{"chemical":"mekanism:hydrogen","amount":1}]}}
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
                    first.status() == RecipeResourceExecution.TickStatus.PENDING && first.resource() == RecipeResourceDefinitions.CHEMICAL && first.prepared() == null,
                    "A real Chemical tick output with more ports than one owner slice must remain pending without a participant");
            helper.assertTrue(totalChemical(owner) == 0, "Pending Chemical output planning changed a hatch");
            resumeUntilReady(helper, owner, run, 0);
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Chemical tick PENDING registry preparation: " + error);
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void chemicalTickProbabilityDrawsShareTheOwnerBudgetAndRemainFrozenAcrossVisits(GameTestHelper helper) {
        try {
            var owner = buildController(helper);
            var ticket = RecipeExecutionTicket.capture(owner).orElseThrow();
            int instances = 128;
            long seed = 918273;
            var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                    {"machine":"mmcece:test_tick_pending_chemicals","duration":10,"parallelized":true,"random_seed":918273,
                     "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                     "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                     "chemicals":{"per_tick_outputs":[{"chemical":"mekanism:hydrogen","amount":1,"chance":0.5}]}}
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
            var reference = new Random(seed ^ 0x67E95C90FD643253L ^ 0x9E3779B97F4A7C15L);
            long expected = 0;
            for (int draw = 0; draw < instances; draw++) {
                if (reference.nextDouble() < 0.5) {
                    expected++;
                }
            }
            helper.assertTrue(
                    expected > 0 && expected < instances && run.parallelInstances() == instances,
                    "The Chemical tick probability fixture did not freeze a distinguishable parallel sample");
            var first = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
            helper.assertTrue(
                    first.status() == RecipeResourceExecution.TickStatus.PENDING && first.prepared() == null,
                    "Chemical tick capture and 128 random draws bypassed the first owner work allowance");
            var sameTick = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
            helper.assertTrue(
                    sameTick.status() == RecipeResourceExecution.TickStatus.PENDING && sameTick.prepared() == null && totalChemical(owner) == 0,
                    "A second same-tick visit reopened the owner budget or wrote a sampled output");
            resumeProbability(helper, owner, run, expected, 0);
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Chemical tick probability capture setup: " + error);
        }
    }

    private static void resumeProbability(GameTestHelper helper, MachineControllerBlockEntity owner, FrozenRecipeRun run, long expected, int visits) {
        helper.runAfterDelay(1, () -> {
            try {
                var result = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
                helper.assertTrue(
                        totalChemical(owner) == 0 && run.progress() == 0 && owner.runningRecipe().isEmpty(),
                        "A partial Chemical probability cursor wrote output or advanced/installed its run");
                if (result.status() == RecipeResourceExecution.TickStatus.PENDING) {
                    helper.assertTrue(
                            result.prepared() == null && visits < 15,
                            "Chemical probability capture exceeded the existing 16-slice fixture bound or exposed a participant");
                    var repeat = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
                    helper.assertTrue(
                            repeat.status() == RecipeResourceExecution.TickStatus.PENDING && repeat.prepared() == null,
                            "Repeated same-tick probability preparation reopened shared work");
                    resumeProbability(helper, owner, run, expected, visits + 1);
                    return;
                }
                helper.assertTrue(
                        visits >= 2 && result.status() == RecipeResourceExecution.TickStatus.READY && result.prepared() != null && result.prepared().current(),
                        "Chemical probability capture did not retain its draw scope until a fresh READY witness");
                var payment = result.prepared();
                payment.acquire();
                payment.resolve(true);
                payment.publish();
                helper.assertTrue(
                        totalChemical(owner) == expected,
                        "Resumed Chemical probability output differs from the independent original Random sequence");
                boolean refused = false;
                try {
                    payment.acquire();
                } catch (IllegalStateException consumed) {
                    refused = true;
                }
                helper.assertTrue(refused, "A resolved Chemical probability participant acquired twice");
                helper.runAfterDelay(4, () -> {
                    helper.assertTrue(
                            totalChemical(owner) == expected && owner.runningRecipe().isEmpty(),
                            "A detached Chemical probability plan replayed output after its single commit");
                    helper.succeed();
                });
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Chemical tick probability continuation: " + error);
            }
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void chemicalTickPendingOutputPlanningRebindsAfterHatchReplacement(GameTestHelper helper) {
        try {
            helper.assertTrue(
                    ChemicalPlatform.available() && ChemicalPlatform.contains(HYDROGEN),
                    "The concrete Chemical tick fixture requires Mekanism hydrogen");
            var owner = buildController(helper);
            var ticket = RecipeExecutionTicket.capture(owner).orElseThrow();
            var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                    {"machine":"mmcece:test_tick_pending_chemicals","duration":10,
                     "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                     "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                     "chemicals":{"per_tick_outputs":[{"chemical":"mekanism:hydrogen","amount":1}]}}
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
                    "The replacement fixture did not enter real Chemical tick planning");
            var original = ticket.hatches().stream().filter(hatch -> hatch.kind() == HatchKind.CHEMICAL_OUTPUT).findFirst()
                    .orElseThrow();
            var level = helper.getLevel();
            var oldHatch = (MachineHatchBlockEntity) level.getBlockEntity(original.position());
            var oldRevision = ticket.structureRevision();
            long resourceRevision = oldHatch.resources().resourceRevision();
            level.removeBlockEntity(original.position());
            var replacement = MachineRegistries.HATCH_ENTITY.get().create(original.position(), oldHatch.getBlockState());
            level.setBlockEntity(replacement);
            helper.assertTrue(
                    level.getBlockEntity(original.position()) == replacement,
                    "Chemical output port was not replaced");

            helper.runAfterDelay(1, () -> {
                try {
                    for (int attempt = 0; attempt < 400 && !owner.canCommitProduction(); attempt++) {
                        StructureService.advance(level, 1024, 128, 50_000_000L);
                    }
                    helper.assertTrue(
                            owner.canCommitProduction(),
                            "The structure did not re-prove after Chemical port replacement");
                    var fresh = RecipeExecutionTicket.capture(owner).orElseThrow();
                    var current = fresh.hatches().stream()
                            .filter(hatch -> hatch.kind() == HatchKind.CHEMICAL_OUTPUT && hatch.position().equals(original.position()))
                            .findFirst().orElseThrow();
                    helper.assertTrue(
                            !original.physicalIdentity().equals(current.physicalIdentity()) && current.revision() == resourceRevision && fresh.structureRevision() != oldRevision,
                            "The replacement must preserve the empty tank image while changing physical and structure identity");
                    var resumed = RecipeResourceExecutionRegistry.prepareTick(owner, List.of(run));
                    helper.assertTrue(
                            resumed.status() == RecipeResourceExecution.TickStatus.PENDING && resumed.prepared() == null,
                            "A pending Chemical layout crossed a replaced output port instead of starting a fresh plan");
                    helper.assertTrue(totalChemical(owner) == 0, "Chemical replacement or fresh planning wrote output early");
                    resumeUntilReady(helper, owner, run, 0);
                } catch (RuntimeException | AssertionError error) {
                    helper.fail("Chemical tick PENDING replacement rebind: " + error);
                }
            });
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Chemical tick PENDING replacement preparation: " + error);
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 120)
    public static void ordinaryControllerKeepsChemicalTickAtomicWhilePlanning(GameTestHelper helper) {
        try {
            helper.assertTrue(
                    ChemicalPlatform.available() && ChemicalPlatform.contains(HYDROGEN),
                    "The concrete Chemical tick fixture requires Mekanism hydrogen");
            var owner = buildController(helper);
            helper.runAfterDelay(2, () -> {
                try {
                    var ticket = RecipeExecutionTicket.capture(owner).orElseThrow();
                    var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                            {"machine":"mmcece:test_tick_pending_chemicals","duration":100,
                             "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                             "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                             "energy_per_tick":3,
                             "chemicals":{"per_tick_outputs":[{"chemical":"mekanism:hydrogen","amount":1}]}}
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
                            "Could not seed the exact Chemical per-tick FE requirement");
                    var saved = new CompoundTag();
                    saved.put("run", run.save());
                    owner.runState().load(saved, helper.getLevel().registryAccess());
                    helper.assertTrue(
                            owner.runningRecipe().orElseThrow().runId().equals(run.runId()),
                            "The ordinary controller rejected its frozen Chemical paid run");
                    pollOrdinary(helper, owner, 0, run.runId());
                } catch (RuntimeException | AssertionError error) {
                    helper.fail("Ordinary Chemical PENDING setup failed: " + error);
                }
            });
        } catch (RuntimeException | AssertionError error) {
            helper.fail("Ordinary Chemical PENDING fixture failed: " + error);
        }
    }

    private static void pollOrdinary(GameTestHelper helper, MachineControllerBlockEntity owner, int observedPlanningTicks, UUID paidRunId) {
        var planningTicks = new int[] { observedPlanningTicks };
        helper.runAfterDelay(1, () -> {
            try {
                var run = owner.runningRecipe().orElseThrow();
                helper.assertTrue(
                        run.runId().equals(paidRunId) && run.progress() <= 1,
                        "The ordinary controller changed or advanced the Chemical paid run more than once");
                long energy = energyInput(helper, owner).resources().energy().stored();
                long hydrogen = totalChemical(owner);
                if (run.progress() == 0) {
                    helper
                            .assertTrue(energy == 3 && hydrogen == 0, "An uncommitted Chemical tick changed FE or its output hatch");
                    if (owner.recipeRunStatus() == RecipeRunStatus.RESOURCE_PLANNING) {
                        planningTicks[0]++;
                    }
                    helper.assertTrue(
                            planningTicks[0] < 80,
                            "Chemical output planning exceeded the bounded ordinary-controller poll count");
                    pollOrdinary(helper, owner, planningTicks[0], paidRunId);
                    return;
                }

                helper.assertTrue(
                        planningTicks[0] >= 1,
                        "The ordinary coordinator did not expose Chemical RESOURCE_PLANNING before commit");
                helper.assertTrue(energy == 0 && hydrogen == 1, "The ordinary Chemical/FE tick did not commit exactly once");
                helper.assertTrue(
                        run.progress() == 1 && run.lastProgressTick() <= helper.getLevel().getGameTime(),
                        "The ordinary Chemical paid run did not advance by exactly one committed tick");
                helper.succeed();
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Ordinary Chemical PENDING coordinator failed: " + error);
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
                            "The concrete Chemical adapter returned an incomplete READY result");
                    helper.assertTrue(totalChemical(owner) == 0, "A resumed plan wrote Chemical before transaction resolution");
                    helper.assertTrue(
                            resumed.prepared().current(),
                            "The resumed Chemical output did not bind to its current ticket");
                    resumed.prepared().acquire();
                    resumed.prepared().resolve(true);
                    resumed.prepared().publish();
                    helper.assertTrue(totalChemical(owner) == 1, "The resumed Chemical output did not commit exactly once");
                    helper.succeed();
                    return;
                }

                helper.assertTrue(
                        resumed.status() == RecipeResourceExecution.TickStatus.PENDING && resumed.resource() == RecipeResourceDefinitions.CHEMICAL && resumed.prepared() == null,
                        "The concrete Chemical adapter failed instead of retaining its pending output plan");
                helper.assertTrue(totalChemical(owner) == 0, "A pending Chemical continuation changed a hatch");
                if (visits >= 15) {
                    helper.fail("The concrete Chemical adapter did not finish its retained plan within 16 owner slices");
                    return;
                }
                resumeUntilReady(helper, owner, run, visits + 1);
            } catch (RuntimeException | AssertionError error) {
                helper.fail("Chemical tick PENDING registry resume: " + error);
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
                    MachineRegistries.HATCHES.get("chemical_output_hatch_normal").get().defaultBlockState());
        }
        var owner = (MachineControllerBlockEntity) level.getBlockEntity(origin);
        owner.bindMachine(MACHINE);
        for (int attempt = 0; attempt < 400 && !owner.canCommitProduction(); attempt++) {
            StructureService.advance(level, 1024, 128, 50_000_000L);
        }
        if (!owner.canCommitProduction()) {
            throw new IllegalStateException("The 65-hatch Chemical output fixture did not become production-ready");
        }

        return owner;
    }

    private static long totalChemical(MachineControllerBlockEntity owner) {
        return RecipeExecutionTicket.captureChemicalOutputs(owner).orElseThrow().hatches().stream()
                .filter(hatch -> hatch.kind() == HatchKind.CHEMICAL_OUTPUT).mapToLong(hatch -> hatch.chemical().amount()).sum();
    }

    private static MachineHatchBlockEntity energyInput(GameTestHelper helper, MachineControllerBlockEntity owner) {
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(owner.getBlockPos().offset(0, 1, 1));
    }
}
