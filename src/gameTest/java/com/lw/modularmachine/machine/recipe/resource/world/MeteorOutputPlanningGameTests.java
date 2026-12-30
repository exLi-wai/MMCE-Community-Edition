package com.lw.modularmachine.machine.recipe.resource.world;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.MeteorRecipeData;
import com.lw.modularmachine.api.recipe.MeteorRecipeData.Launch;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.blockentity.neovitae.MeteorHatchBlockEntity;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.MeteorRunFixtures;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.breakinblocks.neovitae.common.entity.projectile.EntityMeteor;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@GameTestHolder("mmcece_i5_meteor_budget")
@PrefixGameTestTemplate(false)
public final class MeteorOutputPlanningGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_meteor_budgeted_output");
    private static final ResourceLocation CATALYST = ResourceLocation.withDefaultNamespace("iron_block");

    private MeteorOutputPlanningGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void slicedActualOutputsBindAcrossTicksRollbackAndLaunchOncePerHatch(GameTestHelper helper) {
        if (Mods.NEO_VITAE.isLoaded()) {
            Scenario.slicedFinish(helper);
        } else {
            helper.succeed();
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void factoryReadyWitnessRejectsActualHatchReplacement(GameTestHelper helper) {
        if (Mods.NEO_VITAE.isLoaded()) {
            Scenario.replacement(helper);
        } else {
            helper.succeed();
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void outputAdmissionScalesAndCapsLaunchCountsWithinTheOwnerBudget(GameTestHelper helper) {
        if (Mods.NEO_VITAE.isLoaded()) {
            Scenario.admission(helper);
        } else {
            helper.succeed();
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void aVisitedUnavailableEndpointCannotLeaveAStaleNegativeProof(GameTestHelper helper) {
        if (!Mods.NEO_VITAE.isLoaded()) {
            helper.fail("This scenario requires the actual Neo Vitae meteor hatch");
            return;
        }
        var fixture = Scenario.build(helper, false);
        var source = Scenario.capture(helper, fixture.owner());
        var first = fixture.first().acquire(CATALYST);
        var second = fixture.second().acquire(CATALYST);
        var planning = MeteorExecution.plan(source, List.of(new Launch(CATALYST, 1)));
        boolean released = false;
        try {
            // One declaration, aggregation end, then both unavailable physical hatches.
            for (int step = 0; step < 4; step++) {
                var progress = planning.advance(1);
                helper.assertTrue(
                        progress.workUsed() == 1 && progress.status() == RecipeResourcePlanning.Status.PENDING,
                        "Unavailable candidate capture must remain a detached partial proof");
            }
            first.resolve(false);
            second.resolve(false);
            released = true;
            Scenario.finish(helper, planning, fixture);
            var prepared = planning.prepared(source);
            helper.assertTrue(
                    prepared != null && prepared.current(),
                    "Restored readiness was cached as an old negative result");
            planning.close();
            helper.assertTrue(prepared.current(), "Closing detached observations revoked the copied participant witness");
            prepared.acquire();
            prepared.resolve(false);
            Scenario.assertNoLaunches(helper, fixture);
            helper.succeed();
        } finally {
            planning.close();
            if (!released) {
                first.resolve(false);
                second.resolve(false);
            }
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void unrelatedWorldRevisionDoesNotStarveAColumnSelection(GameTestHelper helper) {
        if (!Mods.NEO_VITAE.isLoaded()) {
            helper.succeed();
            return;
        }
        var fixture = Scenario.build(helper, false);
        var source = Scenario.capture(helper, fixture.owner());
        var planning = MeteorExecution.plan(source, List.of(new Launch(CATALYST, 1)));
        var noise = helper.absolutePos(new BlockPos(14, 1, 14));
        try {
            for (int visit = 0; visit < 32 && planning.status() == RecipeResourcePlanning.Status.PENDING; visit++) {
                helper.getLevel().setBlockAndUpdate(
                        noise,
                        visit % 2 == 0 ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState());
                var progress = planning.advance(1);
                helper.assertTrue(
                        progress.workUsed() == 1 && (planning.status() == RecipeResourcePlanning.Status.PENDING || planning.status() == RecipeResourcePlanning.Status.READY),
                        "Meteor selection exceeded its one-work owner slice");
            }
            helper.assertTrue(
                    planning.status() == RecipeResourcePlanning.Status.READY,
                    "Unrelated world revisions starved the meteor column scan");
            helper.assertTrue(
                    planning.searchCurrent(source) && planning.searchCurrent(source),
                    "Read-only checks consumed the reusable meteor placement witness");
            var participant = planning.prepared(source);
            helper.assertTrue(
                    participant != null && participant.current(),
                    "The noise column invalidated the real meteor witness");
            participant.acquire();
            participant.resolve(false);
            helper.succeed();
        } finally {
            planning.close();
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void clearingAVisitedMeteorColumnRestartsItsNegativeReadiness(GameTestHelper helper) {
        if (!Mods.NEO_VITAE.isLoaded()) {
            helper.succeed();
            return;
        }
        var fixture = Scenario.build(helper, false);
        var source = Scenario.capture(helper, fixture.owner());
        var positions = source.indexedComponentCandidates(MachineRegistries.METEOR_OUTPUT.get());
        var first = positions.next().orElseThrow();
        var second = positions.next().orElseThrow();
        var firstHatch = (MeteorHatch) helper.getLevel().getBlockEntity(first);
        helper.assertTrue(firstHatch.available(CATALYST), "The column fixture must start with a ready physical hatch");
        helper.getLevel().setBlockAndUpdate(first.above(2), Blocks.STONE.defaultBlockState());
        helper.getLevel().setBlockAndUpdate(first.above(4), Blocks.STONE.defaultBlockState());
        helper.assertTrue(!firstHatch.available(CATALYST), "Both fixture obstructions must block the actual target column");
        var reserved = ((MeteorHatch) helper.getLevel().getBlockEntity(second)).acquire(CATALYST);
        var planning = MeteorExecution.plan(source, List.of(new Launch(CATALYST, 1)));
        try {
            helper.assertTrue(
                    planning.advance(3).status() == RecipeResourcePlanning.Status.PENDING,
                    "The blocked first column should have been visited before yielding");
            helper.getLevel().setBlockAndUpdate(first.above(4), Blocks.AIR.defaultBlockState());
            helper.getLevel().setBlockAndUpdate(first.above(2), Blocks.AIR.defaultBlockState());
            helper.assertTrue(
                    firstHatch.available(CATALYST),
                    "The visited physical hatch must be ready after clearing its target column");
            Scenario.finish(helper, planning, fixture);
            var participant = planning.prepared(source);
            helper.assertTrue(
                    participant != null && participant.current(),
                    "Clearing the actual obstructions did not invalidate the earlier column miss");
            planning.close();
            helper.getLevel().setBlockAndUpdate(first.above(2), Blocks.STONE.defaultBlockState());
            helper.getLevel().setBlockAndUpdate(first.above(4), Blocks.STONE.defaultBlockState());
            helper.assertTrue(!participant.current(), "A READY witness ignored its newly blocked real column");
            Scenario.assertCannotAcquire(helper, participant);
            participant.resolve(false);
            Scenario.assertNoLaunches(helper, fixture);
            helper.succeed();
        } finally {
            planning.close();
            reserved.resolve(false);
        }
    }

    private static final class Scenario {

        private Scenario() {}

        private static void slicedFinish(GameTestHelper helper) {
            var fixture = build(helper, false);
            helper.runAfterDelay(2, () -> {
                var source = capture(helper, fixture.owner());
                var planning = MeteorExecution.plan(source, List.of(new Launch(CATALYST, 2)));
                assertPending(helper, planning, source, fixture, 0);
                assertPending(helper, planning, source, fixture, 1);
                helper.runAfterDelay(1, () -> {
                    var fresh = source.refreshForPreparation().orElseThrow();
                    finish(helper, planning, fixture);
                    helper.assertTrue(planning.prepared(source) == null, "The original tick retained meteor commit authority");
                    var rollback = planning.prepared(fresh);
                    helper
                            .assertTrue(rollback != null && rollback.current(), "Sliced actual launch witnesses did not bind fresh");
                    rollback.acquire();
                    assertNoLaunches(helper, fixture);
                    rollback.resolve(false);
                    assertNoLaunches(helper, fixture);

                    var runs = new ArrayList<FrozenRecipeRun>();
                    for (int index = 0; index < 2; index++) {
                        runs.add(MeteorRunFixtures.prepare(fresh, index));
                    }
                    var outputs = RecipeResourceExecutionRegistry.prepareOutputs(fresh, runs);
                    helper.assertTrue(
                            outputs.advance(0).status() == RecipePlanner.Status.BUDGET_EXHAUSTED,
                            "Zero owner budget completed actual meteor finish preparation");
                    // Registry declaration capture now shares these slices with the
                    // resource planner; the old 32 visits only funded the latter.
                    int visits = 0;
                    for (; visits < 1024 && outputs.status() == RecipePlanner.Status.BUDGET_EXHAUSTED; visits++) {
                        var progress = outputs.advance(1);
                        helper.assertTrue(progress.workUsed() == 1, "Registry finish exceeded or failed to use its one-work slice");
                        assertNoLaunches(helper, fixture);
                    }
                    helper.assertTrue(
                            outputs.status() == RecipePlanner.Status.SELECTED,
                            "Registry meteor finish did not become ready after " + visits + " slices: " + outputs.status());
                    var committed = outputs.prepared(fresh);
                    committed.acquire();
                    committed.resolve(true);
                    committed.publish();
                    assertCannotAcquire(helper, committed);
                    var registries = helper.getLevel().registryAccess();
                    var first = fixture.first().saveWithoutMetadata(registries).getCompound("meteor_launch").getUUID("id");
                    var second = fixture.second().saveWithoutMetadata(registries).getCompound("meteor_launch").getUUID("id");
                    helper.assertTrue(!first.equals(second), "Two physical launch slots shared one launch identity");
                    helper.getLevel().setBlockAndUpdate(fixture.first().getBlockPos(), Blocks.AIR.defaultBlockState());
                    helper.getLevel().setBlockAndUpdate(fixture.second().getBlockPos(), Blocks.AIR.defaultBlockState());
                    helper.succeedWhen(() -> {
                        var firstMeteor = helper.getLevel().getEntity(first);
                        var secondMeteor = helper.getLevel().getEntity(second);
                        helper.assertTrue(
                                firstMeteor instanceof EntityMeteor && secondMeteor instanceof EntityMeteor,
                                "Committed launch slots did not each create their actual Neo Vitae meteor");
                        firstMeteor.discard();
                        secondMeteor.discard();
                    });
                });
            });
        }

        private static void replacement(GameTestHelper helper) {
            var fixture = build(helper, true);
            var source = capture(helper, fixture.owner());
            var planning = MeteorExecution.plan(source, List.of(new Launch(CATALYST, 1)));
            finish(helper, planning, fixture);
            var bound = planning.prepared(source);
            helper.assertTrue(bound != null && bound.current(), "Actual factory meteor output did not prepare");
            var position = fixture.first().getBlockPos();
            var replacement = MachineRegistries.METEOR_OUTPUT.entityType().create(position, fixture.first().getBlockState());
            helper.getLevel().removeBlockEntity(position);
            helper.getLevel().setBlockEntity(replacement);
            helper.assertTrue(
                    !bound.current() && planning.prepared(source) == null,
                    "A replacement actual hatch inherited an earlier launch witness");
            assertCannotAcquire(helper, bound);
            bound.resolve(false);
            helper.assertTrue(
                    replacement.available(CATALYST) && fixture.second().available(CATALYST),
                    "Stale binding substituted another hatch or left a reservation");
            assertNoLaunches(helper, fixture);
            helper.succeed();
        }

        private static void admission(GameTestHelper helper) {
            var fixture = build(helper, false);
            var source = capture(helper, fixture.owner());
            var resources = new RecipeResources(
                    List.of(
                            new RecipeResources.Entry<>(
                                    RecipeResourceDefinitions.METEOR,
                                    new MeteorRecipeData(Optional.of(new Launch(CATALYST, 1))))));
            var live = new ArrayList<RecipeResourceExecution.Output>();
            var admission = RecipeResourceExecutionRegistry.prepareOutputAdmission(source, resources, 2, live);
            helper.assertTrue(
                    admission.advance(0).workUsed() == 0 && live.isEmpty(),
                    "Zero budget constructed a meteor planner");
            finish(helper, admission, fixture);
            helper.assertTrue(
                    live.size() == 1 && live.getFirst().status() == RecipeResourcePlanning.Status.READY,
                    "Scaled registry admission did not retain its complete output witness");
            var rejected = RecipeResourceExecutionRegistry
                    .prepareOutputAdmission(source, resources, Launch.MAX_LAUNCHES + 1, null);
            for (int visit = 0; visit < 8 && rejected.status() == RecipeResourcePlanning.Status.PENDING; visit++) {
                var progress = rejected.advance(1);
                helper.assertTrue(progress.workUsed() <= 1, "Scaled launch limit exceeded the owner work budget");
            }
            helper.assertTrue(
                    rejected.status() == RecipeResourcePlanning.Status.REJECTED,
                    "Over-limit scaled launch count escaped its typed admission check");
            var summed = MeteorExecution
                    .plan(source, List.of(new Launch(CATALYST, Launch.MAX_LAUNCHES), new Launch(CATALYST, 1)));
            helper.assertTrue(
                    summed.advance(1).status() == RecipeResourcePlanning.Status.PENDING,
                    "One work inspected more than the first launch declaration");
            helper.assertTrue(
                    summed.advance(1).status() == RecipeResourcePlanning.Status.REJECTED,
                    "Budgeted aggregation did not reject the full launch count");
            assertNoLaunches(helper, fixture);
            helper.succeed();
        }

        private static Fixture build(GameTestHelper helper, boolean factory) {
            var level = helper.getLevel();
            var origin = helper.absolutePos(new BlockPos(7, 12, 6));
            level.setBlockAndUpdate(
                    origin,
                    factory ? FactoryControllerBlock.withOrientation(
                            MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                            MachineOrientation.IDENTITY) :
                            MachineControllerBlock.withOrientation(
                                    MachineRegistries.CONTROLLER.get().defaultBlockState(),
                                    MachineOrientation.IDENTITY));
            var first = origin.offset(-1, 0, 1);
            var second = origin.offset(1, 0, 1);
            level.setBlockAndUpdate(first, MachineRegistries.METEOR_OUTPUT.get().defaultBlockState());
            level.setBlockAndUpdate(second, MachineRegistries.METEOR_OUTPUT.get().defaultBlockState());
            var owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
            if (owner instanceof FactoryControllerBlockEntity controller) {
                controller.bindMachine(MACHINE);
            } else {
                ((MachineControllerBlockEntity) owner).bindMachine(MACHINE);
            }

            return new Fixture(
                    owner,
                    (MeteorHatchBlockEntity) level.getBlockEntity(first),
                    (MeteorHatchBlockEntity) level.getBlockEntity(second));
        }

        private static RecipeExecutionTicket capture(GameTestHelper helper, StructureService.StructureSubject owner) {
            for (int visit = 0; visit < 200; visit++) {
                StructureService.advance(helper.getLevel(), 512, 32, 50_000_000L);
                var capture = RecipeExecutionTicket.captureOutputs(owner);
                if (capture.isPresent()) {
                    return capture.orElseThrow();
                }
            }
            throw new IllegalStateException("The actual meteor output structure did not become ready");
        }

        private static void assertPending(GameTestHelper helper, RecipeResourceExecution.Output planning, RecipeExecutionTicket source, Fixture fixture, int budget) {
            var progress = planning.advance(budget);
            helper.assertTrue(
                    progress.workUsed() == budget && progress.status() == RecipeResourcePlanning.Status.PENDING,
                    "Partial meteor work did not retain its cursor");
            helper.assertTrue(planning.prepared(source) == null, "An incomplete meteor plan materialized a participant");
            assertNoLaunches(helper, fixture);
        }

        private static void finish(GameTestHelper helper, RecipeResourcePlanning planning, Fixture fixture) {
            for (int visit = 0; visit < 32 && planning.status() == RecipeResourcePlanning.Status.PENDING; visit++) {
                var progress = planning.advance(1);
                helper.assertTrue(progress.workUsed() <= 1, "Meteor preparation exceeded the shared owner work budget");
                assertNoLaunches(helper, fixture);
            }
            helper.assertTrue(
                    planning.status() == RecipeResourcePlanning.Status.READY,
                    "Meteor output did not finish planning");
        }

        private static void assertNoLaunches(GameTestHelper helper, Fixture fixture) {
            var registries = helper.getLevel().registryAccess();
            helper.assertTrue(
                    !fixture.first().saveWithoutMetadata(registries).contains("meteor_launch") && !fixture.second().saveWithoutMetadata(registries).contains("meteor_launch"),
                    "Read-only or rolled-back meteor planning installed a paid launch");
        }

        private static void assertCannotAcquire(GameTestHelper helper, PreparedRecipeResource participant) {
            boolean denied = false;
            try {
                participant.acquire();
            } catch (IllegalStateException stale) {
                denied = true;
            }
            helper.assertTrue(denied, "A stale or consumed meteor witness acquired launches again");
        }

        private record Fixture(
                               StructureService.StructureSubject owner,
                               MeteorHatchBlockEntity first,
                               MeteorHatchBlockEntity second) {}
    }
}
