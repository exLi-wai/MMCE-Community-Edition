package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.ae2.PatternMirrorBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.network.pattern.PatternJobs;
import com.lw.modularmachine.machine.network.pattern.PatternProviderReference;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.network.pattern.PatternResourceLedger.JobStatus;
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
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Future;

/**
 * Two real CPU jobs share a provider while different controller owners compete
 * for its receipts.
 */
@GameTestHolder("mmcece_i7_concurrent_receipts")
@PrefixGameTestTemplate(false)
public final class AeConcurrentReceiptGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_cpu_mirror_production");
    private static final AEItemKey IRON = AEItemKey.of(Items.IRON_INGOT);
    private static final AEItemKey GOLD = AEItemKey.of(Items.GOLD_INGOT);
    private static final AEItemKey DIAMOND = AEItemKey.of(Items.DIAMOND);
    private static final AEFluidKey WATER = AEFluidKey.of(Fluids.WATER);
    private static final int DURATION = 40;

    private AeConcurrentReceiptGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 1400)
    public static void cancelOneCpuReceiptWhileAnotherOwnersPaidRunRetainsItsExactShare(GameTestHelper helper) {
        helper.assertTrue(Mods.AE2.isLoaded(), "The concurrent-receipt scenario requires actual AE CPU execution");
        var scenario = new Scenario(helper);
        helper.startSequence().thenWaitUntil(scenario::nodesReady).thenExecute(scenario::connect)
                .thenWaitUntil(scenario::networkReady).thenExecute(scenario::seedAndCalculateFirst)
                .thenWaitUntil(scenario::calculationReady).thenExecute(() -> scenario.submit(0))
                .thenWaitUntil(() -> scenario.deliveryReady(0)).thenExecute(scenario::calculateSecond)
                .thenWaitUntil(scenario::calculationReady).thenExecute(() -> scenario.submit(1))
                .thenWaitUntil(scenario::bothDelivered).thenExecute(scenario::allowFirstOwner)
                .thenWaitUntil(scenario::firstOwnerPaid).thenExecute(scenario::pausePaidRunCancelOtherAndReleaseCompetitor)
                .thenWaitUntil(scenario::canceledShareReturned).thenExecute(scenario::resumePaidOwner)
                .thenWaitUntil(scenario::nativeOutputReady).thenExecute(scenario::installImporters)
                .thenWaitUntil(scenario::importerNodesReady).thenExecute(scenario::connectImporters)
                .thenWaitUntil(scenario::completed).thenExecuteAfter(80, scenario::noReplay).thenSucceed();
    }

    private record Owner(MachineControllerBlockEntity controller, MachineHatchBlockEntity output, BlockPos stop) {}

    private static final class Scenario {

        private final GameTestHelper helper;
        private final PatternProviderBlockEntity provider;
        private final Owner first;
        private final Owner second;
        private final List<CraftingBlockEntity> cpus;
        private final DriveBlockEntity drive;
        private final CreativeEnergyCellBlockEntity power;
        private final FakePlayer player;
        private final Requester requester;
        private final ICraftingLink[] links = new ICraftingLink[2];
        private final List<ImportBusPart> importers = new ArrayList<>();
        private IGrid grid;
        private Future<ICraftingPlan> calculation;
        private Map<PatternResourceKey, Long> vector;
        private UUID paidRun;
        private UUID paidJob;
        private UUID canceledJob;
        private int pausedProgress;

        private Scenario(GameTestHelper helper) {
            this.helper = helper;
            var level = helper.getLevel();
            var providerPosition = helper.absolutePos(new BlockPos(2, 3, 6));
            level.setBlockAndUpdate(providerPosition, MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
            provider = (PatternProviderBlockEntity) level.getBlockEntity(providerPosition);
            player = FakePlayerFactory.get(level, new GameProfile(new UUID(0, 0xAE7C0), "concurrent_receipts"));
            player.setGameMode(GameType.SURVIVAL);
            provider.connection().setOwningPlayer(player);
            first = buildOwner(helper.absolutePos(new BlockPos(5, 5, 8)));
            second = buildOwner(helper.absolutePos(new BlockPos(11, 5, 8)));
            var cpuFirst = helper.absolutePos(new BlockPos(3, 3, 2));
            var cpuSecond = helper.absolutePos(new BlockPos(6, 3, 2));
            var drivePosition = helper.absolutePos(new BlockPos(9, 3, 2));
            var powerPosition = helper.absolutePos(new BlockPos(12, 3, 2));
            level.setBlockAndUpdate(cpuFirst, AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
            level.setBlockAndUpdate(cpuSecond, AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
            level.setBlockAndUpdate(drivePosition, AEBlocks.DRIVE.block().defaultBlockState());
            level.setBlockAndUpdate(powerPosition, AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
            cpus = List.of(
                    (CraftingBlockEntity) level.getBlockEntity(cpuFirst),
                    (CraftingBlockEntity) level.getBlockEntity(cpuSecond));
            drive = (DriveBlockEntity) level.getBlockEntity(drivePosition);
            power = (CreativeEnergyCellBlockEntity) level.getBlockEntity(powerPosition);
            int playerId = IPlayerRegistry.getPlayerId(player);
            for (var cpu : cpus) {
                cpu.getMainNode().setOwningPlayerId(playerId);
            }
            drive.getMainNode().setOwningPlayerId(playerId);
            power.getMainNode().setOwningPlayerId(playerId);
            requester = new Requester(drive);
            drive.getMainNode().addService(ICraftingRequester.class, requester);
            helper.assertTrue(
                    drive.getInternalInventory().insertItem(0, AEItems.ITEM_CELL_1K.stack(), false).isEmpty() && drive.getInternalInventory().insertItem(1, AEItems.FLUID_CELL_1K.stack(), false).isEmpty(),
                    "The real drive must accept both item and fluid cells");
            var pattern = PatternDetailsHelper.encodeProcessingPattern(
                    List.of(new GenericStack(IRON, 2), new GenericStack(GOLD, 2), new GenericStack(WATER, DURATION)),
                    List.of(new GenericStack(DIAMOND, 1)));
            provider.patternInventory().setStackInSlot(0, pattern);
            vector = provider.connection().pattern(pattern).orElseThrow().inputs();
        }

        private Owner buildOwner(BlockPos origin) {
            var level = helper.getLevel();
            var stop = origin.below();
            level.setBlockAndUpdate(
                    origin,
                    MachineControllerBlock
                            .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
            var controller = (MachineControllerBlockEntity) level.getBlockEntity(origin);
            pause(controller, stop);
            for (int x : List.of(-1, 1)) {
                var position = origin.offset(x, 0, 1);
                level.setBlockAndUpdate(position, MachineRegistries.ME_PATTERN_MIRROR.get().defaultBlockState());
                var mirror = (PatternMirrorBlockEntity) level.getBlockEntity(position);
                player.setPos(position.getCenter());
                helper.assertTrue(
                        mirror.bind(
                                player,
                                mirror.bindingRevision(),
                                new PatternProviderReference(
                                        level.dimension().location(),
                                        provider.getBlockPos(),
                                        provider.providerId())),
                        "Bind both owners' real mirror gateways with normal permissions");
            }
            var outputPosition = origin.offset(0, 0, 2);
            level.setBlockAndUpdate(
                    outputPosition,
                    MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
            controller.bindMachine(MACHINE);
            return new Owner(controller, (MachineHatchBlockEntity) level.getBlockEntity(outputPosition), stop);
        }

        private IGridNode providerNode() {
            return ((IInWorldGridNodeHost) provider.connection()).getGridNode(Direction.UP);
        }

        private void nodesReady() {
            helper.assertTrue(
                    providerNode() != null && drive.getMainNode().getNode() != null && power.getMainNode().getNode() != null,
                    "The real provider, drive and power nodes have not initialized");
            for (var cpu : cpus) {
                helper.assertTrue(
                        cpu.getMainNode().getNode() != null && cpu.getCluster() != null && !cpu.getCluster().isDestroyed(),
                        "Both physically separate crafting-storage blocks must form actual CPUs");
            }
            helper.assertTrue(
                    cpus.get(0).getCluster() != cpus.get(1).getCluster(),
                    "The two submitted jobs require distinct CPU clusters");
        }

        private void connect() {
            for (var cpu : cpus) {
                GridHelper.createConnection(providerNode(), cpu.getMainNode().getNode());
            }
            GridHelper.createConnection(providerNode(), drive.getMainNode().getNode());
            GridHelper.createConnection(providerNode(), power.getMainNode().getNode());
            grid = providerNode().getGrid();
        }

        private void networkReady() {
            for (var owner : List.of(first, second)) {
                settle(owner);
                PatternProductionService.observe(owner.controller());
                helper.assertValueEqual(
                        PatternProductionService.sources(owner.controller()).stream()
                                .filter(source -> source.container() == null && source.provider() == provider).count(),
                        1L,
                        "Each dual-mirror owner must expose only one physical independent provider view");
            }
            helper.assertTrue(
                    grid.getEnergyService().isNetworkPowered() && provider.connection().active() && grid.getCraftingService().isCraftable(DIAMOND),
                    "The powered grid has not published the budgeted native processing declaration");
            for (var cpu : cpus) {
                helper.assertTrue(
                        cpu.getCluster().isActive() && grid.getCraftingService().getCpus().contains(cpu.getCluster()),
                        "Both real CPU clusters must be active members of the same grid");
            }
        }

        private void seedAndCalculateFirst() {
            var inventory = grid.getStorageService().getInventory();
            helper.assertValueEqual(
                    inventory.insert(IRON, 4, Actionable.MODULATE, requester.getActionSource()),
                    4L,
                    "Seed exact iron for two real orders");
            helper.assertValueEqual(
                    inventory.insert(GOLD, 4, Actionable.MODULATE, requester.getActionSource()),
                    4L,
                    "Seed exact gold for two real orders");
            helper.assertValueEqual(
                    inventory.insert(WATER, 2L * DURATION, Actionable.MODULATE, requester.getActionSource()),
                    2L * DURATION,
                    "Seed both full tick-fluid costs in real ME storage");
            calculate();
        }

        private void calculateSecond() {
            helper.assertTrue(
                    links[0] != null && !links[0].isDone() && !links[0].isCanceled(),
                    "The first real CPU order must remain active during second calculation");
            calculate();
        }

        private void calculate() {
            calculation = grid.getCraftingService()
                    .beginCraftingCalculation(helper.getLevel(), requester, DIAMOND, 1, CalculationStrategy.REPORT_MISSING_ITEMS);
        }

        private void calculationReady() {
            helper.assertTrue(
                    calculation != null && calculation.isDone(),
                    "The actual concurrent AE crafting calculation has not completed");
        }

        private void submit(int index) {
            ICraftingPlan plan;
            try {
                plan = calculation.get();
            } catch (Exception failure) {
                throw new IllegalStateException("Actual concurrent AE calculation failed", failure);
            }
            helper.assertTrue(
                    !plan.simulation() && plan.missingItems().isEmpty() && plan.patternTimes().size() == 1,
                    "Each CPU requires a real, fully funded single processing task: index=" + index + ", missing=" + plan
                            .missingItems() + ", simulation=" + plan.simulation() + ", patterns=" + plan.patternTimes().size());
            var submitted = grid.getCraftingService()
                    .submitJob(plan, requester, cpus.get(index).getCluster(), true, requester.getActionSource());
            helper.assertTrue(
                    submitted.successful() && submitted.link() != null,
                    "Actual CPU job submission failed: " + submitted.errorCode() + ", " + submitted.errorDetail());
            links[index] = submitted.link();
            requester.jobs.add(links[index]);
            helper.assertTrue(
                    !links[index].isCanceled() && !links[index].isDone(),
                    "A freshly submitted real CPU job must not be terminal");
            if (index == 1) {
                helper.assertTrue(
                        !links[0].getCraftingID().equals(links[1].getCraftingID()),
                        "Concurrent CPU jobs must have distinct persistent authority");
            }
        }

        private void deliveryReady(int index) {
            var jobId = links[index].getCraftingID();
            var job = PatternJobs.get(helper.getLevel()).job(jobId);
            var scope = provider.state().current(0).orElseThrow().resources();
            var receipt = scope.receipts().get(jobId);
            helper.assertTrue(
                    job != null && job.status() == JobStatus.ACTIVE && receipt != null && receipt.status() == JobStatus.ACTIVE,
                    "Actual CPU execution has not delivered into the matching job receipt");
            helper.assertTrue(
                    job.cpu().position().equals(cpus.get(index).getCluster().getBoundsMin()) && receipt.runs().isEmpty() && receipt.delivered().equals(vector) && receipt.remaining().equals(vector) && scope.unowned().isEmpty() && scope.unownedRuns().isEmpty(),
                    "The real CPU Mixin receipt must retain only its own complete exact delivered vector: index=" + index + ", cpu=" + job
                            .cpu().position() + ", expectedCpu=" +
                            cpus.get(index).getCluster()
                                    .getBoundsMin() +
                            ", expected=" + resourceSummary(vector) + ", delivered=" + resourceSummary(
                                    receipt.delivered()) +
                            ", remaining=" + resourceSummary(receipt.remaining()) + ", runs=" + receipt
                                    .runs() +
                            ", unowned=" + resourceSummary(scope.unowned()) + ", unownedRuns=" + scope
                                    .unownedRuns() +
                            ", firstRun=" + first.controller().runningRecipe()
                                    .map(FrozenRecipeRun::runId) +
                            ", secondRun=" + second.controller().runningRecipe()
                                    .map(FrozenRecipeRun::runId));
            noRuns();
        }

        private String resourceSummary(Map<PatternResourceKey, Long> resources) {
            return resources.entrySet().stream().map(entry -> entry.getKey().save() + "=" + entry.getValue()).toList()
                    .toString();
        }

        private void bothDelivered() {
            deliveryReady(0);
            deliveryReady(1);
            var scope = provider.state().current(0).orElseThrow().resources();
            helper.assertTrue(
                    scope.receipts().size() == 2 && scope.physical().size() == vector.size(),
                    "Both jobs must coexist as separate receipts in the same physical pattern-slot cache");
            for (var entry : vector.entrySet()) {
                helper.assertValueEqual(
                        scope.physical().getOrDefault(entry.getKey(), 0L),
                        2L * entry.getValue(),
                        "The shared physical cache equals both exact receipt shares once, despite four mirror aliases");
            }
            var inventory = grid.getStorageService().getInventory().getAvailableStacks();
            helper.assertTrue(
                    inventory.get(IRON) == 0 && inventory.get(GOLD) == 0 && inventory.get(WATER) == 0,
                    "Both real CPU deliveries must withdraw their input vectors exactly once");
        }

        private void allowFirstOwner() {
            release(first);
        }

        private void firstOwnerPaid() {
            helper.assertTrue(
                    first.controller().runningRecipe().isPresent() && second.controller().runningRecipe().isEmpty(),
                    "Only the released owner may install a real paid run");
        }

        private void pausePaidRunCancelOtherAndReleaseCompetitor() {
            var run = first.controller().runningRecipe().orElseThrow();
            paidRun = run.runId();
            paidJob = PatternRunSources.source(first.controller(), run).job();
            pausedProgress = run.progress();
            helper.assertTrue(
                    pausedProgress < DURATION && paidJob != null,
                    "The first owner must retain a running CPU-bound run with future tick costs");
            int paidIndex = links[0].getCraftingID().equals(paidJob) ? 0 : 1;
            helper.assertTrue(
                    links[paidIndex].getCraftingID().equals(paidJob),
                    "The actual frozen source must identify one submitted CPU job");
            int canceledIndex = 1 - paidIndex;
            canceledJob = links[canceledIndex].getCraftingID();
            pause(first.controller(), first.stop());
            cpus.get(canceledIndex).getCluster().cancelJob();
            release(second);
            ModularMachine.LOGGER.info(
                    "MMCE_CONCURRENT_RECEIPTS paidJob={} canceledJob={} paidRun={} pausedProgress={}",
                    paidJob,
                    canceledJob,
                    paidRun,
                    pausedProgress);
        }

        private void canceledShareReturned() {
            var job = PatternJobs.get(helper.getLevel()).job(canceledJob);
            var scope = provider.state().current(0).orElseThrow().resources();
            var canceled = scope.receipts().get(canceledJob);
            var paid = scope.receipts().get(paidJob);
            helper.assertTrue(
                    link(canceledJob).isCanceled() && job != null && job.status() == JobStatus.CANCELED && canceled != null && canceled.status() == JobStatus.CANCELED && canceled.remaining().isEmpty() && canceled.runs().isEmpty(),
                    "Canceling the other actual CPU must return only its unstarted receipt");
            var run = first.controller().runningRecipe().orElseThrow();
            helper.assertTrue(
                    run.runId().equals(paidRun) && run.progress() == pausedProgress && paid != null && paid.status() == JobStatus.ACTIVE && paid.runs().equals(Set.of(paidRun)) && paid.remaining().size() == 1 && scope.physical().equals(paid.remaining()) && scope.unowned().isEmpty() && scope.unownedRuns().isEmpty(),
                    "The canceled share cannot refund the paid owner's future fees or move its hold to another owner");
            helper.assertTrue(
                    PatternRunSources.source(first.controller(), run).job().equals(paidJob) && second.controller().runningRecipe().isEmpty() && diamonds(first) == 0 && diamonds(second) == 0,
                    "The competing second owner cannot restart the active receipt or consume canceled resources");
            var remaining = paid.remaining().values().iterator().next();
            helper.assertValueEqual(
                    remaining,
                    (long) DURATION - pausedProgress,
                    "Only the paid run's exact future tick-fluid cost remains held");
            assertRefundedInventory();
        }

        private void resumePaidOwner() {
            release(first);
        }

        private void pause(MachineControllerBlockEntity controller, BlockPos stop) {
            // The production gate reads direct signal. A redstone block emits only
            // weak signal and cannot pause this controller during CPU delivery.
            helper.getLevel().setBlockAndUpdate(
                    stop,
                    Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.CEILING)
                            .setValue(LeverBlock.POWERED, true));
            helper.assertValueEqual(
                    helper.getLevel().getDirectSignalTo(controller.getBlockPos()),
                    15,
                    "The real controller must receive strong power before waiting for CPU receipt delivery");
        }

        private void release(Owner owner) {
            helper.getLevel().setBlockAndUpdate(owner.stop(), Blocks.AIR.defaultBlockState());
            helper.assertValueEqual(
                    helper.getLevel().getDirectSignalTo(owner.controller().getBlockPos()),
                    0,
                    "The released real controller must no longer receive direct signal");
        }

        private void nativeOutputReady() {
            helper.assertTrue(
                    first.controller().runningRecipe().isEmpty() && second.controller().runningRecipe().isEmpty() && diamonds(first) == 1 && diamonds(second) == 0,
                    "Exactly the paid owner must produce one native diamond");
            var scope = provider.state().current(0).orElseThrow().resources();
            var paid = scope.receipts().get(paidJob);
            helper.assertTrue(
                    paid != null && paid.remaining().isEmpty() && paid.runs().isEmpty() && scope.physical().isEmpty() && ((CompoundTag) first.controller().patternRunSources().save()).getList("sources", 10).isEmpty() && ((CompoundTag) second.controller().patternRunSources().save()).getList("sources", 10).isEmpty(),
                    "Finishing the real paid run releases its complete share and both owners retain no frozen-source sidecar");
            helper.assertTrue(
                    !link(paidJob).isDone() && requester.delivered(paidJob) == 0 && requester.delivered(canceledJob) == 0,
                    "The CPU must wait for the actual product to return through a real Import Bus");
            assertRefundedInventory();
        }

        private void installImporters() {
            for (var owner : List.of(first, second)) {
                var importer = PartHelper.setPart(
                        helper.getLevel(),
                        owner.output().getBlockPos().east(),
                        Direction.WEST,
                        player,
                        AEParts.IMPORT_BUS.get());
                helper.assertTrue(importer != null, "Both real output inventories require an actual AE Import Bus");
                importer.getMainNode().setOwningPlayerId(IPlayerRegistry.getPlayerId(player));
                helper.assertTrue(
                        importer.getBlockEntity().getBlockPos().relative(importer.getSide()).equals(owner.output().getBlockPos()),
                        "Each real Import Bus must address its physical output inventory");
                importers.add(importer);
            }
        }

        private void importerNodesReady() {
            helper.assertTrue(
                    importers.size() == 2 && importers.stream().allMatch(part -> part.getGridNode() != null),
                    "Both actual Import Bus nodes have not initialized");
        }

        private void connectImporters() {
            for (var importer : importers) {
                GridHelper.createConnection(providerNode(), importer.getGridNode());
            }
        }

        private void completed() {
            helper.assertTrue(
                    importers.stream().allMatch(
                            part -> part.getMainNode().isActive() && part.isPowered() && !part.isMissingChannel() && part.getGridNode().getGrid() == grid),
                    "Both automatic importers must join the real powered grid");
            helper.assertTrue(
                    link(paidJob).isDone() && !link(paidJob).isCanceled() && PatternJobs.get(helper.getLevel()).job(paidJob).status() == JobStatus.COMPLETED && requester.delivered(paidJob) == 1 && requester.delivered(canceledJob) == 0,
                    "Only the surviving actual CPU order may receive the automatically returned native product");
            helper.assertTrue(
                    link(canceledJob).isCanceled() && PatternJobs.get(helper.getLevel()).job(canceledJob).status() == JobStatus.CANCELED,
                    "Completing one real CPU cannot revive the other canceled job");
            noRuns();
            helper.assertTrue(
                    diamonds(first) == 0 && diamonds(second) == 0 && cpus.stream().noneMatch(cpu -> cpu.getCluster().isBusy()),
                    "The delivered output cannot remain in either machine, and both CPUs must be idle");
            assertRefundedInventory();
        }

        private void noReplay() {
            completed();
            var scope = provider.state().current(0).orElseThrow().resources();
            helper.assertTrue(
                    scope.physical().isEmpty() && scope.unowned().isEmpty() && scope.unownedRuns().isEmpty() && scope.receipts().values().stream()
                            .allMatch(receipt -> receipt.remaining().isEmpty() && receipt.runs().isEmpty()),
                    "Eighty real ticks cannot regenerate receipt resources or restart either owner's paid run");
            ModularMachine.LOGGER.info(
                    "MMCE_CONCURRENT_RECEIPTS complete paidJob={} canceledJob={} paidRun={} deliveredPaid={} deliveredCanceled={} owners=2 cpuJobs=2 noReplayTicks=80",
                    paidJob,
                    canceledJob,
                    paidRun,
                    requester.delivered(paidJob),
                    requester.delivered(canceledJob));
        }

        private void assertRefundedInventory() {
            var available = grid.getStorageService().getInventory().getAvailableStacks();
            helper.assertTrue(
                    available.get(IRON) == 2 && available.get(GOLD) == 2 && available.get(WATER) == DURATION && available.get(DIAMOND) == 0,
                    "Real storage must contain exactly the canceled order's full refund and no duplicated product");
        }

        private void noRuns() {
            helper.assertTrue(
                    first.controller().runningRecipe().isEmpty() && second.controller().runningRecipe().isEmpty(),
                    "Neither controller may install an unexpected additional paid run");
        }

        private ICraftingLink link(UUID job) {
            return links[0].getCraftingID().equals(job) ? links[0] : links[1];
        }

        private int diamonds(Owner owner) {
            int count = 0;
            for (int slot = 0; slot < owner.output().resources().inventory().getSlots(); slot++) {
                var stack = owner.output().resources().inventory().getStackInSlot(slot);
                if (stack.is(Items.DIAMOND)) {
                    count += stack.getCount();
                }
            }
            return count;
        }

        private void settle(Owner owner) {
            for (int attempt = 0; attempt < 200 && !owner.controller().canCommitStructure(); attempt++) {
                StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
            }
            helper.assertTrue(
                    owner.controller().canCommitStructure(),
                    "Both real dual-mirror controllers require their own current structure proofs");
        }
    }

    private static final class Requester implements ICraftingRequester, ICraftingSimulationRequester {

        private final DriveBlockEntity host;
        private final Set<ICraftingLink> jobs = new LinkedHashSet<>();
        private final Map<UUID, Long> delivered = new HashMap<>();

        private Requester(DriveBlockEntity host) {
            this.host = host;
        }

        private long delivered(UUID job) {
            return delivered.getOrDefault(job, 0L);
        }

        @Override
        public ImmutableSet<ICraftingLink> getRequestedJobs() {
            return ImmutableSet.copyOf(jobs);
        }

        @Override
        public long insertCraftedItems(ICraftingLink link, AEKey key, long amount, Actionable mode) {
            if (!jobs.contains(link) || !DIAMOND.equals(key) || amount < 0 || link.isCanceled()) {
                return 0;
            }
            if (mode == Actionable.MODULATE) {
                delivered.merge(link.getCraftingID(), amount, Math::addExact);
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
}
