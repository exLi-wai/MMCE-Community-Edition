package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.breakinblocks.neovitae.common.dataattachment.NVDataAttachments;
import com.breakinblocks.neovitae.common.datacomponent.SpiritusType;
import com.breakinblocks.neovitae.spiritus.SpiritusChunk;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.fillItemSlots;
import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Real Will coverage unions never multiply one chunk's balance or force absent
 * radius candidates.
 */
@GameTestHolder("mmcece_will_coverage_native")
@PrefixGameTestTemplate(false)
public final class WillCoverageNativeGameTests {

    private static final String BATCH = "will_coverage_native";
    private static final String THREAD = "will_coverage";
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:will_coverage_native");
    private static final Map<BlockPos, Scenario> SCENARIOS = new HashMap<>();

    private WillCoverageNativeGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void cleanup(ServerLevel level) {
        RecipeLifecycleEvents.remove(OBSERVER);
        SCENARIOS.values().forEach(Scenario::cleanup);
        SCENARIOS.clear();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_ruina_overlap_uses_each_real_chunk_once(GameTestHelper helper) {
        Scenario.verify(helper, SpiritusType.RUINA, false, 1);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_ruina_overlap_uses_each_real_chunk_once(GameTestHelper helper) {
        Scenario.verify(helper, SpiritusType.RUINA, true, 1);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_nihilum_overlap_uses_each_real_chunk_once(GameTestHelper helper) {
        Scenario.verify(helper, SpiritusType.NIHILUM, false, 1);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_nihilum_overlap_uses_each_real_chunk_once(GameTestHelper helper) {
        Scenario.verify(helper, SpiritusType.NIHILUM, true, 1);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_invictus_overlap_uses_each_real_chunk_once(GameTestHelper helper) {
        Scenario.verify(helper, SpiritusType.INVICTUS, false, 1);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_invictus_overlap_uses_each_real_chunk_once(GameTestHelper helper) {
        Scenario.verify(helper, SpiritusType.INVICTUS, true, 1);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_vindicta_overlap_uses_each_real_chunk_once(GameTestHelper helper) {
        Scenario.verify(helper, SpiritusType.VINDICTA, false, 1);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_vindicta_overlap_uses_each_real_chunk_once(GameTestHelper helper) {
        Scenario.verify(helper, SpiritusType.VINDICTA, true, 1);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_radius_four_missing_chunks_remain_unloaded(GameTestHelper helper) {
        Scenario.verify(helper, SpiritusType.RAW, false, 4);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_radius_four_missing_chunks_remain_unloaded(GameTestHelper helper) {
        Scenario.verify(helper, SpiritusType.RAW, true, 4);
    }

    // NeoForge reflects on every holder before filtering namespaces. Keep optional types out of its method signatures.
    private static final class Scenario {

        private final GameTestHelper helper;
        private final SpiritusType type;
        private final int radius;
        private final BlockPos origin;
        private final BlockPos inputPosition;
        private final BlockPos otherInputPosition;
        private final BlockPos outputPosition;
        private final ResourceLocation machine;
        private final ResourceLocation recipe;
        private final StructureService.StructureSubject owner;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity fluidInput;
        private final MachineHatchBlockEntity fluidOutput;
        private final MachineHatchBlockEntity energy;
        private final List<BlockPos> placed = new ArrayList<>();
        private final Set<ChunkPos> forced = new LinkedHashSet<>();
        private final Set<ChunkPos> inputCoverage = new LinkedHashSet<>();
        private final Set<ChunkPos> outputCoverage = new LinkedHashSet<>();
        private final Set<ChunkPos> absentCandidates = new LinkedHashSet<>();
        private final Map<ChunkPos, Pool> pools = new LinkedHashMap<>();
        private int starts;
        private int ticks;
        private int finishes;
        private UUID runId;
        private CompoundTag pendingRun;

        private static void verify(GameTestHelper helper, SpiritusType type, boolean factory, int radius) {
            var scenario = new Scenario(helper, type, factory, radius);
            helper.startSequence().thenWaitUntil(scenario::ready).thenExecute(scenario::proveUnionAndStart)
                    .thenWaitUntil(scenario::pending).thenExecuteAfter(8, scenario::blocked).thenExecute(scenario::release)
                    .thenWaitUntil(scenario::finished).thenExecuteAfter(8, scenario::finished).thenSucceed();
        }

        private Scenario(GameTestHelper helper, SpiritusType type, boolean factory, int radius) {
            this.helper = helper;
            this.type = type;
            this.radius = radius;
            helper.assertTrue(Mods.NEO_VITAE.isLoaded(), "Use the actual NeoVitae SpiritusChunk adapter");
            int index = type.ordinal() * 2 + (factory ? 1 : 0);
            origin = new BlockPos(30008 + index * 512, 80, 30008);
            inputPosition = origin.offset(-2, 1, 1);
            otherInputPosition = origin.offset(14, 1, 1);
            outputPosition = origin.offset(224, 1, 1);
            var fixture = "test_will_coverage_" + type.name().toLowerCase(Locale.ROOT);
            machine = ResourceLocation.fromNamespaceAndPath("mmcece", fixture);
            recipe = ResourceLocation.fromNamespaceAndPath("mmcece", "mmcece/" + fixture);
            var level = helper.getLevel();
            force(new ChunkPos(inputPosition));
            force(new ChunkPos(otherInputPosition));
            force(new ChunkPos(outputPosition));
            level.setBlockAndUpdate(
                    origin,
                    factory ? FactoryControllerBlock.withOrientation(
                            MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                            MachineOrientation.IDENTITY) :
                            MachineControllerBlock.withOrientation(
                                    MachineRegistries.CONTROLLER.get().defaultBlockState(),
                                    MachineOrientation.IDENTITY));
            placed.add(origin);
            input = hatch(origin.offset(-1, 0, 1), "item_input_bus_normal");
            output = hatch(origin.offset(1, 0, 1), "item_output_bus_normal");
            fluidInput = hatch(origin.offset(0, 1, 1), "fluid_input_hatch_normal");
            fluidOutput = hatch(origin.offset(0, -1, 1), "fluid_output_hatch_normal");
            energy = hatch(origin.offset(-1, 1, 1), "energy_input_hatch_normal");
            place(inputPosition, "multi_will_input_hatch");
            place(inputPosition.south(), "multi_will_input_hatch");
            place(otherInputPosition, "multi_will_input_hatch");
            place(outputPosition, "multi_will_output_hatch");
            place(outputPosition.south(), "multi_will_output_hatch");
            addCoverage(inputCoverage, new ChunkPos(inputPosition));
            addCoverage(inputCoverage, new ChunkPos(otherInputPosition));
            addCoverage(outputCoverage, new ChunkPos(outputPosition));
            helper.assertTrue(
                    Collections.disjoint(inputCoverage, outputCoverage),
                    "The physical input and output coverage unions must not overlap");
            owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
            SCENARIOS.put(origin, this);
            if (owner instanceof FactoryControllerBlockEntity controller) {
                controller.bindMachine(machine);
                controller.threadConfiguration().replaceThreads(
                        List.of(
                                new FactoryThreadState(
                                        THREAD,
                                        machine,
                                        recipe,
                                        true,
                                        0,
                                        1,
                                        0,
                                        FactoryThreadState.State.IDLE,
                                        FactoryThreadState.Reason.NONE,
                                        0,
                                        UpgradeSnapshot.identity(0))));
            } else {
                ((MachineControllerBlockEntity) owner).bindMachine(machine);
            }
            RecipeLifecycleEvents.register(
                    OBSERVER,
                    EnumSet.of(
                            RecipeLifecycleEvents.Type.STARTED,
                            RecipeLifecycleEvents.Type.TICK,
                            RecipeLifecycleEvents.Type.FINISHED),
                    event -> {
                        var scenario = SCENARIOS.get(event.controllerPosition());
                        if (scenario != null && event.machine().equals(scenario.machine)) {
                            switch (event.type()) {
                                case STARTED -> scenario.starts += event.after().size();
                                case TICK -> scenario.ticks += event.after().size();
                                case FINISHED -> scenario.finishes += event.before().size();
                                default -> throw new IllegalStateException("Unexpected lifecycle event");
                            }
                        }
                    });
        }

        private void ready() {
            StructureService.advance(helper.getLevel(), 2048, 128, 50_000_000L);
            boolean ready = owner instanceof FactoryControllerBlockEntity factory ? factory
                    .canCommitStructure() : ((MachineControllerBlockEntity) owner).canCommitProduction();
            helper.assertTrue(
                    ready && MachineRecipeService.catalogFor(owner).filter(catalog -> catalog.definition(recipe.toString()) != null)
                            .isPresent(),
                    "Wait for the real spanning structure and published multi-chunk Will declaration");
        }

        private void proveUnionAndStart() {
            initializeCoverage();
            var first = pools.get(new ChunkPos(inputPosition));
            var second = pools.get(new ChunkPos(otherInputPosition));
            helper.assertTrue(
                    first != null && second != null && first.chunk != second.chunk,
                    "Two actual physical input chunks must exist independently of overlapping hatch coverage");
            first.set(4);
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD));
            setFluid(fluidInput.resources(), new FluidStack(Fluids.WATER, 5));
            helper.assertValueEqual(
                    energy.resources().energy().receiveEnergy(12, false),
                    12,
                    "Seed exactly three actual FE ticks");
            try (var search = search()) {
                boolean rejected = false;
                for (int visit = 0; visit < 128 && !rejected; visit++) {
                    var result = search.advance(65_536);
                    helper.assertTrue(
                            result.plan().isEmpty(),
                            "Overlapping hatches multiplied one actual four-unit chunk into seven units");
                    rejected = result.status() == RecipePlanner.Status.NO_MATCH;
                }
                helper.assertTrue(rejected, "The complete overlap-only shortage must reach a definitive no-match");
            }
            unpaid(4);
            second.set(3);
            try (var search = search()) {
                var stale = selected(search);
                second.set(2);
                helper.assertTrue(!start(stale), "A changed actual member of the coverage union accepted stale complete stock");
            }
            unpaid(6);
            second.set(3);
            try (var search = search()) {
                helper.assertTrue(
                        start(selected(search)),
                        "A fresh search must pay the true four-plus-three physical input union");
            }
            helper.assertTrue(
                    run() != null && run().progress() == 0 && starts == 1 && ticks == 0 && finishes == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 12,
                    "One complete native and real multi-chunk startup must commit");
            runId = run().runId();
            assertCoverage(0, 0);
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
            }
        }

        private void initializeCoverage() {
            var all = new LinkedHashSet<ChunkPos>(inputCoverage);
            all.addAll(outputCoverage);
            var level = helper.getLevel();
            for (var position : all) {
                var loaded = radius == 1 ? level.getChunk(position.x, position.z) : level.getChunkSource()
                        .getChunkNow(position.x, position.z);
                if (loaded == null) {
                    // Vanilla may finish loading the support ring around our explicit
                    // force tickets later. Only distant radius candidates can prove
                    // that the recipe planner itself did not force an absent chunk.
                    if (forced.stream()
                            .allMatch(center -> Math.max(Math.abs(center.x - position.x), Math.abs(center.z - position.z)) > 2)) {
                        absentCandidates.add(position);
                    }
                } else {
                    pools.put(position, new Pool(loaded, type));
                }
            }
            if (radius == 4) {
                helper.assertTrue(
                        !absentCandidates.isEmpty(),
                        "Radius four must include genuinely absent chunks before production searches");
            }
        }

        private void unpaid(double total) {
            helper.assertTrue(
                    run() == null && starts == 0 && ticks == 0 && finishes == 0 && input.resources().inventory().getStackInSlot(0).is(Items.ECHO_SHARD) && input.resources().inventory().getStackInSlot(0).getCount() == 1 && fluidInput.resources().fluidTank().getFluidAmount() == 5 && energy.resources().energy().stored() == 12 && fluidOutput.resources().fluidTank().getFluidAmount() == 0,
                    "A rejected actual coverage union must preserve every native resource, run and event");
            assertCoverage(total, 0);
        }

        private RecipeSearch search() {
            return owner instanceof FactoryControllerBlockEntity factory ? RecipeSearch.beginFactory(factory, THREAD)
                    .orElseThrow() : RecipeSearch.begin((MachineControllerBlockEntity) owner).orElseThrow();
        }

        private RecipeStartPlan selected(RecipeSearch search) {
            for (int visit = 0; visit < 128; visit++) {
                var result = search.advance(65_536);
                helper.assertTrue(
                        result.status() != RecipePlanner.Status.NO_MATCH,
                        "Actual distinct chunk stock four plus three must match");
                if (result.plan().isPresent()) {
                    var plan = result.plan().orElseThrow();
                    helper.assertTrue(
                            plan.recipe().id().equals(recipe.toString()),
                            "Select the exact typed Will coverage declaration");
                    return plan;
                }
            }
            throw new IllegalStateException("Actual multi-chunk search did not finish");
        }

        private boolean start(RecipeStartPlan plan) {
            if (owner instanceof FactoryControllerBlockEntity factory) {
                var result = FactoryRecipeStarter.start(factory, THREAD, plan, 65_536);
                helper.assertTrue(
                        result != FactoryRecipeStarter.Result.BUSY && result != FactoryRecipeStarter.Result.CHECK_PENDING,
                        "A pending factory start is not a definitive stale rejection: " + result);
                return result == FactoryRecipeStarter.Result.STARTED;
            }
            var result = AtomicRecipeStarter.start(plan, 65_536);
            helper.assertTrue(
                    result != AtomicRecipeStarter.Result.BUSY,
                    "A pending ordinary start is not a definitive stale rejection");
            return result.committed();
        }

        private void pending() {
            helper.assertTrue(
                    run() != null && run().runId().equals(runId) && run().pendingOutput() && run().progress() == 3,
                    "Normal tickers must advance the same paid multi-chunk run to blocked complete output");
            pendingRun = run().save();
            blocked();
        }

        private void blocked() {
            helper.assertTrue(
                    run() != null && run().save().equals(pendingRun) && starts == 1 && ticks == 3 && finishes == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 0 && fluidOutput.resources().fluidTank().getFluidAmount() == 0,
                    "A blocked native output must retain the full run without partial world output or repeated startup/tick fees");
            assertCoverage(0, 0);
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                var stack = output.resources().inventory().getStackInSlot(slot);
                helper.assertTrue(stack.is(Items.STONE) && stack.getCount() == 64, "Blocked native inventory changed");
            }
        }

        private void release() {
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                output.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
            }
        }

        private void finished() {
            helper.assertTrue(
                    run() == null && starts == 1 && ticks == 3 && finishes == 1 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 0 && FluidStack.matches(fluidOutput.resources().fluidTank().getFluid(), new FluidStack(Fluids.LAVA, 3)) && output.resources().inventory().getStackInSlot(0).is(Items.DIAMOND) && output.resources().inventory().getStackInSlot(0).getCount() == 1,
                    "Native outputs, complete typed Will union, run release and lifecycle must commit exactly once");
            assertCoverage(0, 9);
            for (int slot = 1; slot < output.resources().inventory().getSlots(); slot++) {
                helper.assertTrue(output.resources().inventory().getStackInSlot(slot).isEmpty(), "Replayed native item output");
            }
        }

        private void assertCoverage(double inputTotal, double outputTotal) {
            double actualInput = 0;
            double actualOutput = 0;
            for (var entry : pools.entrySet()) {
                entry.getValue().assertIdentityAndOtherTypes(helper);
                double balance = entry.getValue().amount();
                if (inputCoverage.contains(entry.getKey())) {
                    actualInput += balance;
                } else if (outputCoverage.contains(entry.getKey())) {
                    actualOutput += balance;
                }
            }
            helper.assertTrue(
                    actualInput == inputTotal && actualOutput == outputTotal,
                    "Each actual chunk must be counted once across all overlapping hatches: expected=" + inputTotal + "/" + outputTotal + ", actual=" + actualInput + "/" + actualOutput);
            if (radius == 4) {
                var level = helper.getLevel();
                for (var position : absentCandidates) {
                    helper.assertTrue(
                            level.getChunkSource().getChunkNow(position.x, position.z) == null,
                            "Real world coverage search/start/finish forced a previously absent chunk: " + position);
                }
            }
        }

        private FrozenRecipeRun run() {
            return owner instanceof FactoryControllerBlockEntity factory ? factory.run(THREAD)
                    .orElse(null) : ((MachineControllerBlockEntity) owner).runningRecipe().orElse(null);
        }

        private MachineHatchBlockEntity hatch(BlockPos position, String id) {
            helper.getLevel().setBlockAndUpdate(position, MachineRegistries.HATCHES.get(id).get().defaultBlockState());
            placed.add(position);
            return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(position);
        }

        private void place(BlockPos position, String id) {
            helper.getLevel().setBlockAndUpdate(
                    position,
                    BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("mmcece", id)).defaultBlockState());
            placed.add(position);
        }

        private void force(ChunkPos position) {
            if (forced.add(position)) {
                helper.getLevel().setChunkForced(position.x, position.z, true);
            }
        }

        private void addCoverage(Set<ChunkPos> coverage, ChunkPos center) {
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) {
                    coverage.add(new ChunkPos(center.x + x, center.z + z));
                }
            }
        }

        private void cleanup() {
            var level = helper.getLevel();
            for (var position : placed) {
                if (level.getBlockEntity(position) instanceof MachineHatchBlockEntity hatch && (hatch == input || hatch == output)) {
                    fillItemSlots(hatch, ItemStack.EMPTY);
                }
                level.removeBlock(position, false);
            }
            pools.values().forEach(Pool::restore);
            forced.forEach(position -> level.setChunkForced(position.x, position.z, false));
        }
    }

    private static final class Pool {

        private final LevelChunk chunk;
        private final SpiritusType type;
        private final SpiritusChunk previous;
        private final SpiritusChunk actual = new SpiritusChunk();

        private Pool(LevelChunk chunk, SpiritusType type) {
            this.chunk = chunk;
            this.type = type;
            previous = chunk.getExistingData(NVDataAttachments.SPIRITUS_CHUNK.get()).orElse(null);
            for (var candidate : SpiritusType.values()) {
                actual.setSpiritus(candidate, candidate == type ? 0 : 2);
            }
            chunk.setData(NVDataAttachments.SPIRITUS_CHUNK.get(), actual);
        }

        private double amount() {
            return actual.getSpiritus(type);
        }

        private void set(double amount) {
            actual.setSpiritus(type, amount);
            chunk.setUnsaved(true);
        }

        private void assertIdentityAndOtherTypes(GameTestHelper helper) {
            helper.assertTrue(
                    chunk.getExistingData(NVDataAttachments.SPIRITUS_CHUNK.get()).orElse(null) == actual,
                    "A physical SpiritusChunk attachment identity changed during the coverage transaction");
            for (var candidate : SpiritusType.values()) {
                if (candidate != type) {
                    helper.assertTrue(
                            actual.getSpiritus(candidate) == 2,
                            "A typed Will transaction changed another actual Spiritus type");
                }
            }
        }

        private void restore() {
            if (previous == null) {
                chunk.removeData(NVDataAttachments.SPIRITUS_CHUNK.get());
            } else {
                chunk.setData(NVDataAttachments.SPIRITUS_CHUNK.get(), previous);
            }
            chunk.setUnsaved(true);
        }
    }
}
