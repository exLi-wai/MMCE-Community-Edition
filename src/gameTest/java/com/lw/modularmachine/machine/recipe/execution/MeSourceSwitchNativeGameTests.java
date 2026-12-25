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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import appeng.api.config.Actionable;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGridConnection;
import appeng.api.networking.security.IActionSource;
import appeng.blockentity.networking.CreativeEnergyCellBlockEntity;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import com.traverse.appliedthaumaturge.me.key.EssentiaKey;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Actual AE grids and finite cells change underneath one unchanged pair of
 * production hatches.
 */
@GameTestHolder("mmcece_me_source_switch_native")
@PrefixGameTestTemplate(false)
public final class MeSourceSwitchNativeGameTests {

    private static final String BATCH = "me_source_switch_native";
    private static final String THREAD = "me_source_switch";
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:me_source_switch_native");
    private static final Map<BlockPos, Scenario> SCENARIOS = new HashMap<>();

    private MeSourceSwitchNativeGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void cleanup(ServerLevel level) {
        RecipeLifecycleEvents.remove(OBSERVER);
        SCENARIOS.values().forEach(Scenario::cleanup);
        SCENARIOS.clear();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_aer_real_grid_round_trip_and_paid_output_destination(GameTestHelper helper) {
        verify(helper, false, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_aer_real_grid_round_trip_and_paid_output_destination(GameTestHelper helper) {
        verify(helper, true, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_ignis_real_grid_round_trip_and_paid_output_destination(GameTestHelper helper) {
        verify(helper, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_ignis_real_grid_round_trip_and_paid_output_destination(GameTestHelper helper) {
        verify(helper, true, true);
    }

    private static void verify(GameTestHelper helper, boolean factory, boolean ignis) {
        var scenario = new Scenario(helper, factory, ignis);
        helper.startSequence().thenWaitUntil(scenario::ready).thenExecute(scenario::roundTripAndStart)
                .thenWaitUntil(scenario::pending).thenExecuteAfter(8, scenario::blocked).thenExecute(scenario::release)
                .thenWaitUntil(scenario::exported).thenExecute(scenario::returnToA).thenExecuteAfter(20, scenario::noReplay)
                .thenSucceed();
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final BlockPos origin;
        private final ResourceLocation machine;
        private final ResourceLocation recipe;
        private final ResourceLocation aspect;
        private final StructureService.StructureSubject owner;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity fluidInput;
        private final MachineHatchBlockEntity fluidOutput;
        private final MachineHatchBlockEntity energy;
        private final MeEssentiaHatch meInput;
        private final MeEssentiaHatch meOutput;
        private final Network first;
        private final Network second;
        private final List<BlockPos> placed = new ArrayList<>();
        private IGridConnection inputLink;
        private IGridConnection outputLink;
        private int starts;
        private int ticks;
        private int finishes;
        private UUID runId;
        private CompoundTag pendingRun;

        private Scenario(GameTestHelper helper, boolean factory, boolean ignis) {
            this.helper = helper;
            helper.assertTrue(
                    Mods.AE2.isLoaded() && Mods.THAUMATURGE.isLoaded() && Mods.APPLIED_THAUMATURGE.isLoaded(),
                    "Use actual AE2/Thaumaturge/Applied Thaumaturge network storage");
            int index = (factory ? 2 : 0) + (ignis ? 1 : 0);
            origin = new BlockPos(20008 + index * 128, 80, 20008);
            var fixture = "test_me_source_switch_" + (ignis ? "ignis" : "aer");
            machine = ResourceLocation.fromNamespaceAndPath("mmcece", fixture);
            recipe = ResourceLocation.fromNamespaceAndPath("mmcece", "mmcece/" + fixture);
            aspect = ResourceLocation.parse(ignis ? "thaumaturge:ignis" : "thaumaturge:aer");
            var level = helper.getLevel();
            level.setChunkForced(origin.getX() >> 4, origin.getZ() >> 4, true);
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
            level.setBlockAndUpdate(origin.offset(-2, 1, 1), MachineRegistries.ME_ESSENTIA_STOCK.get().defaultBlockState());
            level.setBlockAndUpdate(origin.offset(2, 1, 1), MachineRegistries.ME_ESSENTIA_OUTPUT.get().defaultBlockState());
            placed.add(origin.offset(-2, 1, 1));
            placed.add(origin.offset(2, 1, 1));
            meInput = (MeEssentiaHatch) level.getBlockEntity(origin.offset(-2, 1, 1));
            meOutput = (MeEssentiaHatch) level.getBlockEntity(origin.offset(2, 1, 1));
            first = new Network(origin.offset(-6, 0, 5), "1k");
            second = new Network(origin.offset(5, 0, 5), "4k");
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
            first.ready();
            second.ready();
            helper.assertTrue(
                    meInput.getGridNode(Direction.UP) != null && meOutput.getGridNode(Direction.UP) != null,
                    "Wait for actual production hatch nodes");
            if (inputLink == null) {
                connect(first);
            }
            helper.assertTrue(
                    meInput.getGridNode(Direction.UP).isActive() && meOutput.getGridNode(Direction.UP).isActive(),
                    "Wait for real power/channel readiness after attaching the production hatches");
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
            boolean ready = owner instanceof FactoryControllerBlockEntity factory ? factory
                    .canCommitStructure() : ((MachineControllerBlockEntity) owner).canCommitProduction();
            helper.assertTrue(
                    ready && MachineRecipeService.catalogFor(owner).filter(catalog -> catalog.definition(recipe.toString()) != null)
                            .isPresent(),
                    "Wait for actual structure and published recipe proofs");
        }

        private void roundTripAndStart() {
            first.insert(aspect, 7);
            second.insert(aspect, 7);
            var sentinel = sentinel();
            first.insert(sentinel, 11);
            second.insert(sentinel, 11);
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD));
            setFluid(fluidInput.resources(), new FluidStack(Fluids.WATER, 5));
            helper.assertValueEqual(
                    energy.resources().energy().receiveEnergy(12, false),
                    12,
                    "Seed exactly three actual FE ticks");
            var originalAddress = meInput.resourceAddress();
            try (var search = search()) {
                var stale = selected(search);
                var ticket = stale.checkedTicket().orElseThrow();
                var definition = MachineRecipeService.catalogFor(owner).orElseThrow().definition(recipe.toString());
                var upgrades = owner instanceof FactoryControllerBlockEntity factory ? factory.scheduler()
                        .requireChannel(THREAD).upgradeSnapshot() : ticket.ordinaryUpgrades();
                var draft = stale.prepareStarts(
                        definition,
                        ticket,
                        upgrades,
                        1,
                        1,
                        owner instanceof FactoryControllerBlockEntity ? THREAD : null,
                        65_536);
                helper
                        .assertTrue(draft.complete(), "Freeze the full unpaid startup before selecting its actual resource source");
                var planning = stale.preparePaidResources(ticket, draft.starts(), 65_536);
                var prepared = planning.prepared();
                helper.assertTrue(
                        prepared != null && prepared.current(),
                        "Bind the real startup resource witness before switching networks");
                try {
                    disconnect();
                    connect(second);
                    helper.assertTrue(
                            meInput.resourceAddress() != originalAddress && meInput.available(aspect) == 7,
                            "Actually replace the physical ME inventory while preserving the complete visible balance");
                    helper.assertTrue(
                            !prepared.current(),
                            "A different equal-stock ME inventory revived an already-bound startup witness");
                    unpaid();
                    disconnect();
                    connect(first);
                    helper.assertTrue(
                            meInput.resourceAddress() == originalAddress && meInput.available(aspect) == 7,
                            "Return to the actual original ME storage identity with unchanged stock");
                    helper.assertTrue(
                            !prepared.current(),
                            "A to B to A source round trip revived an already-bound production witness");
                    boolean rejected = false;
                    try {
                        prepared.acquire();
                    } catch (IllegalStateException expected) {
                        rejected = true;
                    }
                    helper.assertTrue(rejected, "An obsolete actual ME startup witness must reject acquisition before any debit");
                } finally {
                    prepared.resolve(false);
                }
                unpaid();
            }
            try (var fresh = search()) {
                helper.assertTrue(start(selected(fresh)), "Only a new real search may pay from the restored source");
            }
            helper.assertTrue(
                    run() != null && run().progress() == 0 && starts == 1 && ticks == 0 && finishes == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 12,
                    "Exactly one complete native and ME startup must commit");
            runId = run().runId();
            accounts(0, 7);
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
            }
            disconnect();
            connect(second);
        }

        private void unpaid() {
            helper.assertTrue(
                    run() == null && starts == 0 && ticks == 0 && finishes == 0 && input.resources().inventory().getStackInSlot(0).is(Items.ECHO_SHARD) && input.resources().inventory().getStackInSlot(0).getCount() == 1 && fluidInput.resources().fluidTank().getFluidAmount() == 5 && energy.resources().energy().stored() == 12 && fluidOutput.resources().fluidTank().getFluidAmount() == 0 && meOutput.totalSpace() == 4096,
                    "A stale source must not partially pay native resources, publish output, install a run or notify");
            accounts(7, 7);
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
                        "The complete actual network/native stock must match");
                if (result.plan().isPresent()) {
                    var plan = result.plan().orElseThrow();
                    helper.assertTrue(plan.recipe().id().equals(recipe.toString()), "Select the exact source-switch declaration");
                    return plan;
                }
            }
            throw new IllegalStateException("Actual source-switch search did not finish");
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
                    "The original paid run must continue after startup source replacement without charging the new network");
            pendingRun = run().save();
            blocked();
        }

        private void blocked() {
            helper.assertTrue(
                    run() != null && run().save().equals(pendingRun) && starts == 1 && ticks == 3 && finishes == 0 && energy.resources().energy().stored() == 0 && fluidOutput.resources().fluidTank().getFluidAmount() == 0 && meOutput.totalSpace() == 4096,
                    "Source change and blocked native output must retain the complete paid run/output set");
            accounts(0, 7);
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

        private void exported() {
            nativeFinished();
            helper.assertTrue(
                    meOutput.totalSpace() == 4096,
                    "Normal ME output ticking must drain the committed local nine units");
            accounts(0, 16);
            second.published(aspect, 16);
        }

        private void returnToA() {
            disconnect();
            connect(first);
        }

        private void noReplay() {
            nativeFinished();
            helper.assertTrue(
                    meOutput.totalSpace() == 4096,
                    "A later network round trip cannot reinstall already-exported output");
            accounts(0, 16);
        }

        private void nativeFinished() {
            helper.assertTrue(
                    run() == null && starts == 1 && ticks == 3 && finishes == 1 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 0 && FluidStack.matches(fluidOutput.resources().fluidTank().getFluid(), new FluidStack(Fluids.LAVA, 3)) && output.resources().inventory().getStackInSlot(0).is(Items.DIAMOND) && output.resources().inventory().getStackInSlot(0).getCount() == 1,
                    "Full native output, paid-run release and events must remain exactly once across real ME source changes");
            for (int slot = 1; slot < output.resources().inventory().getSlots(); slot++) {
                helper.assertTrue(output.resources().inventory().getStackInSlot(slot).isEmpty(), "Replayed native item output");
            }
        }

        private FrozenRecipeRun run() {
            return owner instanceof FactoryControllerBlockEntity factory ? factory.run(THREAD)
                    .orElse(null) : ((MachineControllerBlockEntity) owner).runningRecipe().orElse(null);
        }

        private ResourceLocation sentinel() {
            return ResourceLocation.parse(aspect.getPath().equals("aer") ? "thaumaturge:ignis" : "thaumaturge:aer");
        }

        private void accounts(long a, long b) {
            helper.assertValueEqual(first.actual(aspect), a, "Original actual finite ME cell balance");
            helper.assertValueEqual(second.actual(aspect), b, "Replacement actual finite ME cell balance");
            helper.assertValueEqual(first.actual(sentinel()), 11L, "Original unrelated aspect must remain untouched");
            helper.assertValueEqual(second.actual(sentinel()), 11L, "Replacement unrelated aspect must remain untouched");
        }

        private void connect(Network network) {
            inputLink = GridHelper.createConnection(meInput.getGridNode(Direction.UP), network.power.getMainNode().getNode());
            outputLink = GridHelper
                    .createConnection(meOutput.getGridNode(Direction.UP), network.power.getMainNode().getNode());
        }

        private void disconnect() {
            if (inputLink != null) {
                inputLink.destroy();
                inputLink = null;
            }
            if (outputLink != null) {
                outputLink.destroy();
                outputLink = null;
            }
        }

        private MachineHatchBlockEntity hatch(BlockPos position, String id) {
            helper.getLevel().setBlockAndUpdate(position, MachineRegistries.HATCHES.get(id).get().defaultBlockState());
            placed.add(position);
            return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(position);
        }

        private void cleanup() {
            disconnect();
            var level = helper.getLevel();
            for (var position : placed) {
                if (level.getBlockEntity(position) instanceof MachineHatchBlockEntity hatch) {
                    for (int slot = 0; slot < hatch.resources().inventory().getSlots(); slot++) {
                        hatch.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
                    }
                }
                if (level.getBlockEntity(position) instanceof DriveBlockEntity drive) {
                    drive.getInternalInventory().setItemDirect(0, ItemStack.EMPTY);
                }
                level.removeBlock(position, false);
            }
            level.setChunkForced(origin.getX() >> 4, origin.getZ() >> 4, false);
        }

        private final class Network {

            private final DriveBlockEntity drive;
            private final CreativeEnergyCellBlockEntity power;
            private final IActionSource action;

            private Network(BlockPos position, String size) {
                var level = helper.getLevel();
                level.setBlockAndUpdate(position, AEBlocks.DRIVE.block().defaultBlockState());
                level.setBlockAndUpdate(position.east(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
                placed.add(position);
                placed.add(position.east());
                drive = (DriveBlockEntity) level.getBlockEntity(position);
                power = (CreativeEnergyCellBlockEntity) level.getBlockEntity(position.east());
                var id = ResourceLocation.parse("appliedthaumaturge:essentia_cell_" + size);
                helper.assertTrue(
                        BuiltInRegistries.ITEM.containsKey(id),
                        "Use a registered real finite Essentia storage cell: " + id);
                helper.assertTrue(
                        drive.getInternalInventory().insertItem(0, new ItemStack(BuiltInRegistries.ITEM.get(id)), false).isEmpty(),
                        "The actual drive must mount the finite cell");
                action = IActionSource.ofMachine(drive);
            }

            private void ready() {
                helper.assertTrue(
                        drive.getMainNode().isActive() && power.getMainNode().isActive() && drive.getMainNode().getGrid() == power.getMainNode().getGrid() && drive.getMainNode().getGrid().getEnergyService().isNetworkPowered(),
                        "Wait for the real drive and power cell to form an active powered storage grid");
            }

            private EssentiaKey key(ResourceLocation id) {
                return EssentiaKey.of(EssentiaComponent.resolveAspect(helper.getLevel().registryAccess(), id));
            }

            private void insert(ResourceLocation id, long amount) {
                helper.assertValueEqual(
                        drive.getMainNode().getGrid().getStorageService().getInventory()
                                .insert(key(id), amount, Actionable.MODULATE, action),
                        amount,
                        "Seed exact stock into the actual mounted finite cell");
            }

            private long actual(ResourceLocation id) {
                return drive.getMainNode().getGrid().getStorageService().getInventory()
                        .extract(key(id), Long.MAX_VALUE, Actionable.SIMULATE, action);
            }

            private void published(ResourceLocation id, long expected) {
                helper.assertValueEqual(
                        drive.getMainNode().getGrid().getStorageService().getCachedInventory().get(key(id)),
                        expected,
                        "Actual committed output must converge in the replacement network publication");
            }
        }
    }
}
