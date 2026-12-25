package com.lw.modularmachine.machine.recipe.allocation;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Actual owner tickers and real non-equivalent graphs; timing is a local
 * diagnostic, not a comparison benchmark.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_solver_owner_load")
@PrefixGameTestTemplate(false)
public final class SolverOwnerLoadGameTests {

    private static final String BATCH = "solver_owner_load";
    private static final String THREAD = "owner_load";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_solver_owner_load");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_solver_owner_load");
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:solver_owner_load");
    private static final int OWNERS = 24;
    private static final int SUPPLIES = 256;
    private static final int ROWS = 64;
    private static final int DURATION = 5;
    private static final int WORK = 64;
    private static final int CANCEL_COUNT = 4;
    private static final BlockPos ORIGIN = new BlockPos(160_008, 80, 160_008);
    private static final int[][] OFFSETS = { { -1, 0, 1 }, { 1, 0, 1 }, { 0, 1, 1 }, { 0, -1, 1 }, { -1, 1, 1 }, { 1, -1, 1 } };
    private static final String[] HATCHES = { "item_input_bus_normal", "item_output_bus_normal", "fluid_input_hatch_normal",
            "fluid_output_hatch_normal", "energy_input_hatch_normal", "energy_output_hatch_normal" };
    private static Scenario active;

    private SolverOwnerLoadGameTests() {}

    @SubscribeEvent
    public static void beforeServerTick(ServerTickEvent.Pre event) {
        if (active != null) {
            active.tickStarted = System.nanoTime();
        }
    }

    @SubscribeEvent
    public static void afterServerTick(ServerTickEvent.Post event) {
        if (active != null && active.tickStarted != 0) {
            active.sample(System.nanoTime() - active.tickStarted);
        }
    }

    @AfterBatch(batch = BATCH)
    public static void cleanWorldAndRestoreConfiguration(ServerLevel level) {
        if (active != null) {
            active.close();
            active = null;
        }
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 6000)
    public static void twenty_four_real_owners_queue_cancel_pay_and_finish_under_actual_graph_pressure(GameTestHelper helper) {
        helper.assertTrue(active == null, "The load fixture must run once in an isolated namespace");
        active = new Scenario(helper);
        var scenario = active;
        helper.startSequence().thenExecute(scenario::buildNextOwners).thenWaitUntil(scenario::ready)
                .thenExecute(scenario::release).thenWaitUntil(scenario::pressured).thenExecute(scenario::cancelOwners)
                .thenWaitUntil(scenario::completed).thenExecuteAfter(16, scenario::completed)
                .thenExecute(scenario::removeSurvivors).thenExecuteAfter(8, scenario::released).thenExecute(scenario::close)
                .thenExecuteAfter(2, scenario::cleaned).thenSucceed();
    }

    private static final class Owner {

        private final int id;
        private final StructureService.StructureSubject controller;
        private final long placedTick;
        private MachineHatchBlockEntity input;
        private MachineHatchBlockEntity output;
        private long initialRevision;
        private boolean seeded;
        private int started;
        private int ticks;
        private int finished;
        private long startTick = -1;
        private long finishTick = -1;
        private UUID run;
        private boolean cancelled;

        private Owner(int id, StructureService.StructureSubject controller, long placedTick) {
            this.id = id;
            this.controller = controller;
            this.placedTick = placedTick;
        }

        private boolean ready() {
            return controller instanceof FactoryControllerBlockEntity factory ? factory
                    .canCommitStructure() : ((MachineControllerBlockEntity) controller).canCommitStructure();
        }

        private FrozenRecipeRun running() {
            return controller instanceof FactoryControllerBlockEntity factory ? factory.run(THREAD)
                    .orElse(null) : ((MachineControllerBlockEntity) controller).runningRecipe().orElse(null);
        }
    }

    private record Admission(String state, long bytes, Object request) {}

    private static final class Scenario implements AutoCloseable {

        private final GameTestHelper helper;
        private final ServerLevel level;
        private final List<Owner> owners = new ArrayList<>();
        private final Map<BlockPos, Owner> byPosition = new HashMap<>();
        private final Map<Integer, Admission> pressureAdmissions = new HashMap<>();
        private final Set<Long> forcedChunks = new LinkedHashSet<>();
        private final List<Long> setupIntervals = new ArrayList<>();
        private final List<Long> loadIntervals = new ArrayList<>();
        private final int savedOrdinaryWork;
        private final int savedFactoryWork;
        private long tickStarted;
        private long releaseTick = -1;
        private long pressureTick = -1;
        private long allCompletedTick = -1;
        private long peakReserved;
        private int peakWaiting;
        private long heapAtRelease;
        private long peakHeap;
        private long gcAtRelease;
        private long pressureReserved;
        private int pressureWaiting;
        private int pressureActive;
        private long cancelledReserved;
        private int cancelledWaiters;
        private boolean built;
        private boolean removed;
        private boolean closed;

        private Scenario(GameTestHelper helper) {
            this.helper = helper;
            level = helper.getLevel();
            helper.assertTrue(
                    ItemSolverMemoryAdmission.SHARED.reservedBytes() == 0 && ItemSolverMemoryAdmission.SHARED.waitingCount() == 0,
                    "Run the actual-graph load namespace in isolation, with an initially empty production pool");
            helper.assertTrue(
                    MachineConfig.SPEC.isLoaded() && MachineConfig.ITEM_INPUT_BUS_SLOTS.get("normal").get() == SUPPLIES,
                    "Start a fresh JVM with i8-owner-load-1207.init.gradle and COMMON input normal=256; world-restart values cannot be changed by this running test");
            savedOrdinaryWork = MachineConfig.RECIPE_OUTPUT_WORK.get();
            savedFactoryWork = MachineConfig.FACTORY_SEARCH_WORK.get();
            MachineConfig.RECIPE_OUTPUT_WORK.set(WORK);
            MachineConfig.FACTORY_SEARCH_WORK.set(WORK);
            RecipeLifecycleEvents.register(
                    OBSERVER,
                    EnumSet.of(
                            RecipeLifecycleEvents.Type.STARTED,
                            RecipeLifecycleEvents.Type.TICK,
                            RecipeLifecycleEvents.Type.FINISHED),
                    context -> {
                        var owner = byPosition.get(context.controllerPosition());
                        if (owner == null || !context.machine().equals(MACHINE)) {
                            return;
                        }
                        switch (context.type()) {
                            case STARTED -> {
                                owner.started += context.after().size();
                                owner.startTick = context.tick();
                                owner.run = context.after().getFirst().runId();
                            }
                            case TICK -> owner.ticks += context.after().size();
                            case FINISHED -> {
                                owner.finished += context.before().size();
                                owner.finishTick = context.tick();
                            }
                            default -> throw new IllegalStateException("Unexpected subscribed owner-load event");
                        }
                    });
        }

        private void buildNextOwners() {
            // This method is scheduled once per real tick, outside the retrying
            // thenWaitUntil predicate. A setup assertion must fail the test once.
            for (var owner : owners) {
                if (!owner.seeded) {
                    seedOwner(owner);
                }
            }
            if (owners.size() == OWNERS) {
                built = true;
                return;
            }
            for (int build = 0; build < 2 && owners.size() < OWNERS; build++) {
                buildOwner(owners.size());
            }
            helper.runAfterDelay(1, this::buildNextOwners);
        }

        private void buildOwner(int id) {
            var origin = ORIGIN.offset(id % 6 * 8, 0, id / 6 * 8);
            long chunk = ChunkPos.asLong(origin.getX() >> 4, origin.getZ() >> 4);
            if (forcedChunks.add(chunk)) {
                level.setChunkForced(origin.getX() >> 4, origin.getZ() >> 4, true);
            }
            level.getChunkAt(origin);
            level.removeBlock(origin, false);
            level.removeBlock(origin.below(), false);
            for (var offset : OFFSETS) {
                var position = origin.offset(offset[0], offset[1], offset[2]);
                clearHatchInventory(position);
                level.removeBlock(position, false);
            }
            level.setBlockAndUpdate(
                    origin,
                    id % 2 == 0 ? MachineControllerBlock.withOrientation(
                            MachineRegistries.CONTROLLER.get().defaultBlockState(),
                            MachineOrientation.IDENTITY) :
                            FactoryControllerBlock.withOrientation(
                                    MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                                    MachineOrientation.IDENTITY));
            var controller = (StructureService.StructureSubject) level.getBlockEntity(origin);
            helper.assertTrue(controller != null, "The real load controller must be created at placement");
            var owner = new Owner(id, controller, level.getGameTime());
            owners.add(owner);
            byPosition.put(origin, owner);
            level.setBlockAndUpdate(
                    origin.below(),
                    Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.CEILING)
                            .setValue(LeverBlock.POWERED, true));
            helper.assertValueEqual(
                    level.getDirectSignalTo(origin),
                    15,
                    "Every owner must actually be strongly paused during setup");
            for (int index = 0; index < OFFSETS.length; index++) {
                level.setBlockAndUpdate(
                        origin.offset(OFFSETS[index][0], OFFSETS[index][1], OFFSETS[index][2]),
                        MachineRegistries.HATCHES.get(HATCHES[index]).get().defaultBlockState());
            }
            if (controller instanceof FactoryControllerBlockEntity factory) {
                factory.bindMachine(MACHINE);
                factory.threadConfiguration().replaceThreads(
                        List.of(
                                new FactoryThreadState(
                                        THREAD,
                                        MACHINE,
                                        RECIPE,
                                        true,
                                        0,
                                        1,
                                        0,
                                        FactoryThreadState.State.IDLE,
                                        FactoryThreadState.Reason.NONE,
                                        0,
                                        UpgradeSnapshot.identity(0))));
            } else {
                ((MachineControllerBlockEntity) controller).bindMachine(MACHINE);
            }
        }

        private void seedOwner(Owner owner) {
            helper.assertTrue(
                    level.getGameTime() > owner.placedTick,
                    "Defer real input setup until at least one world tick after placement");
            var origin = owner.controller.structurePosition();
            owner.input = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 0, 1));
            owner.output = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(1, 0, 1));
            helper.assertTrue(
                    owner.input != null && owner.output != null,
                    "Actual load ports must be initialized after placement");
            helper.assertValueEqual(
                    owner.input.resources().inventory().getSlots(),
                    SUPPLIES,
                    "Use the real configured 256-slot input bus");
            helper.assertValueEqual(
                    owner.input.resources().inventory().writableSlots(),
                    SUPPLIES,
                    "The load uses receiving slots, not synthetic tail storage");
            for (int slot = 0; slot < SUPPLIES; slot++) {
                var stack = new ItemStack(Items.IRON_INGOT);
                stack.set(DataComponents.CUSTOM_NAME, Component.literal("load owner " + owner.id + " supply " + slot));
                owner.input.resources().inventory().setStackInSlot(slot, stack);
            }
            owner.initialRevision = owner.input.resources().resourceRevision();
            owner.seeded = true;
        }

        private void ready() {
            helper.assertTrue(
                    built && owners.size() == OWNERS,
                    "Build and initialize two real owners per tick without retrying a failed placement");
            StructureService.advance(level, 2048, 128, 50_000_000L);
            for (var owner : owners) {
                helper.assertTrue(owner.ready(), "All actual owner structures must settle across real ticks: " + owner.id);
                var definition = MachineRecipeService.catalogFor(owner.controller).orElseThrow().definition(RECIPE.toString());
                helper.assertTrue(
                        definition != null && definition.inputs().size() == ROWS,
                        "The published source must retain all 64 mixed rows for owner " + owner.id);
                unpaid(owner);
            }
        }

        private void release() {
            noDroppedItems();
            helper.assertTrue(
                    ItemSolverMemoryAdmission.SHARED.reservedBytes() == 0 && ItemSolverMemoryAdmission.SHARED.waitingCount() == 0,
                    "Strongly paused owners must not preallocate their search graph");
            heapAtRelease = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
            peakHeap = heapAtRelease;
            gcAtRelease = gcCollections();
            releaseTick = level.getGameTime();
            for (var owner : owners) {
                level.setBlockAndUpdate(owner.controller.structurePosition().below(), Blocks.AIR.defaultBlockState());
                helper.assertValueEqual(
                        level.getDirectSignalTo(owner.controller.structurePosition()),
                        0,
                        "Release each real owner through the normal redstone gate");
            }
        }

        private void pressured() {
            sameBudget();
            var observed = new HashMap<Integer, Admission>();
            int activeRequests = 0;
            int waitingRequests = 0;
            long actualReserved = 0;
            for (var owner : owners) {
                unpaid(owner);
                var admission = admission(owner);
                helper.assertTrue(
                        admission != null && (admission.state().equals("ACTIVE") || admission.state().equals("WAITING")),
                        "All 24 real owner solvers must reach shared admission before cancellation; owner=" + owner.id + " observed=" + (admission == null ? "not-yet-created" : admission
                                .state()));
                observed.put(owner.id, admission);
                if (admission.state().equals("ACTIVE")) {
                    activeRequests++;
                    actualReserved += admission.bytes();
                } else {
                    waitingRequests++;
                }
            }
            pressureReserved = ItemSolverMemoryAdmission.SHARED.reservedBytes();
            pressureWaiting = ItemSolverMemoryAdmission.SHARED.waitingCount();
            helper.assertTrue(
                    activeRequests + waitingRequests == OWNERS && activeRequests >= 2 && waitingRequests >= 2 && actualReserved == pressureReserved && waitingRequests == pressureWaiting && pressureReserved > ItemSolverMemoryAdmission.CACHE_HIGH_WATER_BYTES,
                    "Every actual owner request must account for the unchanged shared pool, including at least two active and two waiting graphs");
            pressureAdmissions.clear();
            pressureAdmissions.putAll(observed);
            pressureActive = activeRequests;
            pressureTick = level.getGameTime();
            ModularMachine.LOGGER.info(
                    "MMCE_OWNER_LOAD_PRESSURE owners={} supplies={} rows={} releaseTick={} pressureTick={} active={} reserved={} waiting={} everyOwnerRequestVerified=true",
                    OWNERS,
                    SUPPLIES,
                    ROWS,
                    releaseTick,
                    pressureTick,
                    pressureActive,
                    pressureReserved,
                    pressureWaiting);
        }

        private void cancelOwners() {
            var selected = new ArrayList<Owner>();
            for (String state : List.of("ACTIVE", "WAITING")) {
                int selectedInState = 0;
                for (var owner : owners) {
                    if (pressureAdmissions.get(owner.id).state().equals(state) && selectedInState < 2) {
                        selected.add(owner);
                        selectedInState++;
                    }
                }
                helper.assertValueEqual(selectedInState, 2, "Choose two real owner requests in actual state " + state);
            }
            helper.assertValueEqual(selected.size(), CANCEL_COUNT, "Cancel four owners selected by actual admission state");
            for (var owner : selected) {
                unpaid(owner);
                var expected = pressureAdmissions.get(owner.id);
                var current = admission(owner);
                helper.assertTrue(
                        current != null && current.request() == expected.request() && current.state().equals(expected.state()),
                        "Cancellation must target the same real active or queued owner request that was observed");
                long beforeBytes = ItemSolverMemoryAdmission.SHARED.reservedBytes();
                int beforeWaiters = ItemSolverMemoryAdmission.SHARED.waitingCount();
                owner.cancelled = true;
                removeController(owner);
                long releasedBytes = beforeBytes - ItemSolverMemoryAdmission.SHARED.reservedBytes();
                int removedWaiters = beforeWaiters - ItemSolverMemoryAdmission.SHARED.waitingCount();
                helper.assertValueEqual(
                        releasedBytes,
                        expected.state().equals("ACTIVE") ? expected.bytes() : 0L,
                        "Real teardown releases exactly the selected active owner's accounted graph");
                helper.assertValueEqual(
                        removedWaiters,
                        expected.state().equals("WAITING") ? 1 : 0,
                        "Real teardown removes exactly the selected queued owner's request");
                cancelledReserved += releasedBytes;
                cancelledWaiters += removedWaiters;
                unpaid(owner);
                ModularMachine.LOGGER.info(
                        "MMCE_OWNER_LOAD_CANCEL_OWNER id={} admission={} accountedBytes={} releasedBytes={} removedWaiters={}",
                        owner.id,
                        expected.state(),
                        expected.bytes(),
                        releasedBytes,
                        removedWaiters);
            }
            helper.assertTrue(
                    cancelledReserved > 0 && cancelledWaiters > 0,
                    "Real cancellation must exercise both active graph release and removal of queued requests");
            ModularMachine.LOGGER.info(
                    "MMCE_OWNER_LOAD_CANCEL owners={} releasedBytes={} removedWaiters={} reserved={} waiting={}",
                    CANCEL_COUNT,
                    cancelledReserved,
                    cancelledWaiters,
                    ItemSolverMemoryAdmission.SHARED.reservedBytes(),
                    ItemSolverMemoryAdmission.SHARED.waitingCount());
        }

        private void completed() {
            sameBudget();
            for (var owner : owners) {
                if (owner.cancelled) {
                    unpaid(owner);
                    continue;
                }
                helper.assertTrue(
                        owner.started <= 1 && owner.finished <= 1 && owner.ticks <= DURATION,
                        "A surviving owner replayed start, paid tick, or finish: " + owner.id);
                if (owner.started == 0) {
                    unpaid(owner);
                }
                helper.assertTrue(
                        owner.started == 1 && owner.ticks == DURATION && owner.finished == 1 && owner.running() == null && owner.run != null && owner.startTick >= pressureTick && owner.finishTick >= owner.startTick + DURATION,
                        "Each surviving real owner must eventually start and finish once: " + owner.id + " started=" + owner.started + " ticks=" + owner.ticks + " finished=" + owner.finished);
                for (int slot = 0; slot < SUPPLIES; slot++) {
                    helper.assertTrue(
                            owner.input.resources().inventory().getStackInSlot(slot).isEmpty(),
                            "All 64x4 mixed input units must be paid from the actual bus: " + owner.id + "/" + slot);
                }
                var product = owner.output.resources().inventory().getStackInSlot(0);
                helper.assertTrue(
                        product.is(Items.DIAMOND) && product.getCount() == 1,
                        "Complete production must deliver one actual output to owner " + owner.id);
                for (int slot = 1; slot < owner.output.resources().inventory().getSlots(); slot++) {
                    helper.assertTrue(
                            owner.output.resources().inventory().getStackInSlot(slot).isEmpty(),
                            "No other physical output may receive a replayed product: " + owner.id);
                }
            }
            if (allCompletedTick < 0) {
                allCompletedTick = level.getGameTime();
            }
        }

        private void unpaid(Owner owner) {
            helper.assertTrue(
                    owner.running() == null && owner.started == 0 && owner.ticks == 0 && owner.finished == 0,
                    "An unpaid or cancelled graph cannot install a run or notify lifecycle listeners: " + owner.id);
            helper.assertValueEqual(
                    owner.input.resources().resourceRevision(),
                    owner.initialRevision,
                    "An unpaid or cancelled input bus must keep its actual revision: " + owner.id);
            for (int slot = 0; slot < SUPPLIES; slot++) {
                var stack = owner.input.resources().inventory().getStackInSlot(slot);
                helper.assertTrue(
                        stack.is(Items.IRON_INGOT) && stack.getCount() == 1 && stack.getHoverName().getString().equals("load owner " + owner.id + " supply " + slot),
                        "A pending or cancelled graph changed a physical component variant: " + owner.id + "/" + slot);
            }
            for (int slot = 0; slot < owner.output.resources().inventory().getSlots(); slot++) {
                helper.assertTrue(
                        owner.output.resources().inventory().getStackInSlot(slot).isEmpty(),
                        "An unpaid or cancelled owner must not receive an output: " + owner.id);
            }
        }

        private void sameBudget() {
            helper.assertTrue(
                    MachineConfig.RECIPE_OUTPUT_WORK.get() == WORK && MachineConfig.FACTORY_SEARCH_WORK.get() == WORK,
                    "Retained real searches must keep the original work allowance throughout the history");
            helper.assertTrue(
                    ItemSolverMemoryAdmission.SHARED.reservedBytes() <= ItemSolverMemoryAdmission.SHARED_BYTES,
                    "This normal-size graph workload must stay inside the production 64 MiB reservation pool");
        }

        private void sample(long nanos) {
            if (releaseTick < 0) {
                setupIntervals.add(nanos);
            } else if (!removed) {
                loadIntervals.add(nanos);
                peakReserved = Math.max(peakReserved, ItemSolverMemoryAdmission.SHARED.reservedBytes());
                peakWaiting = Math.max(peakWaiting, ItemSolverMemoryAdmission.SHARED.waitingCount());
                peakHeap = Math.max(peakHeap, ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed());
            }
        }

        private void removeSurvivors() {
            for (var owner : owners) {
                removeController(owner);
            }
            removed = true;
            helper.assertTrue(
                    ItemSolverMemoryAdmission.SHARED.reservedBytes() == 0 && ItemSolverMemoryAdmission.SHARED.waitingCount() == 0,
                    "Real teardown must close every retained solver, cache, and waiter before metrics are reported");
        }

        private void released() {
            helper.assertTrue(
                    removed && ItemSolverMemoryAdmission.SHARED.reservedBytes() == 0 && ItemSolverMemoryAdmission.SHARED.waitingCount() == 0,
                    "The empty pool must remain empty eight ticks after repeated owner teardown");
            completed();
            for (var owner : owners) {
                ModularMachine.LOGGER.info(
                        "MMCE_OWNER_LOAD_OWNER id={} factory={} cancelled={} startTick={} finishTick={} run={} started={} ticks={} finished={}",
                        owner.id,
                        owner.controller instanceof FactoryControllerBlockEntity,
                        owner.cancelled,
                        owner.startTick,
                        owner.finishTick,
                        owner.run,
                        owner.started,
                        owner.ticks,
                        owner.finished);
            }
        }

        private void cleaned() {
            helper.assertTrue(
                    closed && removed && ItemSolverMemoryAdmission.SHARED.reservedBytes() == 0 && ItemSolverMemoryAdmission.SHARED.waitingCount() == 0,
                    "Fixture cleanup must keep every actual owner reservation and waiter released");
            helper.assertTrue(
                    MachineConfig.RECIPE_OUTPUT_WORK.get() == savedOrdinaryWork && MachineConfig.FACTORY_SEARCH_WORK.get() == savedFactoryWork,
                    "Fixture cleanup must restore both unchanged production work settings");
            noDroppedItems();
            long heapNow = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed();
            ModularMachine.LOGGER.info(
                    "MMCE_OWNER_LOAD_RESULT passed=true owners={} completed={} cancelled={} supplies={} rows={} work={} releaseTick={} pressureTick={} completedTick={} peakReserved={} peakWaiting={} heapRelease={} heapPeak={} heapAfterTeardown={} gcCollections={} intervalSamples={} intervalP50Nanos={} intervalP95Nanos={} intervalP99Nanos={} intervalMaxNanos={} setupSamples={} setupP50Nanos={} droppedItemsBeforeAndAfter=0 timing=ServerTickEvent.Pre/Post includesAcceptanceAssertions=true notOldVersionComparison=true notHeapLeakProof=true",
                    OWNERS,
                    OWNERS - CANCEL_COUNT,
                    CANCEL_COUNT,
                    SUPPLIES,
                    ROWS,
                    WORK,
                    releaseTick,
                    pressureTick,
                    allCompletedTick,
                    peakReserved,
                    peakWaiting,
                    heapAtRelease,
                    peakHeap,
                    heapNow,
                    gcCollections() - gcAtRelease,
                    loadIntervals.size(),
                    percentile(loadIntervals, 0.50),
                    percentile(loadIntervals, 0.95),
                    percentile(loadIntervals, 0.99),
                    percentile(loadIntervals, 1.0),
                    setupIntervals.size(),
                    percentile(setupIntervals, 0.50));
        }

        private void noDroppedItems() {
            var area = new AABB(
                    ORIGIN.getX() - 4,
                    level.getMinBuildHeight(),
                    ORIGIN.getZ() - 4,
                    ORIGIN.getX() + 44,
                    level.getMaxBuildHeight(),
                    ORIGIN.getZ() + 28);
            var dropped = level.getEntitiesOfClass(ItemEntity.class, area);
            helper.assertValueEqual(
                    dropped.size(),
                    0,
                    "The actual load area must contain no dropped ItemEntity pollution before production or after cleanup");
        }

        private void clearHatchInventory(BlockPos position) {
            if (level.getBlockEntity(position) instanceof MachineHatchBlockEntity hatch) {
                for (int slot = 0; slot < hatch.resources().inventory().getSlots(); slot++) {
                    hatch.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
                }
            }
        }

        private void removeController(Owner owner) {
            level.removeBlock(owner.controller.structurePosition(), false);
            if (owner.controller instanceof FactoryControllerBlockEntity factory) {
                factory.onChunkUnloaded();
                factory.setRemoved();
            } else {
                var ordinary = (MachineControllerBlockEntity) owner.controller;
                ordinary.onChunkUnloaded();
                ordinary.setRemoved();
            }
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            RecipeLifecycleEvents.remove(OBSERVER);
            for (var owner : owners) {
                removeController(owner);
                level.removeBlock(owner.controller.structurePosition().below(), false);
                for (var offset : OFFSETS) {
                    var position = owner.controller.structurePosition().offset(offset[0], offset[1], offset[2]);
                    // Cancellation assertions retain the input until this final cleanup.
                    // Removing a filled native bus would correctly drop every slot.
                    clearHatchInventory(position);
                    level.removeBlock(position, false);
                }
            }
            for (long chunk : forcedChunks) {
                var position = new ChunkPos(chunk);
                level.setChunkForced(position.x, position.z, false);
            }
            MachineConfig.RECIPE_OUTPUT_WORK.set(savedOrdinaryWork);
            MachineConfig.FACTORY_SEARCH_WORK.set(savedFactoryWork);
        }
    }

    /**
     * Read only the known owner-to-selected-input solver chain; never traverse
     * tickets, inventories, or world objects.
     */
    private static Admission admission(Owner owner) {
        Object search;
        if (owner.controller instanceof FactoryControllerBlockEntity factory) {
            var coordinator = readField(factory, "searchCoordinator");
            var searches = (Map<?, ?>) readField(coordinator, "searches");
            search = readField(searches.get(THREAD), "search");
        } else {
            search = readField(readField(owner.controller, "recipeSearch"), "recipeSearch");
        }
        for (int depth = 0; search != null && depth < 4; depth++) {
            var grouped = readField(search, "groupSearch");
            if (grouped == null) {
                var selectedInputs = readField(search, "selectedInputs");
                var reservation = readField(selectedInputs, "reservations");
                var cursor = readField(reservation, "ordinary");
                var solver = readField(cursor, "solver");
                var request = readField(solver, "memory");
                if (request == null) {
                    return null;
                }

                return new Admission(readField(request, "state").toString(), (long) readField(request, "bytes"), request);
            }
            search = grouped;
        }
        if (search != null) {
            throw new IllegalStateException("Owner load fixture exceeded its known bounded grouped-search chain");
        }

        return null;
    }

    private static Object readField(Object receiver, String name) {
        if (receiver == null) {
            return null;
        }
        try {
            var field = receiver.getClass().getDeclaredField(name);
            field.setAccessible(true);

            return field.get(receiver);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(
                    "Actual owner admission diagnostic field changed: " + receiver.getClass().getName() + "." + name,
                    failure);
        }
    }

    private static long gcCollections() {
        return ManagementFactory.getGarbageCollectorMXBeans().stream()
                .mapToLong(bean -> Math.max(0, bean.getCollectionCount())).sum();
    }

    private static long percentile(List<Long> values, double percentile) {
        if (values.isEmpty()) {
            return 0;
        }
        var sorted = values.stream().mapToLong(Long::longValue).sorted().toArray();

        return sorted[Math.min(sorted.length - 1, (int) Math.ceil(sorted.length * percentile) - 1)];
    }
}
