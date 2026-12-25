package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.ae2.PatternMirrorBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.network.pattern.PatternJobs;
import com.lw.modularmachine.machine.network.pattern.PatternProviderReference;
import com.lw.modularmachine.machine.network.pattern.PatternResourceLedger.JobStatus;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.features.IPlayerRegistry;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IInWorldGridNodeHost;
import appeng.api.networking.crafting.CalculationStrategy;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingPlan;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.crafting.ICraftingSimulationRequester;
import appeng.api.networking.security.IActionSource;
import appeng.api.parts.PartHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;
import appeng.api.stacks.KeyCounter;
import appeng.blockentity.crafting.CraftingBlockEntity;
import appeng.blockentity.networking.CreativeEnergyCellBlockEntity;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import appeng.parts.automation.ImportBusPart;
import com.google.common.collect.ImmutableSet;
import com.mojang.authlib.GameProfile;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Future;

/**
 * Actual AE calculation, CPU execution and receipt authority through both real
 * mirror gateways.
 */
@GameTestHolder("mmcece_i6_cpu_mirror")
@PrefixGameTestTemplate(false)
public final class AeCpuMirrorProductionGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_cpu_mirror_production");
    private static final AEItemKey IRON = AEItemKey.of(Items.IRON_INGOT);
    private static final AEItemKey GOLD = AEItemKey.of(Items.GOLD_INGOT);
    private static final AEItemKey DIAMOND = AEItemKey.of(Items.DIAMOND);
    private static final AEFluidKey WATER = AEFluidKey.of(Fluids.WATER);
    private static final int DURATION = 40;

    @GameTest(template = "empty16", timeoutTicks = 1000)
    public static void actualCpuDeliversMirroredRunThenReturnsAnUnstartedCanceledOrder(GameTestHelper helper) {
        helper.assertTrue(Mods.AE2.isLoaded(), "This scenario requires the actual AE CPU and storage implementation");
        var scenario = new Scenario(helper);
        helper.startSequence().thenWaitUntil(scenario::nodesReady).thenExecute(scenario::connect)
                .thenWaitUntil(scenario::networkReady).thenExecute(scenario::seedAndCalculate)
                .thenWaitUntil(scenario::calculationReady).thenExecute(scenario::submit).thenWaitUntil(scenario::deliveryReady)
                .thenExecute(scenario::allowProduction).thenWaitUntil(scenario::nativeOutputReady)
                .thenExecute(scenario::installOutputImporter).thenWaitUntil(scenario::importerNodeReady)
                .thenExecute(scenario::connectOutputImporter).thenWaitUntil(scenario::importerNetworkReady)
                .thenWaitUntil(scenario::completed).thenWaitUntil(scenario::networkReady)
                .thenExecute(scenario::seedAndCalculate).thenWaitUntil(scenario::calculationReady).thenExecute(scenario::submit)
                .thenWaitUntil(scenario::deliveryReady).thenExecute(scenario::cancel)
                .thenWaitUntil(scenario::returnedCanceledDelivery)
                .thenExecuteAfter(80, scenario::noDuplicateAfterAutomaticReturn).thenSucceed();
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final MachineControllerBlockEntity controller;
        private final PatternProviderBlockEntity provider;
        private final MachineHatchBlockEntity output;
        private final DriveBlockEntity drive;
        private final CraftingBlockEntity cpu;
        private final CreativeEnergyCellBlockEntity power;
        private final FakePlayer player;
        private final Requester requester;
        private final BlockPos stop;
        private IGrid grid;
        private Future<ICraftingPlan> calculation;
        private ICraftingLink link;
        private UUID completedJob;
        private UUID paidRun;
        private ImportBusPart importer;
        private int calculationNumber;
        private String calculationInventory;

        private Scenario(GameTestHelper helper) {
            this.helper = helper;
            var level = helper.getLevel();
            var origin = helper.absolutePos(new BlockPos(8, 5, 7));
            stop = origin.below();
            level.setBlockAndUpdate(
                    origin,
                    MachineControllerBlock
                            .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
            var providerPosition = helper.absolutePos(new BlockPos(3, 3, 5));
            level.setBlockAndUpdate(providerPosition, MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
            level.setBlockAndUpdate(origin.offset(-1, 0, 1), MachineRegistries.ME_PATTERN_MIRROR.get().defaultBlockState());
            level.setBlockAndUpdate(origin.offset(1, 0, 1), MachineRegistries.ME_PATTERN_MIRROR.get().defaultBlockState());
            level.setBlockAndUpdate(
                    origin.offset(0, 0, 2),
                    MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
            controller = (MachineControllerBlockEntity) level.getBlockEntity(origin);
            pauseProduction();
            provider = (PatternProviderBlockEntity) level.getBlockEntity(providerPosition);
            output = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(0, 0, 2));
            player = FakePlayerFactory.get(level, new GameProfile(new UUID(0, 0xAE6C0), "real_cpu_mirror"));
            player.setGameMode(GameType.SURVIVAL);
            provider.connection().setOwningPlayer(player);
            for (var offset : List.of(new BlockPos(-1, 0, 1), new BlockPos(1, 0, 1))) {
                var mirror = (PatternMirrorBlockEntity) level.getBlockEntity(origin.offset(offset));
                player.setPos(mirror.getBlockPos().getCenter());
                helper.assertTrue(
                        mirror.bind(
                                player,
                                mirror.bindingRevision(),
                                new PatternProviderReference(level.dimension().location(), providerPosition, provider.providerId())),
                        "Bind a real nearby mirror with normal permissions");
            }
            controller.bindMachine(MACHINE);
            var cpuPosition = helper.absolutePos(new BlockPos(3, 3, 2));
            var drivePosition = helper.absolutePos(new BlockPos(6, 3, 2));
            var powerPosition = helper.absolutePos(new BlockPos(9, 3, 2));
            level.setBlockAndUpdate(cpuPosition, AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
            level.setBlockAndUpdate(drivePosition, AEBlocks.DRIVE.block().defaultBlockState());
            level.setBlockAndUpdate(powerPosition, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
            cpu = (CraftingBlockEntity) level.getBlockEntity(cpuPosition);
            drive = (DriveBlockEntity) level.getBlockEntity(drivePosition);
            power = (CreativeEnergyCellBlockEntity) level.getBlockEntity(powerPosition);
            int owner = IPlayerRegistry.getPlayerId(player);
            cpu.getMainNode().setOwningPlayerId(owner);
            drive.getMainNode().setOwningPlayerId(owner);
            power.getMainNode().setOwningPlayerId(owner);
            requester = new Requester(drive);
            drive.getMainNode().addService(ICraftingRequester.class, requester);
            helper.assertTrue(
                    drive.getInternalInventory().insertItem(0, AEItems.ITEM_CELL_1K.stack(), false).isEmpty(),
                    "The real drive must accept an item storage cell");
            helper.assertTrue(
                    drive.getInternalInventory().insertItem(1, AEItems.FLUID_CELL_1K.stack(), false).isEmpty(),
                    "The real drive must accept a fluid storage cell");
            provider.patternInventory().setStackInSlot(
                    0,
                    PatternDetailsHelper.encodeProcessingPattern(
                            List.of(new GenericStack(IRON, 2), new GenericStack(GOLD, 2), new GenericStack(WATER, DURATION)),
                            List.of(new GenericStack(DIAMOND, 1))));
        }

        private IGridNode providerNode() {
            return ((IInWorldGridNodeHost) provider.connection()).getGridNode(Direction.UP);
        }

        private void nodesReady() {
            helper.assertTrue(
                    providerNode() != null && cpu.getMainNode().getNode() != null && drive.getMainNode().getNode() != null && power.getMainNode().getNode() != null,
                    "Real AE nodes have not initialized");
            helper.assertTrue(
                    cpu.getCluster() != null && !cpu.getCluster().isDestroyed(),
                    "The actual crafting storage block has not formed a CPU");
        }

        private void connect() {
            var providerNode = providerNode();
            GridHelper.createConnection(providerNode, cpu.getMainNode().getNode());
            GridHelper.createConnection(providerNode, drive.getMainNode().getNode());
            GridHelper.createConnection(providerNode, power.getMainNode().getNode());
            grid = providerNode.getGrid();
        }

        private void networkReady() {
            settle();
            PatternProductionService.observe(controller);
            helper.assertTrue(
                    grid.getEnergyService().isNetworkPowered() && provider.connection().active() && cpu.getCluster().isActive() && grid.getCraftingService().getCpus().contains(cpu.getCluster()),
                    "The actual powered, channelled grid and CPU have not become active");
            helper.assertTrue(
                    grid.getCraftingService().isCraftable(DIAMOND),
                    "Budgeted native declaration proof has not published the real AE pattern");
            helper.assertTrue(
                    PatternProductionService.sources(controller).stream().filter(source -> source.container() == null)
                            .count() == 1,
                    "Both mirror gateways must expose one physical provider storage view");
        }

        private void seedAndCalculate() {
            pauseProduction();
            var inventory = grid.getStorageService().getInventory();
            helper.assertValueEqual(
                    inventory.insert(IRON, 2, Actionable.MODULATE, requester.getActionSource()),
                    2L,
                    "Store real iron inputs in the drive");
            helper.assertValueEqual(
                    inventory.insert(GOLD, 2, Actionable.MODULATE, requester.getActionSource()),
                    2L,
                    "Store real gold inputs in the drive");
            helper.assertValueEqual(
                    inventory.insert(WATER, DURATION, Actionable.MODULATE, requester.getActionSource()),
                    (long) DURATION,
                    "Store the exact complete tick-fluid cost in the real fluid cell");
            calculationNumber++;
            calculation = grid.getCraftingService()
                    .beginCraftingCalculation(helper.getLevel(), requester, DIAMOND, 1, CalculationStrategy.REPORT_MISSING_ITEMS);
            calculationInventory = counterSummary(inventory.getAvailableStacks());
        }

        private void calculationReady() {
            helper.assertTrue(
                    calculation != null && calculation.isDone(),
                    "The actual AE crafting calculation has not completed");
        }

        private void submit() {
            ICraftingPlan plan;
            try {
                plan = calculation.get();
            } catch (Exception failure) {
                throw new IllegalStateException("Actual AE calculation failed", failure);
            }
            helper.assertTrue(
                    !plan.simulation() && plan.missingItems().isEmpty() && plan.patternTimes().size() == 1,
                    "The real AE plan must own all exact input keys and one actual processing task; " + planSummary(plan));
            var submitted = grid.getCraftingService()
                    .submitJob(plan, requester, cpu.getCluster(), true, requester.getActionSource());
            helper.assertTrue(
                    submitted.successful() && submitted.link() != null,
                    "Actual AE job submission failed: " + submitted.errorCode() + ", " + submitted.errorDetail());
            link = submitted.link();
            requester.jobs.add(link);
            helper.assertTrue(!link.isCanceled() && !link.isDone(), "A new actual CPU job cannot start terminal");
        }

        private String planSummary(ICraftingPlan plan) {
            var patterns = new ArrayList<String>();
            for (var entry : plan.patternTimes().entrySet()) {
                if (patterns.size() == 4) {
                    patterns.add("...");
                    break;
                }
                var pattern = entry.getKey();
                var inputs = Arrays.stream(pattern.getInputs())
                        .map(input -> input.getMultiplier() + "x" + Arrays.toString(input.getPossibleInputs())).toList();
                patterns.add(
                        pattern.getClass().getName() + " x" + entry.getValue() + " inputs=" + inputs + " outputs=" + pattern
                                .getOutputs());
            }
            return "attempt=" + calculationNumber + ", importerInstalled=" + (importer != null) + ", simulation=" + plan
                    .simulation() + ", multiplePaths=" + plan.multiplePaths() + ", final=" +
                    plan
                            .finalOutput() +
                    ", bytes=" + plan
                            .bytes() +
                    ", used=" + counterSummary(plan.usedItems()) + ", emitted=" + counterSummary(
                            plan.emittedItems()) +
                    ", missing=" + counterSummary(
                            plan.missingItems()) +
                    ", patternCount=" + plan.patternTimes()
                            .size() +
                    ", patterns=" + patterns + ", stockAfterCalculationStarted=" + calculationInventory + ", stockNow=" + counterSummary(
                            grid.getStorageService().getInventory()
                                    .getAvailableStacks()) +
                    ", craftableNow=" + grid.getCraftingService()
                            .isCraftable(DIAMOND) +
                    ", providerActive=" + provider.connection()
                            .active() +
                    ", cpuActive=" + cpu.getCluster()
                            .isActive() +
                    ", cpuBusy=" + cpu.getCluster()
                            .isBusy() +
                    ", requesterDiamonds=" + requester.diamonds;
        }

        private String counterSummary(KeyCounter counter) {
            var amounts = new ArrayList<String>();
            for (var entry : counter) {
                if (amounts.size() == 16) {
                    amounts.add("...");
                    break;
                }
                var key = entry.getKey();
                amounts.add(key.getClass().getSimpleName() + ":" + key.getId() + "=" + entry.getLongValue());
            }
            return "size=" + counter.size() + amounts;
        }

        private void deliveryReady() {
            var job = PatternJobs.get(helper.getLevel()).job(link.getCraftingID());
            var scope = provider.state().current(0).orElseThrow().resources();
            var receipt = scope.receipts().get(link.getCraftingID());
            helper.assertTrue(
                    job != null && job.status() == JobStatus.ACTIVE && receipt != null,
                    "Real executeCrafting has not delivered through the CPU Mixin into its own receipt");
            helper.assertTrue(
                    job.cpu().position().equals(cpu.getCluster().getBoundsMin()) && receipt.runs().isEmpty() && receipt.remaining().equals(receipt.delivered()) && receipt.remaining().size() == 3 && scope.unowned().isEmpty() && scope.unownedRuns().isEmpty() && controller.runningRecipe().isEmpty(),
                    "CPU authority and the three exact delivered inputs must remain isolated before native startup");
            var inventory = grid.getStorageService().getInventory().getAvailableStacks();
            helper.assertTrue(
                    inventory.get(IRON) == 0 && inventory.get(GOLD) == 0 && inventory.get(WATER) == 0,
                    "CPU delivery must withdraw the real inputs once from ME storage");
        }

        private void allowProduction() {
            helper.getLevel().setBlockAndUpdate(stop, Blocks.AIR.defaultBlockState());
            helper.assertValueEqual(
                    helper.getLevel().getDirectSignalTo(controller.getBlockPos()),
                    0,
                    "The released real controller must no longer receive direct signal");
        }

        private void pauseProduction() {
            // This production gate reads strong power, which redstone blocks do not emit.
            helper.getLevel().setBlockAndUpdate(
                    stop,
                    Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.CEILING)
                            .setValue(LeverBlock.POWERED, true));
            helper.assertValueEqual(
                    helper.getLevel().getDirectSignalTo(controller.getBlockPos()),
                    15,
                    "The real controller must receive direct signal while its CPU receipt is held unstarted");
        }

        private void nativeOutputReady() {
            controller.runningRecipe().ifPresent(run -> paidRun = run.runId());
            helper.assertTrue(
                    diamondsInOutput() == 1 && controller.runningRecipe().isEmpty(),
                    "The normal native ticker has not finished the one real CPU-funded mirrored run");
            var scope = provider.state().current(0).orElseThrow().resources();
            var receipt = scope.receipts().get(link.getCraftingID());
            helper.assertTrue(
                    paidRun != null && receipt != null && receipt.remaining().isEmpty() && receipt.runs().isEmpty() && ((CompoundTag) controller.patternRunSources().save()).getList("sources", 10).isEmpty(),
                    "The exact job funds every tick, releases its hold and removes its paid source sidecar");
            helper.assertTrue(
                    !link.isDone() && requester.diamonds == 0,
                    "CPU completion must still await the actual produced item returning to its network");
        }

        private void installOutputImporter() {
            helper.assertValueEqual(diamondsInOutput(), 1, "The actual native product must exist before automatic import");
            importer = PartHelper
                    .setPart(helper.getLevel(), output.getBlockPos().east(), Direction.WEST, player, AEParts.IMPORT_BUS.get());
            helper.assertTrue(importer != null, "The real AE Import Bus must be placed next to the output bus");
            importer.getMainNode().setOwningPlayerId(IPlayerRegistry.getPlayerId(player));
            helper.assertTrue(
                    importer.getSide() == Direction.WEST && importer.getBlockEntity().getBlockPos().relative(importer.getSide()).equals(output.getBlockPos()),
                    "The Import Bus must address the physical machine output bus");
        }

        private void importerNodeReady() {
            helper.assertTrue(importer.getGridNode() != null, "The real Import Bus node has not initialized");
        }

        private void connectOutputImporter() {
            GridHelper.createConnection(providerNode(), importer.getGridNode());
        }

        private void importerNetworkReady() {
            helper.assertTrue(
                    importer.getGridNode() != null && importer.getGridNode().getGrid() == providerNode().getGrid() && importer.getMainNode().isActive() && importer.isPowered() && !importer.isMissingChannel() && grid.getEnergyService().isNetworkPowered(),
                    "The actual Import Bus must join the powered, channelled crafting grid");
        }

        private void completed() {
            var job = PatternJobs.get(helper.getLevel()).job(link.getCraftingID());
            helper.assertTrue(
                    link.isDone() && !link.isCanceled() && requester.diamonds == 1 && job != null && job.status() == JobStatus.COMPLETED && !cpu.getCluster().isBusy(),
                    "Real CPU completion, requester delivery and persisted terminal authority have not converged");
            helper.assertValueEqual(diamondsInOutput(), 0, "The delivered actual output cannot remain in the bus");
            completedJob = link.getCraftingID();
            pauseProduction();
        }

        private void cancel() {
            helper.assertTrue(
                    !link.getCraftingID().equals(completedJob),
                    "A second submitted CPU job must have independent authority");
            allowProduction();
            try (var search = RecipeSearch.begin(controller).orElseThrow()) {
                var plan = search.advance(65_536).plan().orElseThrow();
                helper.assertValueEqual(
                        plan.source().patternSource().job(),
                        link.getCraftingID(),
                        "The second live CPU link must own the selected payment");
                helper.assertTrue(plan.selectionCurrentForPayment(), "A verified live order must be payable");
                link.cancel();
                helper.assertFalse(
                        plan.selectionCurrentForPayment(),
                        "Requester cancellation must invalidate payment immediately");
                helper.assertValueEqual(
                        AtomicRecipeStarter.start(plan, 65_536),
                        AtomicRecipeStarter.Result.STALE,
                        "The canceled delivery must not be consumed before the CPU's next tick");
            } finally {
                pauseProduction();
            }
            cpu.getCluster().cancelJob();
        }

        private void returnedCanceledDelivery() {
            var job = PatternJobs.get(helper.getLevel()).job(link.getCraftingID());
            var scope = provider.state().current(0).orElseThrow().resources();
            var receipt = scope.receipts().get(link.getCraftingID());
            var available = grid.getStorageService().getInventory().getAvailableStacks();
            helper.assertTrue(
                    link.isCanceled() && job != null && job.status() == JobStatus.CANCELED && receipt != null && receipt.status() == JobStatus.CANCELED && receipt.remaining().isEmpty() && receipt.runs().isEmpty(),
                    "Canceled real CPU input must settle its exact remaining share through the shared return queue");
            helper.assertTrue(
                    available.get(IRON) == 2 && available.get(GOLD) == 2 && available.get(WATER) == DURATION && requester.diamonds == 1 && diamondsInOutput() == 0 && controller.runningRecipe().isEmpty() && scope.unowned().isEmpty() && scope.physical().isEmpty(),
                    "Cancellation returns only the second unstarted delivery and cannot duplicate the first run or its product");
            helper.assertTrue(
                    PatternJobs.get(helper.getLevel()).job(completedJob).status() == JobStatus.COMPLETED,
                    "Canceling the second job cannot rewrite the first job's terminal proof");
        }

        private void noDuplicateAfterAutomaticReturn() {
            importerNetworkReady();
            returnedCanceledDelivery();
            helper.assertTrue(
                    !cpu.getCluster().isBusy() && grid.getStorageService().getInventory().getAvailableStacks().get(DIAMOND) == 0,
                    "Eighty real ticks after automatic import cannot replay a run, CPU delivery or stored output");
        }

        private int diamondsInOutput() {
            int total = 0;
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                var stack = output.resources().inventory().getStackInSlot(slot);
                if (stack.is(Items.DIAMOND)) {
                    total += stack.getCount();
                }
            }
            return total;
        }

        private void settle() {
            for (int attempt = 0; attempt < 200 && !controller.canCommitStructure(); attempt++) {
                StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
            }
            helper
                    .assertTrue(controller.canCommitStructure(), "The actual dual-mirror machine must be structurally confirmed");
        }
    }

    private static final class Requester implements ICraftingRequester, ICraftingSimulationRequester {

        private final DriveBlockEntity host;
        private final Set<ICraftingLink> jobs = new LinkedHashSet<>();
        private long diamonds;

        private Requester(DriveBlockEntity host) {
            this.host = host;
        }

        @Override
        public ImmutableSet<ICraftingLink> getRequestedJobs() {
            return ImmutableSet.copyOf(jobs);
        }

        @Override
        public long insertCraftedItems(ICraftingLink link, AEKey key, long amount, Actionable mode) {
            if (!jobs.contains(link) || !DIAMOND.equals(key) || amount < 0) {
                return 0;
            }
            if (mode == Actionable.MODULATE) {
                diamonds = Math.addExact(diamonds, amount);
            }
            return amount;
        }

        @Override
        public void jobStateChange(ICraftingLink link) {}

        @Override
        public IGridNode getActionableNode() {
            return host.getMainNode().getNode();
        }

        @Override
        public IGridNode getGridNode() {
            return getActionableNode();
        }

        @Override
        public IActionSource getActionSource() {
            return IActionSource.ofMachine(this);
        }
    }

    private AeCpuMirrorProductionGameTests() {}
}
