package com.lw.modularmachine.machine.recipe.resource.keyed;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.blockentity.thaumaturge.EssentiaComponent;
import com.lw.modularmachine.blockentity.thaumaturge.PipeEssentiaHatch;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Real installed keyed hatches retain their witnesses across detached visits.
 */
@GameTestHolder("mmcece_keyed_preparation")
@PrefixGameTestTemplate(false)
public final class KeyedPreparationGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_keyed_preparation");
    private static final ResourceLocation AIR = ResourceLocation.parse("thaumaturge:aer");
    private static final Set<RequiredHatch> ROLES = Set.of(new RequiredHatch(HatchKind.ENERGY_INPUT, ""));

    private KeyedPreparationGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void keyed_component_positions_keep_budget_and_native_fallback_order(GameTestHelper helper) {
        if (!Mods.THAUMATURGE.isLoaded()) {
            helper.succeed();
            return;
        }
        var fixture = build(helper, false);
        helper.runAfterDelay(2, () -> {
            var source = capture(helper, fixture.owner());
            for (var blocks : List.of(
                    Set.of(MachineRegistries.ESSENTIA_INPUT.get(), MachineRegistries.ESSENTIA_OUTPUT.get()),
                    Set.of(MachineRegistries.HATCHES.get("energy_input_hatch_normal").get()))) {
                var expected = new ArrayList<BlockPos>();
                source.componentPositionCandidates(blocks).forEachRemaining(expected::add);
                var planning = source.planComponentPositions(blocks);
                helper.assertTrue(
                        planning.advance(0).workUsed() == 0 && planning.status() == RecipeResourcePlanning.Status.PENDING,
                        "Zero work eagerly expanded the physical component candidates");
                boolean hidden = false;
                try {
                    planning.hasNext();
                } catch (IllegalStateException incomplete) {
                    hidden = true;
                }
                helper.assertTrue(hidden, "An incomplete position plan exposed its partial ordering");
                for (int visit = 0; visit < 100 && planning.status() == RecipeResourcePlanning.Status.PENDING; visit++) {
                    helper.assertTrue(
                            planning.advance(1).workUsed() <= 1,
                            "Position collection exceeded the remaining owner slice");
                }
                helper.assertTrue(
                        planning.status() == RecipeResourcePlanning.Status.READY,
                        "The real indexed or native fallback position view did not complete");
                var actual = new ArrayList<BlockPos>();
                planning.forEachRemaining(actual::add);
                helper.assertTrue(
                        !actual.isEmpty() && actual.equals(expected),
                        "Budgeted component positions changed the original physical order or native fallback rule");
                planning.close();
                planning.close();
                helper.assertTrue(planning.advance(1).workUsed() == 0, "A closed component cursor resumed world reads");
            }
            assertStock(helper, fixture, 8, 0);
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void keyed_start_and_finish_rebind_after_fe_transfers_and_pay_once(GameTestHelper helper) {
        if (!Mods.THAUMATURGE.isLoaded()) {
            helper.succeed();
            return;
        }
        checkTransfer(helper, false, () -> checkTransfer(helper, true, helper::succeed));
    }

    private static void checkTransfer(GameTestHelper helper, boolean factory, Runnable next) {
        var fixture = build(helper, factory);
        helper.runAfterDelay(2, () -> {
            var source = capture(helper, fixture.owner()).forRecipeHatches(ROLES);
            var outputSource = RecipeExecutionTicket.captureOutputs(fixture.owner()).orElseThrow();
            var input = plan(helper, source, false);
            var output = plan(helper, outputSource, true);
            helper.assertTrue(
                    fixture.energy().resources().energy().receiveEnergy(32, false) == 32,
                    "FE fixture did not transfer");
            helper.runAfterDelay(1, () -> {
                var fresh = source.refreshForPreparation().orElseThrow();
                var freshOutput = outputSource.refreshForPreparation().orElseThrow();
                helper.assertTrue(input.prepared(source) == null, "Old capture authorized keyed deductions");
                var paid = input.prepared(fresh);
                var produced = output.prepared(freshOutput);
                helper.assertTrue(
                        paid != null && produced != null && paid.current() && produced.current(),
                        "Current FE capture did not bind the original keyed witnesses; factory=" + factory);
                var duplicate = input.prepared(fresh);
                helper.assertTrue(
                        duplicate != null && output.searchCurrent(freshOutput) && output.searchCurrent(freshOutput),
                        "Read-only binding or repeated output checks consumed their detached witness");
                input.close();
                output.close();
                input.close();
                helper.assertTrue(
                        input.prepared(fresh) == null && output.prepared(freshOutput) == null && !input.searchCurrent(fresh) && !output.searchCurrent(freshOutput),
                        "Closed keyed planning retained its resource references or binding authority");
                helper.assertTrue(
                        paid.current() && produced.current(),
                        "Closing a keyed plan revoked an already detached participant");
                paid.acquire();
                produced.acquire();
                assertAcquireRejected(helper, duplicate);
                duplicate.resolve(false);
                assertAcquireRejected(helper, paid);
                paid.resolve(false);
                produced.resolve(false);
                assertStock(helper, fixture, 8, 0);

                // A rolled-back lease invalidates its old observations. A new attempt
                // captures a new physical proof rather than reviving the old one.
                var retry = capture(helper, fixture.owner()).forRecipeHatches(ROLES);
                var retryFinish = RecipeExecutionTicket.captureOutputs(fixture.owner()).orElseThrow();
                var retryInput = plan(helper, retry, false).prepared(retry);
                var retryOutput = plan(helper, retryFinish, true).prepared(retryFinish);
                helper.assertTrue(
                        retryInput != null && retryOutput != null && retryInput.current() && retryOutput.current(),
                        "A new attempt could not bind after exact rollback");
                retryInput.acquire();
                retryOutput.acquire();
                retryInput.resolve(true);
                retryOutput.resolve(true);
                retryInput.publish();
                retryOutput.publish();
                assertStock(helper, fixture, 3, 3);
                assertAcquireRejected(helper, retryInput);
                assertStock(helper, fixture, 3, 3);
                next.run();
            });
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void keyed_stock_rollback_invalidates_old_proofs_but_allows_one_rebound_payment(GameTestHelper helper) {
        if (!Mods.THAUMATURGE.isLoaded()) {
            helper.succeed();
            return;
        }
        var fixture = build(helper, false);
        helper.runAfterDelay(2, () -> {
            var source = capture(helper, fixture.owner()).forRecipeHatches(ROLES);
            try (var original = plan(helper, source, false)) {
                var old = original.prepared(source);
                helper.assertTrue(old != null, "Initial keyed preparation could not bind");
                try {
                    helper.assertTrue(old.current() && original.searchCurrent(source), "Initial stock proofs were stale");
                    fixture.input().acquire(AIR, -1).resolve(false);
                    assertStock(helper, fixture, 8, 0);
                    var fresh = capture(helper, fixture.owner()).forRecipeHatches(ROLES);
                    helper.assertTrue(!old.current(), "Rollback revived the old payment authority");
                    helper.assertTrue(!original.searchCurrent(fresh), "Rollback revived the old search observation");
                    assertAcquireRejected(helper, old);

                    var rebound = original.prepared(fresh);
                    helper.assertTrue(rebound != null, "The original hatch could not reprove its restored balance");
                    boolean acquired = false;
                    try {
                        helper.assertTrue(rebound.current(), "The rebound payment was stale");
                        helper.assertTrue(!old.current() && !original.searchCurrent(fresh), "Rebinding revived an old proof");
                        assertStock(helper, fixture, 8, 0);
                        rebound.acquire();
                        acquired = true;
                    } finally {
                        rebound.resolve(acquired);
                    }
                    rebound.publish();
                    assertStock(helper, fixture, 3, 0);
                    assertAcquireRejected(helper, rebound);
                    assertStock(helper, fixture, 3, 0);
                } finally {
                    old.resolve(false);
                }
            }
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void keyed_replacement_with_identical_stock_cannot_inherit_preparation(GameTestHelper helper) {
        if (!Mods.THAUMATURGE.isLoaded()) {
            helper.succeed();
            return;
        }
        var fixture = build(helper, false);
        helper.runAfterDelay(2, () -> {
            var source = capture(helper, fixture.owner()).forRecipeHatches(ROLES);
            try (var original = plan(helper, source, false)) {
                var bound = original.prepared(source);
                helper.assertTrue(bound != null, "The original hatch could not bind");
                try {
                    helper.assertTrue(bound.current() && original.searchCurrent(source), "Original hatch proofs were stale");
                    assertStock(helper, fixture, 8, 0);
                    var position = fixture.input().getBlockPos();
                    var replacement = MachineRegistries.PIPE_ESSENTIA_ENTITY.get()
                            .create(position, fixture.input().getBlockState());
                    helper.getLevel().removeBlockEntity(position);
                    helper.getLevel().setBlockEntity(replacement);
                    fillInput(helper, replacement);
                    var fresh = capture(helper, fixture.owner()).forRecipeHatches(ROLES);
                    helper.assertTrue(!bound.current() && !original.searchCurrent(fresh), "The new hatch inherited old proofs");
                    assertAcquireRejected(helper, bound);
                    helper.assertTrue(original.prepared(fresh) == null, "The old plan rebound to a different physical hatch");
                    helper.assertTrue(
                            replacement.available(AIR) == 8 && outputAmount(helper, fixture.output()) == 0,
                            "Rejected binding changed replacement stock");
                } finally {
                    bound.resolve(false);
                }
            }
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void keyed_binding_requires_original_owner_group_and_same_tick(GameTestHelper helper) {
        if (!Mods.THAUMATURGE.isLoaded()) {
            helper.succeed();
            return;
        }
        var fixture = build(helper, false);
        helper.runAfterDelay(2, () -> {
            var source = capture(helper, fixture.owner()).forRecipeHatches(ROLES);
            var original = plan(helper, source, false);
            helper.assertTrue(
                    original.prepared(null) == null && original.prepared(source.withInputGroup(1)) == null,
                    "A missing ticket or changed input group authorized keyed writes");
            var batch = original.prepared(source);
            helper.assertTrue(batch != null && batch.current(), "Original current owner could not bind");
            helper.runAfterDelay(1, () -> {
                helper.assertTrue(!batch.current(), "Bound participant retained cross-tick commit authority");
                assertAcquireRejected(helper, batch);
                batch.resolve(false);
                assertStock(helper, fixture, 8, 0);
                var fresh = capture(helper, fixture.owner()).forRecipeHatches(ROLES);
                var ownerPlan = plan(helper, fresh, false);
                var other = build(helper, true);
                var differentOwner = capture(helper, other.owner()).forRecipeHatches(ROLES);
                helper.assertTrue(
                        ownerPlan.prepared(differentOwner) == null,
                        "Another controller inherited the original keyed witness");
                helper.assertTrue(
                        other.input().available(AIR) == 8 && outputAmount(helper, other.output()) == 0,
                        "Rejected owner binding wrote the replacement structure");
                helper.succeed();
            });
        });
    }

    private static KeyedRecipeExecution.Allocation plan(GameTestHelper helper, RecipeExecutionTicket ticket, boolean output) {
        var json = JsonParser.parseString("""
                {"machine":"mmcece:test_keyed_preparation","duration":20,
                 "inputs":[],"outputs":[],
                 "essentia_input":{"thaumaturge:aer":5},"essentia_output":{"thaumaturge:aer":3}}
                """).getAsJsonObject();
        var recipe = RecipeTestDefinitions.compile(json, helper.getLevel().registryAccess());
        var search = KeyedRecipeResources.ESSENTIA.search(new RecipeCatalog(MACHINE, List.of())).capture(ticket, null);
        var allocation = (KeyedRecipeExecution.Allocation) (output ? search.outputs("test:keyed", recipe) : search
                .planInput("test:keyed", recipe));
        for (int visit = 0; visit < 200 && allocation.status() == RecipeResourcePlanning.Status.PENDING; visit++) {
            allocation.advance(1);
        }
        helper.assertTrue(
                allocation.status() == RecipeResourcePlanning.Status.READY && !allocation.waiting(),
                "Real installed keyed hatch did not complete its sliced allocation");
        return allocation;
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
        for (var offset : List.of(new BlockPos(-1, 0, 1), new BlockPos(1, 0, 1), new BlockPos(0, 1, 1))) {
            level.setBlockAndUpdate(origin.offset(offset), Blocks.AIR.defaultBlockState());
        }
        level.setBlockAndUpdate(origin.offset(-1, 0, 1), MachineRegistries.ESSENTIA_INPUT.get().defaultBlockState());
        level.setBlockAndUpdate(origin.offset(1, 0, 1), MachineRegistries.ESSENTIA_OUTPUT.get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(0, 1, 1),
                MachineRegistries.HATCHES.get("energy_input_hatch_normal").get().defaultBlockState());
        var owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
        if (owner instanceof FactoryControllerBlockEntity controller) {
            controller.bindMachine(MACHINE);
        } else {
            ((MachineControllerBlockEntity) owner).bindMachine(MACHINE);
        }
        var input = (PipeEssentiaHatch) level.getBlockEntity(origin.offset(-1, 0, 1));
        var output = (PipeEssentiaHatch) level.getBlockEntity(origin.offset(1, 0, 1));
        var energy = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(0, 1, 1));
        fillInput(helper, input);
        return new Fixture(owner, input, output, energy);
    }

    private static void fillInput(GameTestHelper helper, PipeEssentiaHatch input) {
        var aspect = EssentiaComponent.resolveAspect(helper.getLevel().registryAccess(), AIR);
        input.request(AIR, 8, null);
        helper.assertTrue(input.insert(aspect, 8, Direction.UP, false) == 8, "Keyed fixture could not receive exact stock");
        helper.assertTrue(input.available(AIR) == 8, "Keyed fixture must expose exactly eight units");
    }

    private static RecipeExecutionTicket capture(GameTestHelper helper, StructureService.StructureSubject owner) {
        for (int attempt = 0; attempt < 200; attempt++) {
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
            var ticket = RecipeExecutionTicket.capture(owner);
            if (ticket.isPresent()) {
                return ticket.orElseThrow();
            }
        }
        throw new IllegalStateException("Keyed fixture did not form its real structure");
    }

    private static long outputAmount(GameTestHelper helper, PipeEssentiaHatch output) {
        return output.extract(
                EssentiaComponent.resolveAspect(helper.getLevel().registryAccess(), AIR),
                Integer.MAX_VALUE,
                null,
                true);
    }

    private static void assertStock(GameTestHelper helper, Fixture fixture, long input, long output) {
        helper.assertTrue(
                fixture.input().available(AIR) == input && outputAmount(helper, fixture.output()) == output,
                "Keyed deduction/output was duplicated or failed to restore exact stock");
    }

    private static void assertAcquireRejected(GameTestHelper helper, PreparedRecipeResource resource) {
        try {
            resource.acquire();
        } catch (IllegalStateException expected) {
            return;
        }
        throw new IllegalStateException("Stale or already acquired keyed participant wrote again");
    }

    private record Fixture(
                           StructureService.StructureSubject owner,
                           PipeEssentiaHatch input,
                           PipeEssentiaHatch output,
                           MachineHatchBlockEntity energy) {}
}
