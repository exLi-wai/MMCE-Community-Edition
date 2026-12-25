package com.lw.modularmachine.machine.recipe.resource.environment;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRecipeData;
import com.lw.modularmachine.api.recipe.resource.environment.EnvironmentRequirement;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.execution.EnvironmentRunFixtures;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Installed hatches, vanilla biome writes and the registered environment tick
 * strategy.
 */
@GameTestHolder("mmcece_environment_planning")
@PrefixGameTestTemplate(false)
public final class EnvironmentPlanningGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_environment_planning");

    private EnvironmentPlanningGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void sixtyFiveHatchesAndMergedDeclarationsRetainOneWorkCursorsWithoutWrites(GameTestHelper helper) {
        var fixture = build(helper);
        helper.runAfterDelay(2, () -> mergedDeclarations(helper, fixture));
    }

    private static void mergedDeclarations(GameTestHelper helper, Fixture fixture) {
        var source = capture(helper, fixture);
        int y = fixture.hatches().getFirst().getY();
        var dimension = new EnvironmentRequirement.Dimension(List.of(helper.getLevel().dimension().location()));
        var altitude = new EnvironmentRequirement.Altitude(y, y);
        var planning = new EnvironmentConditionPlanning(
                source,
                List.of(
                        new EnvironmentRecipeData(List.of(dimension, altitude)),
                        new EnvironmentRecipeData(List.of(altitude, dimension))).iterator());
        helper.assertTrue(
                planning.advance(0).workUsed() == 0 && planning.prepared(source) == null,
                "Zero owner work inspected environment declarations or produced commit authority");
        for (int visit = 0; visit < 32; visit++) {
            helper.assertTrue(
                    planning.advance(1).workUsed() == 1 && planning.status() == RecipeResourcePlanning.Status.PENDING,
                    "A single work unit scanned all installed hatches");
        }
        assertStock(helper, fixture);
        helper.runAfterDelay(1, () -> {
            finish(helper, planning);
            helper.assertTrue(planning.prepared(source) == null, "An old tick retained environment commit authority");
            var fresh = source.refreshForPreparation().orElseThrow(
                    () -> new IllegalStateException(
                            "Environment merged declaration fresh binding failed: " + source.preparationInvalidation()));
            var participant = planning.prepared(fresh);
            helper.assertTrue(
                    participant != null && participant.current(),
                    "Detached conditions did not bind the same fresh owner");
            participant.acquire();
            participant.resolve(false);
            assertStock(helper, fixture);
            planning.close();
            planning.close();
            helper.assertTrue(
                    planning.prepared(fresh) == null && planning.watchedBiomeSections() == 0,
                    "Closed planning retained witnesses or section subscriptions");
            helper.succeed();
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void vanillaBiomeContainerReplacementRevokesEarlierNegativeSlices(GameTestHelper helper) {
        var fixture = build(helper);
        var source = capture(helper, fixture);
        var sections = sections(helper.getLevel(), fixture.hatches());
        var desert = helper.getLevel().registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.DESERT);
        var snow = helper.getLevel().registryAccess().registryOrThrow(Registries.BIOME)
                .getHolderOrThrow(Biomes.SNOWY_PLAINS);
        var requirement = new EnvironmentRequirement.Biome(List.of(Biomes.SNOWY_PLAINS.location()));
        var planning = EnvironmentRecipeExecution.plan(source, new EnvironmentRecipeData(List.of(requirement)));
        try {
            sections.forEach(section -> section.fill(desert));
            for (int visit = 0; visit < 134; visit++) {
                helper.assertTrue(
                        planning.advance(1).workUsed() == 1 && planning.status() == RecipeResourcePlanning.Status.PENDING,
                        "The fixture did not retain all 65 negative witnesses before its terminal decision");
            }
            helper.assertTrue(
                    planning.watchedBiomeSections() > 0,
                    "Negative fuzzy biome samples did not observe their real section containers");
            helper.assertTrue(
                    fixture.hatches().stream()
                            .noneMatch(position -> EnvironmentRecipeExecution.matches(helper.getLevel(), position, requirement)),
                    "The actual initial biome did not reject every installed hatch");
            sections.forEach(section -> section.fill(snow));
            helper.assertTrue(
                    planning.advance(1).status() == RecipeResourcePlanning.Status.PENDING,
                    "A replaced biome container reused a completed earlier negative slice");
            finish(helper, planning);
            helper.assertTrue(
                    planning.prepared(source) != null && planning.witnessCurrent(),
                    "A changed environment did not finish by recapturing current biome witnesses");
            assertStock(helper, fixture);
        } finally {
            planning.close();
            sections.forEach(Section::restore);
        }
        helper.assertTrue(planning.watchedBiomeSections() == 0, "Closing environment planning retained biome observations");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void nativeChunkUnloadNotificationAndVanillaWritesRevokeOnlyObservedSections(GameTestHelper helper) {
        var fixture = build(helper);
        var level = helper.getLevel();
        var position = fixture.hatches().getFirst();
        var chunk = level.getChunkSource().getChunkNow(position.getX() >> 4, position.getZ() >> 4);
        var section = chunk.getSection(chunk.getSectionIndex(position.getY()));
        var observer = new EnvironmentBiomeObservations();
        var closed = new EnvironmentBiomeObservations();
        observer.watch(section);
        closed.watch(section);
        closed.close();
        NeoForge.EVENT_BUS.post(new ChunkEvent.Unload(chunk));
        helper.assertTrue(
                !observer.current() && closed.current() && closed.watchedSections() == 0,
                "The independent unload subscriber failed to revoke a watched chunk or notified a closed subscription");
        observer.close();
        var saved = section.getBiomes();
        var writeObserver = new EnvironmentBiomeObservations();
        writeObserver.watch(section);
        section.fillBiomesFromNoise((x, y, z, sampler) -> saved.get(x & 3, y & 3, z & 3), Climate.empty(), 0, 0, 0);
        helper.assertTrue(!writeObserver.current(), "The real vanilla biome-container replacement did not reach the Mixin");
        writeObserver.close();
        helper.assertTrue(
                writeObserver.watchedSections() == 0 && observer.watchedSections() == 0,
                "Invalidated observations retained their section references after close");
        assertStock(helper, fixture);
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void rejectedTickConditionsExpireAndTimeChangeRetriesWithoutStarvingPendingWork(GameTestHelper helper) {
        var fixture = build(helper);
        var source = capture(helper, fixture);
        var runs = List.of(EnvironmentRunFixtures.prepare(source), EnvironmentRunFixtures.prepare(source));
        long savedTime = helper.getLevel().getDayTime();
        helper.getLevel().setDayTime(13000);
        visitTick(helper, fixture, runs, RecipeResourceExecution.TickStatus.INSUFFICIENT, 10, () -> {
            helper.getLevel().setDayTime(1000);
            helper
                    .runAfterDelay(1, () -> visitTick(helper, fixture, runs, RecipeResourceExecution.TickStatus.READY, 10, () -> {
                        helper.getLevel().setDayTime(savedTime);
                        TickOutputWork.forget(fixture.owner());
                        assertStock(helper, fixture);
                        helper.succeed();
                    }));
        });
    }

    private static void visitTick(GameTestHelper helper, Fixture fixture, List<FrozenRecipeRun> runs, RecipeResourceExecution.TickStatus expected, int remaining, Runnable next) {
        var result = RecipeResourceExecutionRegistry.prepareTick(fixture.owner(), runs);
        assertStock(helper, fixture);
        if (result.status() == RecipeResourceExecution.TickStatus.PENDING && remaining > 0) {
            helper.runAfterDelay(1, () -> visitTick(helper, fixture, runs, expected, remaining - 1, next));
            return;
        }
        helper.assertTrue(
                result.status() == expected,
                "Registered environment tick did not finish its retained multi-tick plan; expected=" + expected + ", actual=" + result
                        .status());
        if (result.prepared() != null) {
            helper.assertTrue(result.prepared().current(), "Current environment tick failed its final proof");
            result.prepared().acquire();
            result.prepared().resolve(false);
        }
        next.run();
    }

    private static Fixture build(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                MachineControllerBlock
                        .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        var positions = new ArrayList<BlockPos>();
        for (int index = 0; index < 65; index++) {
            var position = origin.offset(index % 13 - 6, 0, index / 13 + 1);
            level.setBlockAndUpdate(position, MachineRegistries.ENVIRONMENT_HATCH.get().defaultBlockState());
            positions.add(position);
        }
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
                "Could not seed the unrelated real FE buffer");
        return new Fixture(owner, List.copyOf(positions), energy);
    }

    private static RecipeExecutionTicket capture(GameTestHelper helper, Fixture fixture) {
        for (int visit = 0; visit < 400; visit++) {
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
            var ticket = RecipeExecutionTicket.capture(fixture.owner());
            if (ticket.isPresent()) {
                var source = ticket.orElseThrow().forRecipeHatches(Set.of());
                helper.assertTrue(
                        source.componentPositions(MachineRegistries.ENVIRONMENT_HATCH.get()).size() == 65,
                        "The installed fixture did not expose all 65 real environment hatches");
                return source;
            }
        }
        throw new IllegalStateException("The real environment structure did not form");
    }

    private static void finish(GameTestHelper helper, EnvironmentConditionPlanning planning) {
        for (int visit = 0; visit < 1024 && planning.status() == RecipeResourcePlanning.Status.PENDING; visit++) {
            helper.assertTrue(planning.advance(1).workUsed() <= 1, "Environment preparation exceeded its one-work allowance");
        }
        helper.assertTrue(
                planning.status() == RecipeResourcePlanning.Status.READY,
                "Environment planning did not become ready");
    }

    private static List<Section> sections(ServerLevel level, List<BlockPos> positions) {
        var result = new IdentityHashMap<LevelChunkSection, Section>();
        for (var position : positions) {
            int x = (position.getX() - 2) >> 2;
            int y = (position.getY() - 2) >> 2;
            int z = (position.getZ() - 2) >> 2;
            for (int corner = 0; corner < 8; corner++) {
                int qx = x + ((corner & 4) == 0 ? 0 : 1);
                int qy = y + ((corner & 2) == 0 ? 0 : 1);
                int qz = z + ((corner & 1) == 0 ? 0 : 1);
                // Test setup may load its explicit sampling fixture. Production never does.
                var chunk = level.getChunk(qx >> 2, qz >> 2);
                int blockY = Math.clamp(qy << 2, chunk.getMinBuildHeight(), chunk.getMaxBuildHeight() - 1);
                var section = chunk.getSection(chunk.getSectionIndex(blockY));
                result.putIfAbsent(section, new Section(section, section.getBiomes()));
            }
        }
        return List.copyOf(result.values());
    }

    private static void assertStock(GameTestHelper helper, Fixture fixture) {
        helper.assertTrue(
                fixture.energy().resources().energy().getEnergyStored() == 123,
                "Read-only environment planning or proof resolution changed unrelated real resources");
    }

    private record Fixture(MachineControllerBlockEntity owner, List<BlockPos> hatches, MachineHatchBlockEntity energy) {}

    private record Section(LevelChunkSection section, PalettedContainerRO<Holder<Biome>> original) {

        private void fill(Holder<Biome> biome) {
            section.fillBiomesFromNoise((x, y, z, sampler) -> biome, Climate.empty(), 0, 0, 0);
        }

        private void restore() {
            section.fillBiomesFromNoise((x, y, z, sampler) -> original.get(x & 3, y & 3, z & 3), Climate.empty(), 0, 0, 0);
        }
    }
}
