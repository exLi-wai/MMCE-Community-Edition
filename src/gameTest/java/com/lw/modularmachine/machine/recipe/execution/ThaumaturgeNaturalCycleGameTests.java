package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.resource.world.WorldPoolResources;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.leclowndu93150.thaumaturge.content.aura.AuraData;
import com.leclowndu93150.thaumaturge.content.aura.AuraManager;
import com.leclowndu93150.thaumaturge.registry.TTAttachments;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Native nonzero-base aura simulation stays active while production deltas are
 * accounted separately.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_thaumaturge_natural_cycle")
@PrefixGameTestTemplate(false)
public final class ThaumaturgeNaturalCycleGameTests {

    private static final String BATCH = "thaumaturge_natural_cycle";
    private static final String THREAD = "natural_aura";
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:thaumaturge_natural_cycle");
    private static final Map<BlockPos, Scenario> SCENARIOS = new HashMap<>();

    private ThaumaturgeNaturalCycleGameTests() {}

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void beforeNativeCycle(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel level && Math.floorMod(level.getGameTime(), 20) == 0) {
            SCENARIOS.values().stream().filter(scenario -> scenario.helper.getLevel() == level && scenario.observing)
                    .forEach(Scenario::captureNaturalBefore);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void afterNativeCycle(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel level && Math.floorMod(level.getGameTime(), 20) == 0) {
            SCENARIOS.values().stream().filter(scenario -> scenario.helper.getLevel() == level && scenario.observing)
                    .forEach(Scenario::captureNaturalAfter);
        }
    }

    @AfterBatch(batch = BATCH)
    public static void cleanup(ServerLevel level) {
        RecipeLifecycleEvents.remove(OBSERVER);
        SCENARIOS.values().forEach(Scenario::cleanup);
        SCENARIOS.clear();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void ordinary_vis_natural_diffusion_rejects_old_witness_and_keeps_production_atomic(GameTestHelper helper) {
        verify(helper, false, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void factory_vis_natural_diffusion_rejects_old_witness_and_keeps_production_atomic(GameTestHelper helper) {
        verify(helper, true, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void ordinary_flux_natural_diffusion_rejects_old_witness_and_keeps_production_atomic(GameTestHelper helper) {
        verify(helper, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 500)
    public static void factory_flux_natural_diffusion_rejects_old_witness_and_keeps_production_atomic(GameTestHelper helper) {
        verify(helper, true, true);
    }

    private static void verify(GameTestHelper helper, boolean factory, boolean flux) {
        var scenario = new Scenario(helper, factory, flux);
        helper.startSequence().thenWaitUntil(scenario::ready).thenExecute(scenario::captureUnpaidWitness)
                .thenWaitUntil(scenario::nativeCycleChangedSource).thenExecute(scenario::rejectOldAndStartFresh)
                .thenWaitUntil(scenario::pending).thenExecuteAfter(45, scenario::blocked).thenExecute(scenario::release)
                .thenWaitUntil(scenario::finished).thenExecuteAfter(45, scenario::finished).thenSucceed();
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final boolean flux;
        private final BlockPos origin;
        private final ResourceLocation machine;
        private final ResourceLocation recipe;
        private final StructureService.StructureSubject owner;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity fluidInput;
        private final MachineHatchBlockEntity fluidOutput;
        private final MachineHatchBlockEntity energy;
        private final List<BlockPos> placed = new ArrayList<>();
        private final List<Pool> pools = new ArrayList<>();
        private final Map<Pool, double[]> poolAccounting = new HashMap<>();
        private final Pool source;
        private final Pool neighbor;
        private final Pool destination;
        private RecipeResourceExecution.Preparation oldPlan;
        private RecipeSearchResource.Captured oldResource;
        private MachineRecipe oldDefinition;
        private PreparedRecipeResource oldParticipant;
        private RecipeExecutionTicket oldTicket;
        private boolean observing;
        private double initialVis;
        private double initialFlux;
        private double beforeVis;
        private double beforeFlux;
        private double naturalVis;
        private double naturalFlux;
        private double sourceBeforeCycle;
        private double neighborBeforeCycle;
        private double diffusionToNeighbor;
        private int naturalCycles;
        private int starts;
        private int ticks;
        private int finishes;
        private UUID runId;
        private CompoundTag pendingRun;

        private Scenario(GameTestHelper helper, boolean factory, boolean flux) {
            this.helper = helper;
            this.flux = flux;
            helper.assertTrue(Mods.THAUMATURGE.isLoaded(), "Use the actual Thaumaturge world aura simulator");
            var fixture = flux ? "test_flux_natural_cycle" : "test_vis_natural_cycle";
            machine = ResourceLocation.fromNamespaceAndPath("mmcece", fixture);
            recipe = ResourceLocation.fromNamespaceAndPath("mmcece", "mmcece/" + fixture);
            int index = (factory ? 2 : 0) + (flux ? 1 : 0);
            origin = new BlockPos(40008 + index * 256, 80, 40008);
            var level = helper.getLevel();
            // A previous interrupted run may have saved a paid factory at these
            // dedicated fixture coordinates. Rebuild entities, not just equal states.
            for (var offset : List.of(
                    BlockPos.ZERO,
                    new BlockPos(-1, 0, 1),
                    new BlockPos(1, 0, 1),
                    new BlockPos(0, 1, 1),
                    new BlockPos(0, -1, 1),
                    new BlockPos(-1, 1, 1),
                    new BlockPos(-2, 1, 1),
                    new BlockPos(66, 1, 1))) {
                level.removeBlock(origin.offset(offset), false);
            }
            source = cluster(new ChunkPos(origin.offset(-2, 1, 1)), true);
            var adjacent = pools.stream()
                    .filter(
                            pool -> pool.chunk.getPos().equals(new ChunkPos(source.chunk.getPos().x + 1, source.chunk.getPos().z)))
                    .findFirst();
            helper.assertTrue(adjacent.isPresent(), "The natural fixture must contain its deliberately low actual neighbor");
            neighbor = adjacent.orElse(null);
            destination = cluster(new ChunkPos(origin.offset(66, 1, 1)), false);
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
            level.setBlockAndUpdate(
                    origin.offset(-2, 1, 1),
                    (flux ? MachineRegistries.FLUX_INPUT.get() : MachineRegistries.VIS_INPUT.get()).defaultBlockState());
            level.setBlockAndUpdate(
                    origin.offset(66, 1, 1),
                    (flux ? MachineRegistries.FLUX_OUTPUT.get() : MachineRegistries.VIS_OUTPUT.get()).defaultBlockState());
            placed.add(origin.offset(-2, 1, 1));
            placed.add(origin.offset(66, 1, 1));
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

        private Pool cluster(ChunkPos center, boolean input) {
            Pool result = null;
            for (int[] offset : new int[][] { { 0, 0 }, { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } }) {
                var position = new ChunkPos(center.x + offset[0], center.z + offset[1]);
                var level = helper.getLevel();
                boolean forced = level.getForcedChunks().contains(position.toLong());
                level.setChunkForced(position.x, position.z, true);
                var chunk = level.getChunk(position.x, position.z);
                var old = chunk.getExistingData(TTAttachments.AURA.get()).orElse(null);
                var data = new AuraData();
                data.setBase((short) 100);
                data.setChunkPos(position);
                boolean lowNeighbor = input && offset[0] == 1;
                data.setVis(input ? lowNeighbor ? 2 : 30 : 10);
                data.setFlux(input ? lowNeighbor ? 0 : 20 : 10);
                chunk.setData(TTAttachments.AURA.get(), data);
                var pool = new Pool(chunk, old, data, forced);
                pools.add(pool);
                if (offset[0] == 0 && offset[1] == 0) {
                    result = pool;
                }
            }
            return result;
        }

        private void ready() {
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
            boolean ready = owner instanceof FactoryControllerBlockEntity factory ? factory
                    .canCommitStructure() : ((MachineControllerBlockEntity) owner).canCommitProduction();
            var loaded = AuraManager.loadedChunksSnapshot(helper.getLevel());
            helper.assertTrue(
                    ready && pools.stream().allMatch(pool -> loaded.contains(pool.chunk.getPos())) && MachineRecipeService.catalogFor(owner).filter(catalog -> catalog.definition(recipe.toString()) != null)
                            .isPresent(),
                    "Wait for structure, recipe and actual native aura manager chunk enrollment");
        }

        private void captureUnpaidWitness() {
            // Empty native input prevents an autonomous start while the old world witness
            // waits for the real next cycle.
            helper.assertTrue(
                    input.resources().inventory().getStackInSlot(0).isEmpty() && run() == null,
                    "The natural stale-proof phase must remain unpaid");
            var capturedTicket = RecipeExecutionTicket.capture(owner);
            helper.assertTrue(
                    capturedTicket.isPresent(),
                    "The unpaid fixture must capture its actual current source before the native cycle");
            oldTicket = capturedTicket.orElse(null);
            var currentCatalog = MachineRecipeService.catalogFor(owner);
            helper
                    .assertTrue(currentCatalog.isPresent(), "The unpaid fixture must retain its published native-cycle catalog");
            var catalog = currentCatalog.orElse(null);
            var execution = flux ? WorldPoolResources.FLUX : WorldPoolResources.VIS;
            oldResource = execution.search(catalog).capture(oldTicket, null);
            oldDefinition = catalog.definition(recipe.toString());
            oldPlan = (RecipeResourceExecution.Preparation) oldResource.planInput(recipe.toString(), oldDefinition);
            for (int visit = 0; oldPlan.status() == RecipeResourcePlanning.Status.PENDING && visit < 128; visit++) {
                oldPlan.advance(64);
            }
            helper.assertTrue(
                    oldPlan.status() == RecipeResourcePlanning.Status.READY,
                    "Actual world-pool witness must complete before the native cycle");
            oldParticipant = oldPlan.prepared(oldTicket);
            helper.assertTrue(
                    oldParticipant != null && oldParticipant.current(),
                    "Bind the actual unchanged upstream source before natural diffusion");
            sourceBeforeCycle = amount(source);
            neighborBeforeCycle = amount(neighbor);
            initialVis = total(false);
            initialFlux = total(true);
            pools
                    .forEach(pool -> poolAccounting.put(pool, new double[] { pool.data.getVis(), pool.data.getFlux(), 0, 0, 0, 0 }));
            observing = true;
        }

        private void nativeCycleChangedSource() {
            helper.assertTrue(
                    naturalCycles > 0 && amount(source) != sourceBeforeCycle && diffusionToNeighbor > 0,
                    "Wait for normal native nonzero-base simulation to change the captured source and credit a neighbor beyond its own regeneration/floor");
            accounted(0, 0);
        }

        private void rejectOldAndStartFresh() {
            double vis = total(false);
            double fluxBefore = total(true);
            var oldInvalidation = oldTicket.preparationInvalidation();
            var current = RecipeExecutionTicket.capture(owner);
            helper.assertTrue(
                    current.isPresent(),
                    "The natural-cycle fixture must independently capture current authority: oldFence=" + oldInvalidation);
            var fresh = current.orElse(null);
            helper.assertTrue(
                    !oldResource.inputCurrent(recipe.toString(), oldDefinition, oldPlan),
                    "Native source balance changes must invalidate the old physical world witness independently of ticket age or other fences");
            helper.assertTrue(
                    oldPlan.prepared(fresh) == null,
                    "A fresh native ticket must not bind a world balance changed by actual upstream natural simulation");
            ModularMachine.LOGGER.info(
                    "Natural aura stale witness {} owner={} kind={} oldFence={} freshIndependentCapture=true physicalWitnessCurrent=false",
                    machine,
                    origin,
                    flux ? "flux" : "vis",
                    oldInvalidation);
            boolean rejected = false;
            try {
                oldParticipant.acquire();
            } catch (IllegalStateException expected) {
                rejected = true;
            } finally {
                oldParticipant.resolve(false);
                oldParticipant = null;
                oldPlan.close();
                oldPlan = null;
            }
            helper.assertTrue(
                    rejected && total(false) == vis && total(true) == fluxBefore && run() == null && starts == 0 && ticks == 0 && finishes == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 0,
                    "Rejecting old natural stock must not debit current world/native stock or publish run/events");
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD));
            setFluid(fluidInput.resources(), new FluidStack(Fluids.WATER, 5));
            helper.assertValueEqual(energy.resources().energy().receiveEnergy(12, false), 12, "Exactly three paid FE ticks");
            double sourceBefore = amount(source);
            var capturedSearch = owner instanceof FactoryControllerBlockEntity factory ? RecipeSearch
                    .beginFactory(factory, THREAD) : RecipeSearch.begin((MachineControllerBlockEntity) owner);
            helper.assertTrue(
                    capturedSearch.isPresent(),
                    "Fresh production must open an actual current search after the genuine native cycle");
            try (var search = capturedSearch.orElse(null)) {
                RecipeStartPlan selected = null;
                for (int visit = 0; selected == null && visit < 128; visit++) {
                    var result = search.advance(65_536);
                    helper.assertTrue(
                            result.status() != RecipePlanner.Status.NO_MATCH,
                            "The fresh actual natural source must still fund the complete demand");
                    selected = result.plan().orElse(null);
                }
                helper.assertTrue(
                        selected != null && selected.recipe().id().equals(recipe.toString()),
                        "Select the exact natural-cycle recipe");
                boolean started = owner instanceof FactoryControllerBlockEntity factory ? FactoryRecipeStarter
                        .start(factory, THREAD, selected, 65_536) == FactoryRecipeStarter.Result.STARTED : AtomicRecipeStarter
                                .start(selected, 65_536).committed();
                helper.assertTrue(started, "Fresh ordinary/factory production must commit through its actual starter");
            }
            close(amount(source), sourceBefore - 7, "The actual startup must debit precisely seven upstream units");
            helper.assertTrue(
                    run() != null && run().progress() == 0 && starts == 1 && ticks == 0 && finishes == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 12,
                    "Fresh startup must atomically pay native resources and install one run");
            runId = run().runId();
            accounted(-7, 0);
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
            }
        }

        private void pending() {
            helper.assertTrue(
                    run() != null && run().runId().equals(runId) && run().pendingOutput() && run().progress() == 3,
                    "Normal world tickers must advance the original run to its blocked output boundary");
            pendingRun = run().save();
            blocked();
        }

        private void blocked() {
            helper.assertTrue(
                    run() != null && run().save().equals(pendingRun) && starts == 1 && ticks == 3 && finishes == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 0 && fluidOutput.resources().fluidTank().getFluidAmount() == 0,
                    "Native output blockage must preserve the full paid run despite ongoing natural world-pool simulation");
            accounted(-7, 0);
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                var stack = output.resources().inventory().getStackInSlot(slot);
                helper.assertTrue(stack.is(Items.STONE) && stack.getCount() == 64, "Blocked native inventory changed");
            }
        }

        private void release() {
            helper.assertTrue(naturalCycles >= 3, "The blocked paid run must span multiple genuine upstream natural cycles");
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                output.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
            }
        }

        private void finished() {
            helper.assertTrue(
                    run() == null && starts == 1 && ticks == 3 && finishes == 1 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 0 && output.resources().inventory().getStackInSlot(0).is(Items.DIAMOND) && output.resources().inventory().getStackInSlot(0).getCount() == 1 && FluidStack.matches(fluidOutput.resources().fluidTank().getFluid(), new FluidStack(Fluids.LAVA, 3)),
                    "Native and actual world outputs plus lifecycle must commit exactly once while natural simulation continues");
            accounted(-7, 9);
            for (int slot = 1; slot < output.resources().inventory().getSlots(); slot++) {
                helper.assertTrue(
                        output.resources().inventory().getStackInSlot(slot).isEmpty(),
                        "Natural cycles cannot replay native output into another slot");
            }
            for (var pool : pools) {
                var encoded = AuraData.CODEC.codec().encodeStart(NbtOps.INSTANCE, pool.data).getOrThrow();
                var restored = AuraData.CODEC.codec().parse(NbtOps.INSTANCE, encoded).getOrThrow();
                helper.assertTrue(
                        restored.isInitialized() && restored.getBase() == 100 && restored.getVis() == pool.data.getVis() && restored.getFlux() == pool.data.getFlux(),
                        "Native AuraData save codec must preserve current nonzero-base live balances");
            }
            ModularMachine.LOGGER.info(
                    "Natural aura acceptance {} owner={} kind={} cycles={} naturalVis={} naturalFlux={} neighborCredit={} source={} destination={} events={}/{}/{}",
                    machine,
                    origin,
                    flux ? "flux" : "vis",
                    naturalCycles,
                    naturalVis,
                    naturalFlux,
                    diffusionToNeighbor,
                    amount(source),
                    amount(destination),
                    starts,
                    ticks,
                    finishes);
        }

        private void captureNaturalBefore() {
            beforeVis = total(false);
            beforeFlux = total(true);
            neighborBeforeCycle = amount(neighbor);
            pools.forEach(pool -> {
                var account = poolAccounting.get(pool);
                account[4] = pool.data.getVis();
                account[5] = pool.data.getFlux();
            });
        }

        private void captureNaturalAfter() {
            naturalVis += total(false) - beforeVis;
            naturalFlux += total(true) - beforeFlux;
            // Upstream grants at most 0.25 Vis regeneration or 0.5 Flux floor per cycle
            // without transfer.
            // Only credit the observed excess, so a neighbor's own regeneration cannot
            // prove diffusion.
            diffusionToNeighbor += Math.max(0, amount(neighbor) - neighborBeforeCycle - (flux ? 0.5 : 0.25));
            pools.forEach(pool -> {
                var account = poolAccounting.get(pool);
                account[2] += pool.data.getVis() - account[4];
                account[3] += pool.data.getFlux() - account[5];
            });
            naturalCycles++;
        }

        private void accounted(double inputDelta, double outputDelta) {
            close(
                    total(false),
                    initialVis + naturalVis + (flux ? 0 : inputDelta + outputDelta),
                    "Vis natural and recipe deltas must stay separate");
            close(
                    total(true),
                    initialFlux + naturalFlux + (flux ? inputDelta + outputDelta : 0),
                    "Flux natural and recipe deltas must stay separate");
            for (var pool : pools) {
                var account = poolAccounting.get(pool);
                double recipeDelta = pool == source ? inputDelta : pool == destination ? outputDelta : 0;
                close(
                        pool.data.getVis(),
                        account[0] + account[2] + (flux ? 0 : recipeDelta),
                        "Each physical Vis pool must retain its separately measured natural and recipe deltas at " + pool.chunk
                                .getPos());
                close(
                        pool.data.getFlux(),
                        account[1] + account[3] + (flux ? recipeDelta : 0),
                        "Each physical Flux pool must retain its separately measured natural and recipe deltas at " + pool.chunk
                                .getPos());
            }
            helper.assertTrue(
                    pools.stream().allMatch(
                            pool -> pool.chunk.getExistingData(TTAttachments.AURA.get()).orElse(null) == pool.data && pool.data.isInitialized() && pool.data.getBase() == 100),
                    "Production must retain actual upstream attachment identities and nonzero bases");
        }

        private double total(boolean selectFlux) {
            return pools.stream().mapToDouble(pool -> selectFlux ? pool.data.getFlux() : pool.data.getVis()).sum();
        }

        private double amount(Pool pool) {
            return flux ? pool.data.getFlux() : pool.data.getVis();
        }

        private void close(double actual, double expected, String message) {
            helper
                    .assertTrue(Math.abs(actual - expected) <= 0.0002, message + ": expected=" + expected + ", actual=" + actual);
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

        private void cleanup() {
            observing = false;
            if (oldParticipant != null) {
                oldParticipant.resolve(false);
            }
            if (oldPlan != null) {
                oldPlan.close();
            }
            var level = helper.getLevel();
            for (var position : placed) {
                if (level.getBlockEntity(position) instanceof MachineHatchBlockEntity hatch && hatch.resources().kind().resource() == ResourceType.ITEM) {
                    for (int slot = 0; slot < hatch.resources().inventory().getSlots(); slot++) {
                        hatch.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
                    }
                }
                level.removeBlock(position, false);
            }
            for (var pool : pools) {
                if (pool.previous == null) {
                    pool.chunk.removeData(TTAttachments.AURA.get());
                } else {
                    pool.chunk.setData(TTAttachments.AURA.get(), pool.previous);
                }
                pool.chunk.setUnsaved(true);
                level.setChunkForced(pool.chunk.getPos().x, pool.chunk.getPos().z, pool.forced);
            }
        }
    }

    private record Pool(LevelChunk chunk, AuraData previous, AuraData data, boolean forced) {}
}
