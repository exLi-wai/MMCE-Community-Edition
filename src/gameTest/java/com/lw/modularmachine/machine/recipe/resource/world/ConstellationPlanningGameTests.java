package com.lw.modularmachine.machine.recipe.resource.world;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.environment.ConstellationRecipeData;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightComponent;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.execution.ConstellationRunFixtures;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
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

import hellfirepvp.astralsorcery.common.config.server.GeneralConfig;
import hellfirepvp.astralsorcery.common.constellation.level.LevelSkyHandler;
import hellfirepvp.astralsorcery.common.lib.RegistriesAS;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * These scenarios change native sky time in separate batches, never the active
 * list.
 */
@GameTestHolder("mmcece_constellation_planning")
@PrefixGameTestTemplate(false)
public final class ConstellationPlanningGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_constellation_planning");

    private ConstellationPlanningGameTests() {}

    @GameTest(template = "empty16", batch = "constellation_slices", timeoutTicks = 100)
    public static void nativeConstellationsMergeAcrossOneWorkSlicesAndInvalidateOnRealMoonChange(GameTestHelper helper) {
        if (Mods.ASTRAL_SORCERY.isLoaded()) {
            Scenario.slices(helper);
        } else {
            helper.succeed();
        }
    }

    @GameTest(template = "empty16", batch = "constellation_identity", timeoutTicks = 100)
    public static void actualInstalledHatchReplacementCannotInheritReadySkyWitness(GameTestHelper helper) {
        if (Mods.ASTRAL_SORCERY.isLoaded()) {
            Scenario.identity(helper);
        } else {
            helper.succeed();
        }
    }

    @GameTest(template = "empty16", batch = "constellation_ticks", timeoutTicks = 100)
    public static void registeredTickStrategyResumesPendingDeclarationsAndRetriesChangedNativeActivity(GameTestHelper helper) {
        if (Mods.ASTRAL_SORCERY.isLoaded()) {
            Scenario.ticks(helper);
        } else {
            helper.succeed();
        }
    }

    private static final class Scenario {

        private Scenario() {}

        private static void slices(GameTestHelper helper) {
            var fixture = build(helper);
            helper.runAfterDelay(2, () -> {
                var sky = sky(helper);
                var source = capture(helper, fixture);
                var declaration = new ConstellationRecipeData(List.of(sky.id()));
                var planning = new ConstellationConditionPlanning(source, Collections.nCopies(65, declaration).iterator());
                helper.assertTrue(
                        planning.advance(0).workUsed() == 0 && planning.prepared(source) == null,
                        "Zero owner work collected constellation declarations or produced a proof");
                for (int visit = 0; visit < 64; visit++) {
                    helper.assertTrue(
                            planning.advance(1).workUsed() == 1 && planning.status() == RecipeResourcePlanning.Status.PENDING,
                            "One work unit consumed an unbounded declaration batch");
                }
                helper.runAfterDelay(1, () -> {
                    try {
                        finish(helper, planning);
                        helper.assertTrue(
                                planning.prepared(source) == null,
                                "An earlier tick retained constellation commit authority");
                        var fresh = source.refreshForPreparation().orElseThrow();
                        var proof = planning.prepared(fresh);
                        helper.assertTrue(
                                proof != null && proof.current(),
                                "Native active constellations did not bind a fresh ticket");
                        sky.inactive(helper);
                        helper.assertTrue(
                                !StarlightComponent.active(helper.getLevel(), sky.id()) && !proof.current() && planning.prepared(fresh) == null,
                                "A real native moon-cycle update retained its earlier active witness");
                        proof.resolve(false);
                        assertStock(helper, fixture);
                        planning.close();
                        planning.close();
                        helper.assertTrue(
                                planning.advance(1).workUsed() == 0 && !planning.witnessCurrent(),
                                "Closed constellation planning retained a physical witness or resumed work");
                    } finally {
                        planning.close();
                        sky.restore(helper);
                    }
                    helper.succeed();
                });
            });
        }

        private static void identity(GameTestHelper helper) {
            var fixture = build(helper);
            helper.runAfterDelay(2, () -> {
                var sky = sky(helper);
                var source = capture(helper, fixture);
                var planning = ConstellationExecution.plan(source, new ConstellationRecipeData(List.of(sky.id())));
                try {
                    finish(helper, planning);
                    var proof = planning.prepared(source);
                    helper
                            .assertTrue(proof != null && proof.current(), "The actual installed constellation hatch did not prepare");
                    var selected = source.componentPositions(MachineRegistries.CONSTELLATION.get()).getFirst();
                    var state = helper.getLevel().getBlockState(selected);
                    var original = helper.getLevel().getBlockEntity(selected);
                    var replacement = ((EntityBlock) state.getBlock()).newBlockEntity(selected, state);
                    helper.assertTrue(
                            replacement != null && replacement != original,
                            "The identity fixture did not construct a distinct real hatch block entity");
                    helper.getLevel().removeBlockEntity(selected);
                    helper.getLevel().setBlockEntity(replacement);
                    helper.assertTrue(
                            !proof.current() && planning.prepared(source) == null,
                            "Binding silently replaced its selected physical hatch with another live candidate");
                    boolean denied = false;
                    try {
                        proof.acquire();
                    } catch (IllegalStateException expected) {
                        denied = true;
                    }
                    helper.assertTrue(denied, "A replaced constellation hatch acquired its old condition proof");
                    proof.resolve(false);
                    assertStock(helper, fixture);
                } finally {
                    planning.close();
                    sky.restore(helper);
                }
                helper.succeed();
            });
        }

        private static void ticks(GameTestHelper helper) {
            var fixture = build(helper);
            helper.runAfterDelay(2, () -> {
                var sky = sky(helper);
                var source = capture(helper, fixture);
                var runs = new ArrayList<FrozenRecipeRun>();
                for (int index = 0; index < 65; index++) {
                    runs.add(ConstellationRunFixtures.prepare(source, sky.id()));
                }
                var pending = RecipeResourceExecutionRegistry.prepareTick(fixture.owner(), runs);
                helper.assertTrue(
                        pending.status() == RecipeResourceExecution.TickStatus.PENDING,
                        "The registered tick strategy hid all 65 declarations inside one owner slice");
                visitTick(helper, fixture, runs, RecipeResourceExecution.TickStatus.READY, 8, () -> {
                    sky.inactive(helper);
                    helper.runAfterDelay(
                            1,
                            () -> visitTick(helper, fixture, runs, RecipeResourceExecution.TickStatus.INSUFFICIENT, 8, () -> {
                                sky.active(helper);
                                helper.runAfterDelay(
                                        1,
                                        () -> visitTick(helper, fixture, runs, RecipeResourceExecution.TickStatus.READY, 8, () -> {
                                            TickOutputWork.forget(fixture.owner());
                                            sky.restore(helper);
                                            assertStock(helper, fixture);
                                            helper.succeed();
                                        }));
                            }));
                });
            });
        }

        private static void visitTick(GameTestHelper helper, Fixture fixture, List<FrozenRecipeRun> runs, RecipeResourceExecution.TickStatus expected, int remaining, Runnable next) {
            helper.runAfterDelay(1, () -> {
                var result = RecipeResourceExecutionRegistry.prepareTick(fixture.owner(), runs);
                assertStock(helper, fixture);
                if (result.status() == RecipeResourceExecution.TickStatus.PENDING && remaining > 0) {
                    visitTick(helper, fixture, runs, expected, remaining - 1, next);
                    return;
                }
                helper.assertTrue(
                        result.status() == expected,
                        "Native constellation tick did not finish retained work; expected=" + expected + ", actual=" + result
                                .status());
                if (result.prepared() != null) {
                    helper.assertTrue(result.prepared().current(), "The completed sky tick did not retain current authority");
                    result.prepared().acquire();
                    result.prepared().resolve(false);
                }
                next.run();
            });
        }

        private static Sky sky(GameTestHelper helper) {
            var level = helper.getLevel();
            var handler = LevelSkyHandler.getContext(level)
                    .orElseThrow(() -> new IllegalStateException("Astral Sorcery did not create its native level sky context"))
                    .getConstellationHandler();
            long saved = level.getDayTime();
            handler.tick(level);
            long dayLength = GeneralConfig.CONFIG.dayLength.get();
            for (var constellation : RegistriesAS.REGISTRY_CONSTELLATIONS) {
                var phases = handler.getActiveIndexedPhases(constellation);
                if (phases.isEmpty() || phases.size() == 8) {
                    continue;
                }
                var id = RegistriesAS.REGISTRY_CONSTELLATIONS.getKey(constellation);
                long active = -1;
                long inactive = -1;
                for (int day = 0; day < 8; day++) {
                    long time = day * dayLength + dayLength / 2;
                    level.setDayTime(time);
                    handler.tick(level);
                    if (handler.isCurrentlyActive(constellation)) {
                        active = time;
                    } else {
                        inactive = time;
                    }
                }
                if (active >= 0 && inactive >= 0) {
                    var result = new Sky(id, saved, active, inactive);
                    result.active(helper);
                    return result;
                }
            }
            level.setDayTime(saved);
            handler.tick(level);
            throw new IllegalStateException("No registered native constellation has both an active and inactive moon phase");
        }

        private static Fixture build(GameTestHelper helper) {
            var level = helper.getLevel();
            var origin = helper.absolutePos(new BlockPos(7, 5, 7));
            level.setBlockAndUpdate(
                    origin,
                    MachineControllerBlock
                            .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
            level.setBlockAndUpdate(origin.offset(-1, 0, 1), MachineRegistries.CONSTELLATION.get().defaultBlockState());
            level.setBlockAndUpdate(origin.offset(1, 0, 1), MachineRegistries.CONSTELLATION.get().defaultBlockState());
            level.setBlockAndUpdate(
                    origin.offset(0, 1, 0),
                    MachineRegistries.HATCHES.get("energy_input_hatch_normal").get().defaultBlockState());
            level.setBlockAndUpdate(
                    origin.offset(-1, 1, 0),
                    MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
            level.setBlockAndUpdate(
                    origin.offset(1, 1, 0),
                    MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
            var owner = (MachineControllerBlockEntity) level.getBlockEntity(origin);
            owner.bindMachine(MACHINE);
            var energy = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(0, 1, 0));
            helper.assertTrue(
                    energy.resources().energy().receiveEnergy(123, false) == 123,
                    "Could not seed the unrelated native FE buffer");
            return new Fixture(owner, energy);
        }

        private static RecipeExecutionTicket capture(GameTestHelper helper, Fixture fixture) {
            for (int visit = 0; visit < 400; visit++) {
                StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
                var source = RecipeExecutionTicket.capture(fixture.owner());
                if (source.isPresent()) {
                    return source.orElseThrow().forRecipeHatches(Set.of());
                }
            }
            throw new IllegalStateException("The installed native constellation fixture did not form");
        }

        private static void finish(GameTestHelper helper, ConstellationConditionPlanning planning) {
            for (int visit = 0; visit < 1024 && planning.status() == RecipeResourcePlanning.Status.PENDING; visit++) {
                helper
                        .assertTrue(planning.advance(1).workUsed() <= 1, "Constellation planning exceeded its one-work allowance");
            }
            helper.assertTrue(
                    planning.status() == RecipeResourcePlanning.Status.READY,
                    "Native constellation planning did not become ready");
        }

        private static void assertStock(GameTestHelper helper, Fixture fixture) {
            helper.assertTrue(
                    fixture.energy().resources().energy().getEnergyStored() == 123,
                    "Read-only constellation planning or condition proof resolution wrote native resources");
        }

        private record Fixture(MachineControllerBlockEntity owner, MachineHatchBlockEntity energy) {}

        private record Sky(ResourceLocation id, long savedTime, long activeTime, long inactiveTime) {

            private void active(GameTestHelper helper) {
                update(helper, activeTime);
                helper.assertTrue(
                        StarlightComponent.active(helper.getLevel(), id),
                        "The selected native active moon phase did not activate its constellation");
            }

            private void inactive(GameTestHelper helper) {
                update(helper, inactiveTime);
                helper.assertTrue(
                        !StarlightComponent.active(helper.getLevel(), id),
                        "The selected native inactive moon phase retained its constellation");
            }

            private void restore(GameTestHelper helper) {
                update(helper, savedTime);
            }

            private static void update(GameTestHelper helper, long time) {
                helper.getLevel().setDayTime(time);
                LevelSkyHandler.getContext(helper.getLevel()).orElseThrow().getConstellationHandler().tick(helper.getLevel());
            }
        }
    }
}
