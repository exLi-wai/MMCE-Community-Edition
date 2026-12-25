package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.CompressedAirRecipeData;
import com.lw.modularmachine.api.recipe.CompressedAirRecipeData.Amount;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.blockentity.pneumaticcraft.CompressedAirHatchBlockEntity;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.recipe.resource.pneumatic.CompressedAirRecipeExecution;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;
import me.desht.pneumaticcraft.api.PNCCapabilities;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@GameTestHolder("mmcece_i5_pneumatic_budget")
@PrefixGameTestTemplate(false)
public final class PneumaticPlanningGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_pneumatic_budgeted");

    private PneumaticPlanningGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void nativePaidStartRetainsPressureGroupsAcrossTicksAndPaysOnlyAfterBinding(GameTestHelper helper) {
        if (!Mods.PNEUMATIC_CRAFT.isLoaded()) {
            helper.succeed();
            return;
        }
        var fixture = build(helper, false);
        helper.runAfterDelay(2, () -> {
            var source = capture(helper, fixture.owner());
            var search = CompressedAirRecipeExecution
                    .searchInputs(source, new CompressedAirRecipeData(Optional.of(new Amount(2, 4_000)), Optional.empty()));
            finish(helper, search, fixture);
            var starts = List.of(start(source, 0, 2, 4_000), start(source, 1, 1, 2_000));
            var progress = RecipeResourceExecutionRegistry.preparePaidStart(source, starts, null, 0);
            helper.assertTrue(
                    progress.status() == RecipeResourcePlanning.Status.PENDING && progress.prepared() == null,
                    "Zero owner work completed a native paid start");
            progress = RecipeResourceExecutionRegistry.preparePaidStart(source, starts, progress.continuation(), 1);
            helper.assertTrue(
                    progress.status() == RecipeResourcePlanning.Status.PENDING && progress.prepared() == null,
                    "One owner work scanned all native pressure declarations and ports");
            var continuation = progress.continuation();
            helper.runAfterDelay(1, () -> {
                var fresh = source.refreshForPreparation().orElseThrow();
                helper.assertTrue(
                        search.searchCurrent(source),
                        "The unchanged actual pressure witness failed a read-only search recheck across ticks");
                helper.assertTrue(
                        search.prepared(source) == null,
                        "A read-only pressure search recheck revived the original tick's payment authority");
                helper.assertTrue(
                        search.prepared(fresh) != null,
                        "The same pressure witness did not bind current-tick authority separately");
                var ready = finishPaid(helper, fresh, starts, continuation, fixture);
                helper.assertTrue(ready.current(), "The native pressure witness did not bind a fresh tick");
                try {
                    ready.acquire();
                    int firstAir = nativeAir(helper, fixture.first());
                    int secondAir = nativeAir(helper, fixture.second());
                    helper.assertTrue(
                            firstAir == 26_000 && secondAir == 32_000,
                            "Descending pressure groups did not share the physical remaining stock: first=" + firstAir + ", second=" + secondAir);
                } finally {
                    ready.resolve(false);
                }
                assertUntouched(helper, fixture);

                var current = fresh.refreshForPreparation().orElseThrow();
                var commit = finishPaid(helper, current, starts, null, fixture);
                commit.acquire();
                commit.resolve(true);
                commit.publish();
                helper.assertTrue(
                        fixture.first().air() == 26_000 && fixture.second().air() == 32_000,
                        "The actual native paid start lost or duplicated its combined debit");
                helper.assertTrue(
                        !search.searchCurrent(source),
                        "A changed native air balance survived the retained pressure search witness");
                boolean denied = false;
                try {
                    commit.acquire();
                } catch (IllegalStateException consumed) {
                    denied = true;
                }
                helper.assertTrue(denied, "A consumed native pressure witness acquired twice");
                helper.succeed();
            });
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void factoryNativeOutputAdmissionAndFinishUseTheSharedSlicedCursor(GameTestHelper helper) {
        if (!Mods.PNEUMATIC_CRAFT.isLoaded()) {
            helper.succeed();
            return;
        }
        var fixture = build(helper, true);
        var source = capture(helper, fixture.owner());
        var data = new CompressedAirRecipeData(Optional.empty(), Optional.of(new Amount(0, 8_000)));
        var resources = new RecipeResources(
                List.of(new RecipeResources.Entry<>(RecipeResourceDefinitions.COMPRESSED_AIR, data)));
        var live = new ArrayList<RecipeResourceExecution.Output>();
        var admission = RecipeResourceExecutionRegistry.prepareOutputAdmission(source, resources, 2, live);
        helper
                .assertTrue(admission.advance(0).workUsed() == 0 && live.isEmpty(), "Zero output work scanned native capacity");
        finish(helper, admission, fixture);
        helper.assertTrue(live.size() == 1, "Scaled native output admission discarded its selected witness");
        var rollback = live.getFirst().prepared(source);
        helper.assertTrue(rollback != null && rollback.current(), "Scaled output could not bind its actual endpoint");
        try {
            rollback.acquire();
            int firstAir = nativeAir(helper, fixture.firstOutput());
            int secondAir = nativeAir(helper, fixture.secondOutput());
            helper.assertTrue(
                    firstAir == 16_000 && secondAir == 0,
                    "Scaled native output was not inserted once: first=" + firstAir + ", second=" + secondAir);
        } finally {
            rollback.resolve(false);
        }
        assertUntouched(helper, fixture);

        var current = source.refreshForPreparation().orElseThrow();
        var outputs = RecipeResourceExecutionRegistry
                .prepareOutputs(current, List.of(start(current, 2, 0, 1).run(), start(current, 3, 0, 1).run()));
        helper.assertTrue(
                outputs.advance(0).status() == RecipePlanner.Status.BUDGET_EXHAUSTED,
                "Zero finish work completed native output planning");
        // Both frozen runs and the installed resource bindings consume slices before
        // the air plan starts.
        int visits = 0;
        for (; outputs.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visits < 1024; visits++) {
            helper.assertTrue(outputs.advance(1).workUsed() == 1, "Native finish must advance by one owner work unit");
            assertUntouched(helper, fixture);
        }
        helper.assertTrue(
                outputs.status() == RecipePlanner.Status.SELECTED,
                "Native finish after " + visits + " slices: " + outputs.status());
        var committed = outputs.prepared(current);
        helper.assertTrue(committed != null && committed.current(), "Actual native finish did not bind fresh");
        committed.acquire();
        committed.resolve(true);
        committed.publish();
        helper.assertTrue(
                fixture.firstOutput().air() == 8_000 && fixture.secondOutput().air() == 0,
                "Two frozen output claims did not pay one exact native total");
        helper.succeed();
    }

    private static PreparedRecipeStart start(RecipeExecutionTicket ticket, int index, float pressure, long air) {
        var declaration = JsonParser.parseString("""
                {"machine":"mmcece:test_pneumatic_budgeted","duration":40,"inputs":[],"outputs":[],
                 "compressed_air_input":{"pressure":%s,"air":%s},"compressed_air_output":{"air":4000}}
                """.formatted(Float.toString(pressure), Long.toString(air))).getAsJsonObject();
        var recipe = MachineRecipeCompiler
                .compile(RecipeTestDefinitions.decode(declaration, ticket.level().registryAccess()));

        return FrozenRecipeFactory.prepare(
                ResourceLocation.parse("mmcece:pneumatic_budget_run_" + index),
                recipe,
                0,
                ticket.level().registryAccess(),
                ticket.hatches(),
                ticket.level().getGameTime(),
                UpgradeSnapshot.identity(0),
                InputGroup.SHARED,
                1,
                Map.of(),
                null);
    }

    private static RecipeResourceExecutionRegistry.Prepared finishPaid(GameTestHelper helper, RecipeExecutionTicket ticket, List<PreparedRecipeStart> starts, RecipeResourceExecutionRegistry.PaidStartPlanning continuation, Fixture fixture) {
        var progress = RecipeResourceExecutionRegistry.preparePaidStart(ticket, starts, continuation, 0);
        for (int visit = 0; progress.status() == RecipeResourcePlanning.Status.PENDING && visit < 128; visit++) {
            progress = RecipeResourceExecutionRegistry.preparePaidStart(ticket, starts, progress.continuation(), 1);
            assertUntouched(helper, fixture);
        }
        helper.assertTrue(
                progress.status() == RecipeResourcePlanning.Status.READY && progress.prepared() != null,
                "Native paid-start planning did not finish with its owner budget");

        return progress.prepared();
    }

    private static void finish(GameTestHelper helper, RecipeResourcePlanning planning, Fixture fixture) {
        for (int visit = 0; planning.status() == RecipeResourcePlanning.Status.PENDING && visit < 128; visit++) {
            helper.assertTrue(planning.advance(1).workUsed() <= 1, "Native air planning exceeded one owner work unit");
            assertUntouched(helper, fixture);
        }
        helper.assertTrue(planning.status() == RecipeResourcePlanning.Status.READY, "Native air planning did not finish");
    }

    private static Fixture build(GameTestHelper helper, boolean factory) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 10, 6));
        level.setBlockAndUpdate(
                origin,
                factory ? FactoryControllerBlock.withOrientation(
                        MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                        MachineOrientation.IDENTITY) :
                        MachineControllerBlock
                                .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        var first = origin.offset(-3, 0, 1);
        var second = origin.offset(3, 0, 1);
        var firstOutput = origin.offset(-3, 2, 1);
        var secondOutput = origin.offset(3, 2, 1);
        level.setBlockAndUpdate(first, MachineRegistries.COMPRESSED_AIR_INPUT.get().defaultBlockState());
        level.setBlockAndUpdate(second, MachineRegistries.COMPRESSED_AIR_INPUT.get().defaultBlockState());
        level.setBlockAndUpdate(firstOutput, MachineRegistries.COMPRESSED_AIR_OUTPUT.get().defaultBlockState());
        level.setBlockAndUpdate(secondOutput, MachineRegistries.COMPRESSED_AIR_OUTPUT.get().defaultBlockState());
        var owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
        if (owner instanceof FactoryControllerBlockEntity controller) {
            controller.bindMachine(MACHINE);
        } else {
            ((MachineControllerBlockEntity) owner).bindMachine(MACHINE);
        }
        level.getCapability(PNCCapabilities.AIR_HANDLER_MACHINE, first, Direction.NORTH).addAir(32_000);
        level.getCapability(PNCCapabilities.AIR_HANDLER_MACHINE, second, Direction.NORTH).addAir(32_000);

        return new Fixture(
                owner,
                (CompressedAirHatchBlockEntity) level.getBlockEntity(first),
                (CompressedAirHatchBlockEntity) level.getBlockEntity(second),
                (CompressedAirHatchBlockEntity) level.getBlockEntity(firstOutput),
                (CompressedAirHatchBlockEntity) level.getBlockEntity(secondOutput));
    }

    private static RecipeExecutionTicket capture(GameTestHelper helper, StructureService.StructureSubject owner) {
        for (int visit = 0; visit < 200; visit++) {
            StructureService.advance(helper.getLevel(), 512, 32, 50_000_000L);
            var capture = RecipeExecutionTicket.capture(owner);
            if (capture.isPresent()) {
                return capture.orElseThrow();
            }
        }
        throw new IllegalStateException("Actual native air structure did not become ready");
    }

    private static void assertUntouched(GameTestHelper helper, Fixture fixture) {
        helper.assertTrue(
                fixture.first().air() == 32_000 && fixture.second().air() == 32_000 && fixture.firstOutput().air() == 0 && fixture.secondOutput().air() == 0,
                "Read-only or rolled-back native planning changed actual stock");
    }

    private static int nativeAir(GameTestHelper helper, CompressedAirHatchBlockEntity hatch) {
        // The recipe adapter intentionally hides stock while its lease is reserved.
        // Read the real native handler to assert the tentative transactional debit.
        var handler = helper.getLevel()
                .getCapability(PNCCapabilities.AIR_HANDLER_MACHINE, hatch.getBlockPos(), Direction.NORTH);
        helper.assertTrue(handler != null, "The selected endpoint lost its actual native handler");

        return handler.getAir();
    }

    private record Fixture(
                           StructureService.StructureSubject owner,
                           CompressedAirHatchBlockEntity first,
                           CompressedAirHatchBlockEntity second,
                           CompressedAirHatchBlockEntity firstOutput,
                           CompressedAirHatchBlockEntity secondOutput) {}
}
