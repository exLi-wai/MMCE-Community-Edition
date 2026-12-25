package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.appliedthaumaturge.MeEssentiaHatch;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.blockentity.thaumaturge.EssentiaComponent;
import com.lw.modularmachine.blockentity.thaumaturge.PipeEssentiaHatch;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.blockentity.networking.CreativeEnergyCellBlockEntity;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import com.traverse.appliedthaumaturge.me.key.EssentiaKey;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Real Thaumaturge essentia hatches and native resources through the
 * ordinary/factory start, tick and finish engines.
 */
@GameTestHolder("mmcece_essentia_native_atomic")
@PrefixGameTestTemplate(false)
public final class EssentiaNativeAtomicGameTests {

    private static final String BATCH = "essentia_native_atomic";
    private static final String THREAD = "essentia_native";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_essentia_native_atomic");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_essentia_native_atomic");
    private static final ResourceLocation ME_MACHINE = ResourceLocation.parse("mmcece:test_me_essentia_native_atomic");
    private static final ResourceLocation ME_RECIPE = ResourceLocation
            .parse("mmcece:mmcece/test_me_essentia_native_atomic");
    private static final ResourceLocation ME_OUTPUT_MACHINE = ResourceLocation
            .parse("mmcece:test_me_essentia_output_native_atomic");
    private static final ResourceLocation ME_OUTPUT_RECIPE = ResourceLocation
            .parse("mmcece:mmcece/test_me_essentia_output_native_atomic");
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:essentia_native_atomic");
    private static final ResourceLocation ASPECT = ResourceLocation.parse("thaumaturge:aer");
    private static final Map<BlockPos, Counters> COUNTERS = new HashMap<>();

    private EssentiaNativeAtomicGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void removeObserver(ServerLevel level) {
        RecipeLifecycleEvents.remove(OBSERVER);
        COUNTERS.clear();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void ordinary_essentia_shortage_and_blocked_essentia_output_keep_native_resources_atomic(GameTestHelper helper) {
        verify(helper, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void factory_essentia_shortage_and_blocked_essentia_output_keep_native_resources_atomic(GameTestHelper helper) {
        verify(helper, true, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void ordinary_blocked_native_output_does_not_credit_essentia_or_fluid(GameTestHelper helper) {
        verify(helper, false, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void factory_blocked_native_output_does_not_credit_essentia_or_fluid(GameTestHelper helper) {
        verify(helper, true, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_actual_me_stock_shortage_and_blocked_essentia_output_remain_atomic(GameTestHelper helper) {
        verify(helper, false, true, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_actual_me_stock_shortage_and_blocked_essentia_output_remain_atomic(GameTestHelper helper) {
        verify(helper, true, true, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_actual_me_stock_and_blocked_native_output_remain_atomic(GameTestHelper helper) {
        verify(helper, false, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_actual_me_stock_and_blocked_native_output_remain_atomic(GameTestHelper helper) {
        verify(helper, true, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_full_real_me_cell_and_output_buffer_resume_without_partial_native_outputs(GameTestHelper helper) {
        verify(helper, false, true, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_full_real_me_cell_and_output_buffer_resume_without_partial_native_outputs(GameTestHelper helper) {
        verify(helper, true, true, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_blocked_native_output_cannot_export_essentia_to_real_me_cell(GameTestHelper helper) {
        verify(helper, false, false, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_blocked_native_output_cannot_export_essentia_to_real_me_cell(GameTestHelper helper) {
        verify(helper, true, false, false, true);
    }

    private static void verify(GameTestHelper helper, boolean factory, boolean blockedEssentia) {
        verify(helper, factory, blockedEssentia, false);
    }

    private static void verify(GameTestHelper helper, boolean factory, boolean blockedEssentia, boolean meStock) {
        verify(helper, factory, blockedEssentia, meStock, false);
    }

    private static void verify(GameTestHelper helper, boolean factory, boolean blockedEssentia, boolean meStock, boolean meOutput) {
        var scenario = new Scenario(helper, factory, blockedEssentia, meStock, meOutput);
        helper.startSequence().thenWaitUntil(scenario::awaitProofs).thenExecute(scenario::startWithStaleEssentiaAndRetry)
                .thenWaitUntil(scenario::outputPending).thenExecuteAfter(8, scenario::stillBlocked)
                .thenExecute(scenario::releaseOutput).thenWaitUntil(scenario::finished).thenWaitUntil(scenario::exported)
                .thenExecuteAfter(8, scenario::finished).thenExecute(scenario::exported).thenSucceed();
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final ResourceLocation machine;
        private final ResourceLocation recipe;
        private final StructureService.StructureSubject owner;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity fluidInput;
        private final MachineHatchBlockEntity fluidOutput;
        private final MachineHatchBlockEntity energy;
        private final EssentiaComponent.Host essentiaInput;
        private final EssentiaComponent.Host essentiaOutput;
        private final Counters counters;
        private final DirectEssentiaNetwork network;
        private final DirectEssentiaNetwork outputNetwork;
        private final long fullOutputCapacity;
        private final boolean blockedEssentia;
        private long outputCapacity;
        private long networkFiller;
        private UUID runId;
        private CompoundTag pendingRun;

        private Scenario(GameTestHelper helper, boolean factory, boolean blockedEssentia, boolean meStock, boolean meOutput) {
            this.helper = helper;
            machine = meOutput ? ME_OUTPUT_MACHINE : meStock ? ME_MACHINE : MACHINE;
            recipe = meOutput ? ME_OUTPUT_RECIPE : meStock ? ME_RECIPE : RECIPE;
            counters = new Counters(machine);
            this.blockedEssentia = blockedEssentia;
            helper
                    .assertTrue(Mods.THAUMATURGE.isLoaded(), "The combined fixture requires actual Thaumaturge essentia hatches");
            helper.assertTrue(
                    !(meStock || meOutput) || Mods.AE2.isLoaded() && Mods.APPLIED_THAUMATURGE.isLoaded(),
                    "Direct stock production requires real AE2 and Applied Thaumaturge");
            helper.assertTrue(
                    MachineConfig.essentiaOutputFullAction().equals("halt"),
                    "This atomic blocked-output scenario requires the actual halt configuration");
            var level = helper.getLevel();
            var origin = helper.absolutePos(new BlockPos(7, 5, 7));
            level.setBlockAndUpdate(
                    origin,
                    factory ? FactoryControllerBlock.withOrientation(
                            MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                            MachineOrientation.IDENTITY) :
                            MachineControllerBlock.withOrientation(
                                    MachineRegistries.CONTROLLER.get().defaultBlockState(),
                                    MachineOrientation.IDENTITY));
            place(level, origin.offset(-1, 0, 1), "item_input_bus_normal");
            place(level, origin.offset(1, 0, 1), "item_output_bus_normal");
            place(level, origin.offset(0, 1, 1), "fluid_input_hatch_normal");
            place(level, origin.offset(0, -1, 1), "fluid_output_hatch_normal");
            place(level, origin.offset(-1, 1, 1), "energy_input_hatch_normal");
            level.setBlockAndUpdate(
                    origin.offset(-2, 1, 1),
                    (meStock ? MachineRegistries.ME_ESSENTIA_STOCK.get() : MachineRegistries.ESSENTIA_INPUT.get())
                            .defaultBlockState());
            level.setBlockAndUpdate(
                    origin.offset(2, 1, 1),
                    (meOutput ? MachineRegistries.ME_ESSENTIA_OUTPUT.get() : MachineRegistries.ESSENTIA_OUTPUT.get())
                            .defaultBlockState());
            owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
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
            input = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 0, 1));
            output = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(1, 0, 1));
            fluidInput = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(0, 1, 1));
            fluidOutput = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(0, -1, 1));
            energy = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 1, 1));
            essentiaInput = (EssentiaComponent.Host) level.getBlockEntity(origin.offset(-2, 1, 1));
            essentiaOutput = (EssentiaComponent.Host) level.getBlockEntity(origin.offset(2, 1, 1));
            fullOutputCapacity = essentiaOutput.totalSpace();
            network = meStock ? new DirectEssentiaNetwork(helper, origin, (MeEssentiaHatch) essentiaInput) : null;
            outputNetwork = meOutput ? new DirectEssentiaNetwork(
                    helper,
                    origin.offset(6, 0, 0),
                    (MeEssentiaHatch) essentiaOutput) : null;
            COUNTERS.put(origin, counters);
            RecipeLifecycleEvents.register(
                    OBSERVER,
                    EnumSet.of(
                            RecipeLifecycleEvents.Type.STARTED,
                            RecipeLifecycleEvents.Type.TICK,
                            RecipeLifecycleEvents.Type.FINISHED),
                    context -> {
                        var count = COUNTERS.get(context.controllerPosition());
                        if (count == null || !context.machine().equals(count.machine)) {
                            return;
                        }
                        switch (context.type()) {
                            case STARTED -> count.started += context.after().size();
                            case TICK -> count.ticks += context.after().size();
                            case FINISHED -> count.finished += context.before().size();
                            default -> throw new IllegalStateException("Unexpected subscribed event");
                        }
                    });
        }

        private void startWithStaleEssentiaAndRetry() {
            tick();
            helper.assertTrue(ready(), "The actual combined structure proof must remain current before stocking");
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD));
            setFluid(fluidInput.resources(), new FluidStack(Fluids.WATER, 5));
            helper.assertValueEqual(
                    energy.resources().energy().receiveEnergy(12, false),
                    12,
                    "Seed exactly three paid FE ticks");
            deliver(7);
            try (var search = search()) {
                var stale = selected(search);
                essentiaInput.acquire(ASPECT, -1).resolve(true);
                helper.assertTrue(
                        essentiaInput.available(ASPECT) == 6,
                        "A competing real Essentia payment must reduce the actual selected stock by exactly one");
                helper.assertTrue(!start(stale), "A prepared start accepted a now-short external Essentia witness");
            }
            helper.assertTrue(
                    run() == null && input.resources().inventory().getStackInSlot(0).is(Items.ECHO_SHARD) && input.resources().inventory().getStackInSlot(0).getCount() == 1 && fluidInput.resources().fluidTank().getFluidAmount() == 5 && energy.resources().energy().stored() == 12 && essentiaInput.available(ASPECT) == 6 && count(output, Items.DIAMOND) == 0 && fluidOutput.resources().fluidTank().getFluidAmount() == 0 && outputHeld() == 0 && counters.started == 0 && counters.ticks == 0 && counters.finished == 0,
                    "The rejected external start partially paid native Item/Fluid/FE, installed a run or emitted events");
            networkBalance(6);
            deliver(1);
            try (var search = search()) {
                helper.assertTrue(
                        start(selected(search)),
                        "The fresh complete native+Essentia startup failed through its real starter");
            }
            var paid = run();
            helper.assertTrue(
                    paid != null && paid.progress() == 0 && paid.parallelInstances() == 1 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && essentiaInput.available(ASPECT) == 0 && energy.resources().energy().stored() == 12 && counters.started == 1 && counters.ticks == 0 && counters.finished == 0,
                    "The retry did not install exactly one run with its full native and external startup debit");
            runId = paid.runId();
            if (blockedEssentia) {
                if (outputNetwork != null) {
                    networkFiller = outputNetwork.fillFiniteCell();
                }
                outputCapacity = essentiaOutput.totalSpace();
                helper.assertTrue(outputCapacity >= 9, "The actual output capacity must hold the recipe output");
                essentiaOutput.acquire(ASPECT, outputCapacity).resolve(true);
                helper.assertTrue(
                        outputHeld() == outputCapacity && essentiaOutput.totalSpace() == 0,
                        "Fill the actual Essentia output completely only after admission");
            } else {
                for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                    output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
                }
            }
        }

        private RecipeSearch search() {
            return owner instanceof FactoryControllerBlockEntity factory ? RecipeSearch.beginFactory(factory, THREAD)
                    .orElseThrow() : RecipeSearch.begin((MachineControllerBlockEntity) owner).orElseThrow();
        }

        private RecipeStartPlan selected(RecipeSearch search) {
            for (int visit = 0; visit < 100; visit++) {
                var result = search.advance(65_536);
                helper.assertTrue(
                        result.status() != RecipePlanner.Status.NO_MATCH,
                        "The published combined source did not match its complete stock");
                if (result.plan().isPresent()) {
                    var plan = result.plan().orElseThrow();
                    helper.assertTrue(
                            plan.recipe().id().equals(recipe.toString()),
                            "The combined fixture selected another source recipe");
                    return plan;
                }
            }
            throw new IllegalStateException("The stable combined recipe did not finish its real search");
        }

        private boolean start(RecipeStartPlan plan) {
            if (owner instanceof FactoryControllerBlockEntity factory) {
                var result = FactoryRecipeStarter.start(factory, THREAD, plan, 65_536);
                helper.assertTrue(
                        result != FactoryRecipeStarter.Result.BUSY && result != FactoryRecipeStarter.Result.CHECK_PENDING,
                        "The combined start must finish its full supplied work slice rather than appear rejected while pending: " + result);
                return result == FactoryRecipeStarter.Result.STARTED;
            }
            var result = AtomicRecipeStarter.start(plan, 65_536);
            helper.assertTrue(
                    result != AtomicRecipeStarter.Result.BUSY,
                    "The combined start must finish its full supplied work slice rather than appear rejected while pending");
            return result.committed();
        }

        private void outputPending() {
            tick();
            var pending = run();
            helper.assertTrue(
                    pending != null && pending.runId().equals(runId) && pending.pendingOutput() && pending.progress() == 3,
                    "The paid combined run has not reached its blocked complete-output boundary");
            pendingRun = pending.save();
            stillBlocked();
        }

        private void stillBlocked() {
            var pending = run();
            helper.assertTrue(
                    pending != null && pending.save().equals(pendingRun) && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 0 && essentiaInput.available(ASPECT) == 0 && fluidOutput.resources().fluidTank().getFluidAmount() == 0 && outputHeld() == (blockedEssentia ? outputCapacity : 0) && count(output, Items.DIAMOND) == 0 && count(output, Items.STONE) == (blockedEssentia ? 0 : 64 * output.resources().inventory().getSlots()) && counters.started == 1 && counters.ticks == 3 && counters.finished == 0,
                    "A blocked completion changed its paid run, repeated fees or partially credited another output resource");
            networkBalance(0);
            if (outputNetwork != null) {
                helper.assertValueEqual(
                        outputNetwork.actual(),
                        networkFiller,
                        "Blocked native or local Essentia output must not export any recipe output into the real ME cell");
            }
        }

        private void releaseOutput() {
            if (blockedEssentia) {
                if (outputNetwork != null) {
                    outputNetwork.clearFiniteCell(networkFiller);
                } else {
                    var aspect = EssentiaComponent.resolveAspect(helper.getLevel().registryAccess(), ASPECT);
                    helper.assertTrue(
                            ((PipeEssentiaHatch) essentiaOutput)
                                    .extract(aspect, (int) outputCapacity, Direction.NORTH, false) == outputCapacity,
                            "Drain exactly the fixture's blocking Essentia through its real conduit API");
                }
            } else {
                for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                    output.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
                }
            }
        }

        private void finished() {
            tick();
            helper.assertTrue(
                    run() == null && count(output, Items.DIAMOND) == 1 && count(output, Items.STONE) == 0 && FluidStack.matches(fluidOutput.resources().fluidTank().getFluid(), new FluidStack(Fluids.LAVA, 3)) && outputTotal() == (outputNetwork != null && blockedEssentia ? outputCapacity + 9 : 9) && essentiaInput.available(ASPECT) == 0 && energy.resources().energy().stored() == 0 && (!(essentiaOutput instanceof PipeEssentiaHatch pipe) || pipe.heldAspect(Direction.NORTH).unwrapKey().orElseThrow().location().equals(ASPECT)) && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && counters.started == 1 && counters.ticks == 3 && counters.finished == 1,
                    "The complete output set, run release and lifecycle did not commit exactly once after space recovered");
            networkBalance(0);
            if (network != null) {
                network.published(0);
            }
        }

        private long outputHeld() {
            return fullOutputCapacity - essentiaOutput.totalSpace();
        }

        private long outputTotal() {
            return outputHeld() + (outputNetwork == null ? 0 : outputNetwork.actual());
        }

        private void exported() {
            if (outputNetwork != null) {
                long expected = blockedEssentia ? outputCapacity + 9 : 9;
                helper.assertTrue(
                        outputHeld() == 0 && outputNetwork.actual() == expected,
                        "Normal hatch ticking must export the entire committed local stock into the actual finite ME cell");
                outputNetwork.published(expected);
            }
        }

        private FrozenRecipeRun run() {
            return owner instanceof FactoryControllerBlockEntity factory ? factory.run(THREAD)
                    .orElse(null) : ((MachineControllerBlockEntity) owner).runningRecipe().orElse(null);
        }

        private void tick() {
            if (owner instanceof FactoryControllerBlockEntity factory) {
                factory.serverTick();
            } else {
                ((MachineControllerBlockEntity) owner).serverTick();
            }
        }

        private void deliver(int amount) {
            if (network != null) {
                network.deliver(amount);
                return;
            }
            var conduit = (PipeEssentiaHatch) essentiaInput;
            var aspect = EssentiaComponent.resolveAspect(helper.getLevel().registryAccess(), ASPECT);
            helper.assertTrue(
                    aspect != null && conduit.request(ASPECT, amount, null) == amount,
                    "The actual input hatch must register precisely the fixture delivery demand");
            helper.assertValueEqual(
                    conduit.insert(aspect, amount, Direction.NORTH, false),
                    amount,
                    "Deliver only the requested real Essentia through its conduit API");
            helper.assertTrue(
                    conduit.outstandingRequest(ASPECT, null) == 0,
                    "Real fixture delivery must retire its exact request");
        }

        private void awaitProofs() {
            tick();
            if (network != null) {
                network.ready();
            }
            if (outputNetwork != null) {
                outputNetwork.ready();
            }
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
            helper.assertTrue(
                    ready() && MachineRecipeService.catalogFor(owner).orElseThrow().definition(recipe.toString()) != null,
                    "The combined fixture has not obtained its actual structure and published recipe proof");
        }

        private void networkBalance(long expected) {
            if (network != null) {
                network.balance(expected);
            }
        }

        private boolean ready() {
            return owner instanceof FactoryControllerBlockEntity factory ? factory
                    .canCommitStructure() : ((MachineControllerBlockEntity) owner).canCommitProduction();
        }
    }

    private static final class DirectEssentiaNetwork {

        private final GameTestHelper helper;
        private final MeEssentiaHatch hatch;
        private final DriveBlockEntity drive;
        private final CreativeEnergyCellBlockEntity power;
        private final EssentiaKey key;
        private final IActionSource action;

        private DirectEssentiaNetwork(GameTestHelper helper, BlockPos origin, MeEssentiaHatch hatch) {
            this.helper = helper;
            this.hatch = hatch;
            var level = helper.getLevel();
            // The drive's east side connects to the hatch; its north/front is not used.
            level.setBlockAndUpdate(origin.offset(-3, 1, 1), AEBlocks.DRIVE.block().defaultBlockState());
            level.setBlockAndUpdate(origin.offset(-3, 1, 2), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
            drive = (DriveBlockEntity) level.getBlockEntity(origin.offset(-3, 1, 1));
            power = (CreativeEnergyCellBlockEntity) level.getBlockEntity(origin.offset(-3, 1, 2));
            var cell = ResourceLocation.parse("appliedthaumaturge:essentia_cell_1k");
            helper.assertTrue(
                    BuiltInRegistries.ITEM.containsKey(cell),
                    "Use an actual registered finite Applied Thaumaturge storage cell");
            helper.assertTrue(
                    drive.getInternalInventory().insertItem(0, new ItemStack(BuiltInRegistries.ITEM.get(cell)), false).isEmpty(),
                    "The actual ME drive must accept the real empty Essentia cell");
            key = EssentiaKey.of(EssentiaComponent.resolveAspect(level.registryAccess(), ASPECT));
            action = IActionSource.ofMachine(hatch);
        }

        private void ready() {
            var node = hatch.getGridNode(Direction.WEST);
            helper.assertTrue(
                    node != null && node.isActive() && drive.getMainNode().isActive() && power.getMainNode().isActive(),
                    "Wait across actual ticks for power and channels on all physical ME nodes");
            var grid = node.getGrid();
            helper.assertTrue(
                    grid != null && drive.getMainNode().getGrid() == grid && power.getMainNode().getGrid() == grid && grid.getEnergyService().isNetworkPowered() && grid.getStorageService().getInventory().insert(key, 7, Actionable.SIMULATE, action) == 7,
                    "The physical grid must mount the actual finite cell and accept the complete Essentia input");
        }

        private void deliver(int amount) {
            var inventory = hatch.getGridNode(Direction.WEST).getGrid().getStorageService().getInventory();
            long before = inventory.extract(key, Long.MAX_VALUE, Actionable.SIMULATE, action);
            helper.assertValueEqual(
                    inventory.insert(key, amount, Actionable.MODULATE, action),
                    (long) amount,
                    "Insert the exact fixture delivery into the actual finite ME storage cell");
            balance(before + amount);
        }

        private void balance(long expected) {
            var grid = hatch.getGridNode(Direction.WEST).getGrid();
            var inventory = grid.getStorageService().getInventory();
            boolean sameAddress = hatch.resourceAddress() == inventory;
            long actual = inventory.extract(key, Long.MAX_VALUE, Actionable.SIMULATE, action);
            long published = grid.getStorageService().getCachedInventory().get(key);
            long available = hatch.available(ASPECT);
            helper.assertTrue(
                    sameAddress && actual == expected && available == expected,
                    "Actual ME balance mismatch: expected=" + expected + ", actual=" + actual + ", published=" + published + ", hatch=" + available + ", sameAddress=" + sameAddress);
        }

        private void published(long expected) {
            var grid = hatch.getGridNode(Direction.WEST).getGrid();
            helper.assertValueEqual(
                    grid.getStorageService().getCachedInventory().get(key),
                    expected,
                    "The real published ME stock must converge across actual ticks after the final payment");
        }

        private long actual() {
            return hatch.getGridNode(Direction.WEST).getGrid().getStorageService().getInventory()
                    .extract(key, Long.MAX_VALUE, Actionable.SIMULATE, action);
        }

        private long fillFiniteCell() {
            var inventory = hatch.getGridNode(Direction.WEST).getGrid().getStorageService().getInventory();
            helper.assertValueEqual(actual(), 0L, "The actual finite output cell must start empty");
            long accepted = inventory.insert(key, Long.MAX_VALUE, Actionable.MODULATE, action);
            helper.assertTrue(
                    accepted > 0 && actual() == accepted && inventory.insert(key, 1, Actionable.SIMULATE, action) == 0,
                    "Actually fill the finite Essentia cell and prove that its next real unit has no space");
            return accepted;
        }

        private void clearFiniteCell(long expected) {
            var inventory = hatch.getGridNode(Direction.WEST).getGrid().getStorageService().getInventory();
            helper.assertValueEqual(actual(), expected, "Blocked production must preserve the exact finite-cell filler");
            helper.assertValueEqual(
                    inventory.extract(key, expected, Actionable.MODULATE, action),
                    expected,
                    "Free precisely the separately accounted finite-cell filler through the actual grid inventory");
            helper.assertValueEqual(actual(), 0L, "The actual output cell must contain no remaining filler");
        }
    }

    private static void place(ServerLevel level, BlockPos position, String hatch) {
        level.setBlockAndUpdate(position, MachineRegistries.HATCHES.get(hatch).get().defaultBlockState());
    }

    private static int count(MachineHatchBlockEntity hatch, Item item) {
        int count = 0;
        for (int slot = 0; slot < hatch.resources().inventory().getSlots(); slot++) {
            var stack = hatch.resources().inventory().getStackInSlot(slot);
            if (stack.is(item)) {
                count += stack.getCount();
            }
        }
        return count;
    }

    private static final class Counters {

        private final ResourceLocation machine;
        private int started;
        private int ticks;
        private int finished;

        private Counters(ResourceLocation machine) {
            this.machine = machine;
        }
    }
}
