package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.ae2.PatternMirrorBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.pattern.PatternJobs;
import com.lw.modularmachine.machine.network.pattern.PatternProviderReference;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.network.pattern.PatternResourceLedger.JobStatus;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import appeng.api.config.Actionable;
import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.features.IPlayerRegistry;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IInWorldGridNodeHost;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.security.IActionSource;
import appeng.api.parts.PartHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.api.util.AEColor;
import appeng.blockentity.crafting.CraftingBlockEntity;
import appeng.blockentity.misc.InterfaceBlockEntity;
import appeng.blockentity.networking.CreativeEnergyCellBlockEntity;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import appeng.parts.automation.ImportBusPart;
import com.mojang.authlib.GameProfile;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Real CPU and native Interface requester links persist in world files across
 * two JVMs.
 */
@GameTestHolder("mmcece_ae_cpu_restart")
@PrefixGameTestTemplate(false)
public final class AeCpuRestartGameTests {

    private static final String BATCH = "ae_cpu_restart";
    private static final String MARKER = "mmcece_ae_cpu_restart_1207";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_cpu_mirror_production");
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:ae_cpu_restart");
    private static final BlockPos ORIGIN = new BlockPos(136_008, 80, 136_008);
    private static final AEItemKey IRON = AEItemKey.of(Items.IRON_INGOT);
    private static final AEItemKey GOLD = AEItemKey.of(Items.GOLD_INGOT);
    private static final AEItemKey DIAMOND = AEItemKey.of(Items.DIAMOND);
    private static final AEFluidKey WATER = AEFluidKey.of(Fluids.WATER);
    private static final int DURATION = 40;
    private static final SavedData.Factory<Marker> MARKERS = new SavedData.Factory<>(Marker::new, Marker::load);
    private static Counters counters;

    private AeCpuRestartGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void removeObserver(ServerLevel level) {
        RecipeLifecycleEvents.remove(OBSERVER);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 1200)
    public static void nativeCpuRequesterAndPaidMirrorRunRestoreFromAnotherJvm(GameTestHelper helper) {
        helper.assertTrue(
                Mods.AE2.isLoaded(),
                "This restart fixture requires the actual AE CPU and native Interface requester");
        var phase = System.getProperty("mmcece.aeCpuRestart.phase", "");
        helper.assertTrue(
                phase.equals("save") || phase.equals("restore"),
                "Run save and restore in two separate JVMs with mmcece.aeCpuRestart.phase");
        counters = new Counters();
        RecipeLifecycleEvents.register(
                OBSERVER,
                EnumSet.of(
                        RecipeLifecycleEvents.Type.STARTED,
                        RecipeLifecycleEvents.Type.TICK,
                        RecipeLifecycleEvents.Type.FINISHED),
                context -> {
                    if (!context.controllerPosition().equals(ORIGIN) || !context.machine().equals(MACHINE)) {
                        return;
                    }
                    switch (context.type()) {
                        case STARTED -> counters.started += context.after().size();
                        case TICK -> counters.ticks += context.after().size();
                        case FINISHED -> counters.finished += context.before().size();
                        default -> throw new IllegalStateException("Unexpected subscribed event");
                    }
                });
        var level = helper.getLevel();
        level.setChunkForced(ORIGIN.getX() >> 4, ORIGIN.getZ() >> 4, true);
        level.getChunkAt(ORIGIN);
        if (phase.equals("save")) {
            save(helper);
        } else {
            restore(helper);
        }
    }

    private static void save(GameTestHelper helper) {
        var scenario = new Scenario(helper, true);
        helper.startSequence().thenWaitUntil(scenario::nodesReady).thenWaitUntil(scenario::networkReady)
                .thenExecute(scenario::requestFromNativeInterface).thenWaitUntil(scenario::deliveryReady)
                .thenExecute(scenario::allowProduction).thenWaitUntil(scenario::running).thenExecute(scenario::pauseProduction)
                .thenExecuteAfter(8, scenario::saveCheckpoint).thenSucceed();
    }

    private static void restore(GameTestHelper helper) {
        var level = helper.getLevel();
        var data = marker(level).data;
        helper.assertTrue(
                data.getInt("schema") == 1 && data.getString("phase").equals("saved") && data.getLong("pid") != ProcessHandle.current().pid(),
                "Restore must read the completed save marker from a different JVM");
        // GameTestServer creates new PrimaryLevelData. Clock calibration is part of
        // this controlled fixture, separate from normal DedicatedServer acceptance.
        long initialTick = level.getGameTime();
        level.getServer().getWorldData().overworldData()
                .setGameTime(Math.max(initialTick, Math.addExact(data.getLong("saved_tick"), 1)));
        var scenario = new Scenario(helper, false);
        helper.assertValueEqual(
                level.getDirectSignalTo(ORIGIN),
                15,
                "The saved ceiling lever must keep the original paid run paused before verification");
        helper.startSequence().thenWaitUntil(scenario::nodesReady).thenWaitUntil(scenario::networkReady)
                .thenExecuteAfter(8, () -> scenario.verifyCheckpoint(data)).thenExecute(scenario::allowProduction)
                .thenWaitUntil(scenario::nativeOutputReady).thenExecute(scenario::installImporter)
                .thenWaitUntil(scenario::importerReady).thenExecute(scenario::connectImporter)
                .thenWaitUntil(() -> scenario.completed(data)).thenExecuteAfter(80, () -> {
                    scenario.completed(data);
                    var complete = data.copy();
                    complete.putString("phase", "restored");
                    complete.putLong("restored_pid", ProcessHandle.current().pid());
                    marker(level).replace(complete);
                    ModularMachine.LOGGER.info(
                            "MMCE_AE_CPU_RESTART phase=restore pid={} savedPid={} job={} run={} remainingTicks={} requester=ae_interface delivered=1 noReplay=true controlledClockInitial={}",
                            ProcessHandle.current().pid(),
                            data.getLong("pid"),
                            data.getUUID("job"),
                            data.getCompound("run").getUUID("run_id"),
                            DURATION - data.getCompound("run").getInt("progress"),
                            initialTick);
                    level.setChunkForced(ORIGIN.getX() >> 4, ORIGIN.getZ() >> 4, false);
                }).thenSucceed();
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final MachineControllerBlockEntity controller;
        private final PatternProviderBlockEntity provider;
        private final PatternMirrorBlockEntity first;
        private final PatternMirrorBlockEntity second;
        private final MachineHatchBlockEntity output;
        private final DriveBlockEntity drive;
        private final CreativeEnergyCellBlockEntity power;
        private final CraftingBlockEntity cpu;
        private final InterfaceBlockEntity requester;
        private final FakePlayer player;
        private ICraftingLink link;
        private ImportBusPart importer;

        private Scenario(GameTestHelper helper, boolean create) {
            this.helper = helper;
            var level = helper.getLevel();
            if (create) {
                for (int x = -6; x <= 2; x++) {
                    for (int y = -1; y <= 1; y++) {
                        for (int z = -1; z <= 5; z++) {
                            level.setBlockAndUpdate(ORIGIN.offset(x, y, z), Blocks.AIR.defaultBlockState());
                        }
                    }
                }
                level.setBlockAndUpdate(
                        ORIGIN,
                        MachineControllerBlock
                                .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
                level.setBlockAndUpdate(ORIGIN.offset(-1, 0, 1), MachineRegistries.ME_PATTERN_MIRROR.get().defaultBlockState());
                level.setBlockAndUpdate(ORIGIN.offset(1, 0, 1), MachineRegistries.ME_PATTERN_MIRROR.get().defaultBlockState());
                level.setBlockAndUpdate(
                        ORIGIN.offset(0, 0, 2),
                        MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
                // Drive's north/front face cannot connect. A real east-side cable spine
                // connects every block and restores the topology without injected links.
                level.setBlockAndUpdate(
                        ORIGIN.offset(-5, 0, 0),
                        MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
                level.setBlockAndUpdate(ORIGIN.offset(-5, 0, 1), AEBlocks.DRIVE.block().defaultBlockState());
                level.setBlockAndUpdate(ORIGIN.offset(-5, 0, 2), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
                level.setBlockAndUpdate(ORIGIN.offset(-5, 0, 3), AEBlocks.INTERFACE.block().defaultBlockState());
                level.setBlockAndUpdate(ORIGIN.offset(-5, 0, 4), AEBlocks.CRAFTING_STORAGE_1K.block().defaultBlockState());
            }
            helper.assertTrue(
                    level.getBlockEntity(ORIGIN) instanceof MachineControllerBlockEntity && level.getBlockEntity(ORIGIN.offset(-5, 0, 3)) instanceof InterfaceBlockEntity,
                    "The complete original controller and native requester must exist in the world files");
            controller = (MachineControllerBlockEntity) level.getBlockEntity(ORIGIN);
            first = (PatternMirrorBlockEntity) level.getBlockEntity(ORIGIN.offset(-1, 0, 1));
            second = (PatternMirrorBlockEntity) level.getBlockEntity(ORIGIN.offset(1, 0, 1));
            output = (MachineHatchBlockEntity) level.getBlockEntity(ORIGIN.offset(0, 0, 2));
            provider = (PatternProviderBlockEntity) level.getBlockEntity(ORIGIN.offset(-5, 0, 0));
            drive = (DriveBlockEntity) level.getBlockEntity(ORIGIN.offset(-5, 0, 1));
            power = (CreativeEnergyCellBlockEntity) level.getBlockEntity(ORIGIN.offset(-5, 0, 2));
            requester = (InterfaceBlockEntity) level.getBlockEntity(ORIGIN.offset(-5, 0, 3));
            cpu = (CraftingBlockEntity) level.getBlockEntity(ORIGIN.offset(-5, 0, 4));
            player = FakePlayerFactory.get(level, new GameProfile(new UUID(0, 0xAE712C), "cpu_restart"));
            player.setGameMode(GameType.SURVIVAL);
            if (create) {
                pauseProduction();
                provider.connection().setOwningPlayer(player);
                int owner = IPlayerRegistry.getPlayerId(player);
                drive.getMainNode().setOwningPlayerId(owner);
                power.getMainNode().setOwningPlayerId(owner);
                requester.getMainNode().setOwningPlayerId(owner);
                cpu.getMainNode().setOwningPlayerId(owner);
                for (int z = 0; z <= 4; z++) {
                    var cable = PartHelper
                            .setPart(level, ORIGIN.offset(-4, 0, z), null, player, AEParts.GLASS_CABLE.item(AEColor.TRANSPARENT));
                    helper.assertTrue(cable != null, "Install the physical transparent glass cable at spine index " + z);
                    cable.getMainNode().setOwningPlayerId(owner);
                }
                bind(first);
                bind(second);
                controller.bindMachine(MACHINE);
                helper.assertTrue(
                        drive.getInternalInventory().insertItem(0, AEItems.ITEM_CELL_1K.stack(), false).isEmpty() && drive.getInternalInventory().insertItem(1, AEItems.FLUID_CELL_1K.stack(), false).isEmpty(),
                        "The real drive must accept actual empty item and fluid cells");
                provider.patternInventory().setStackInSlot(
                        0,
                        PatternDetailsHelper.encodeProcessingPattern(
                                List.of(new GenericStack(IRON, 2), new GenericStack(GOLD, 2), new GenericStack(WATER, DURATION)),
                                List.of(new GenericStack(DIAMOND, 1))));
            }
        }

        private IGridNode providerNode() {
            return ((IInWorldGridNodeHost) provider.connection()).getGridNode(Direction.UP);
        }

        private IGrid grid() {
            return providerNode().getGrid();
        }

        private void nodesReady() {
            helper.assertTrue(
                    providerNode() != null && drive.getMainNode().getNode() != null && power.getMainNode().getNode() != null && requester.getMainNode().getNode() != null && cpu.getMainNode().getNode() != null && cpu.getCluster() != null && !cpu.getCluster().isDestroyed(),
                    "All actual AE nodes and the saved CPU must initialize");
            for (int z = 0; z <= 4; z++) {
                var cable = PartHelper
                        .getPart(AEParts.GLASS_CABLE.item(AEColor.TRANSPARENT), helper.getLevel(), ORIGIN.offset(-4, 0, z), null);
                helper.assertTrue(
                        cable != null && cable.getGridNode() != null,
                        "The original physical glass cable and its real grid node must initialize at spine index " + z);
            }
        }

        private void networkReady() {
            for (int visit = 0; visit < 200 && !controller.canCommitStructure(); visit++) {
                StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
            }
            helper.assertTrue(controller.canCommitStructure(), "Both real mirrors must obtain the current structural proof");
            PatternProductionService.observe(controller);
            var grid = grid();
            assertJoined("drive", drive.getMainNode().getNode(), grid);
            assertJoined("power", power.getMainNode().getNode(), grid);
            assertJoined("requester", requester.getMainNode().getNode(), grid);
            assertJoined("cpu", cpu.getMainNode().getNode(), grid);
            for (int z = 0; z <= 4; z++) {
                var cable = PartHelper
                        .getPart(AEParts.GLASS_CABLE.item(AEColor.TRANSPARENT), helper.getLevel(), ORIGIN.offset(-4, 0, z), null);
                assertJoined("cable[" + z + "]", cable.getGridNode(), grid);
            }
            helper.assertTrue(
                    grid.getEnergyService().isNetworkPowered(),
                    "The physical restored grid must receive actual creative-cell power; " + nodeDiagnostic(providerNode()));
            helper.assertTrue(
                    provider.connection().active(),
                    "The real provider must be active; " + nodeDiagnostic(providerNode()));
            helper.assertTrue(
                    requester.getMainNode().isActive(),
                    "The native requester must have real power and a channel; " + nodeDiagnostic(
                            requester.getMainNode().getNode()));
            helper.assertTrue(
                    cpu.getCluster().isActive() && grid.getCraftingService().getCpus().contains(cpu.getCluster()),
                    "The real CPU must be active and registered on the same physical grid; " + nodeDiagnostic(
                            cpu.getMainNode().getNode()) + ", cpuActive=" +
                            cpu.getCluster()
                                    .isActive() +
                            ", registered=" + grid.getCraftingService().getCpus().contains(cpu.getCluster()));
            helper.assertTrue(
                    grid.getCraftingService().isCraftable(DIAMOND),
                    "The native recipe proof must publish the exact actual AE pattern");
            helper.assertTrue(
                    PatternProductionService.sources(controller).stream().filter(source -> source.container() == null)
                            .count() == 1,
                    "Both saved mirrors must expose exactly one physical provider storage view");
        }

        private void requestFromNativeInterface() {
            var inventory = grid().getStorageService().getInventory();
            var action = IActionSource.ofMachine(requester.getInterfaceLogic());
            helper.assertValueEqual(
                    inventory.insert(IRON, 2, Actionable.MODULATE, action),
                    2L,
                    "Seed exactly two actual iron ingots");
            helper.assertValueEqual(
                    inventory.insert(GOLD, 2, Actionable.MODULATE, action),
                    2L,
                    "Seed exactly two actual gold ingots");
            helper.assertValueEqual(
                    inventory.insert(WATER, DURATION, Actionable.MODULATE, action),
                    (long) DURATION,
                    "Seed exactly the complete actual CPU tick-fluid demand");
            helper.assertTrue(
                    requester.getInterfaceLogic().getUpgrades().insertItem(0, AEItems.CRAFTING_CARD.stack(), false).isEmpty(),
                    "Install a native Interface Crafting Card rather than a test requester service");
            requester.getInterfaceLogic().getConfig().setStack(0, new GenericStack(DIAMOND, 1));
            helper.assertTrue(
                    diamondsInRequester() == 0 && diamondsInOutput() == 0,
                    "The native requester must begin without its configured product");
        }

        private void deliveryReady() {
            var jobs = requester.getInterfaceLogic().getRequestedJobs();
            helper.assertTrue(jobs.size() == 1, "The actual native Interface has not submitted exactly one CPU order");
            link = jobs.iterator().next();
            var job = PatternJobs.get(helper.getLevel()).job(link.getCraftingID());
            var scope = provider.state().current(0).orElseThrow().resources();
            var receipt = scope.receipts().get(link.getCraftingID());
            helper.assertTrue(
                    job != null && job.status() == JobStatus.ACTIVE && receipt != null,
                    "Real CPU execution has not created its own exact receipt through the actual Mixin");
            var completeInputs = Map
                    .of(itemKey(Items.IRON_INGOT), 2L, itemKey(Items.GOLD_INGOT), 2L, waterKey(), (long) DURATION);
            helper.assertTrue(
                    !link.isCanceled() && !link.isDone() && !link.isStandalone() && cpu.getCluster().craftingLogic.getLastLink().getCraftingID().equals(link.getCraftingID()) && job.cpu().position().equals(cpu.getCluster().getBoundsMin()) && receipt.status() == JobStatus.ACTIVE && receipt.delivered().equals(completeInputs) && receipt.remaining().equals(completeInputs) && receipt.runs().isEmpty() && scope.unowned().isEmpty() && scope.unownedRuns().isEmpty() && controller.runningRecipe().isEmpty(),
                    "The native requester, actual CPU and complete exact receipt must share one nonterminal job before startup");
            assertMeInputsEmpty();
        }

        private void running() {
            helper.assertTrue(
                    controller.runningRecipe().filter(run -> run.progress() >= 4 && run.progress() < DURATION).isPresent(),
                    "The actual controller has not paid the first four real ticks from its CPU receipt");
        }

        private void pauseProduction() {
            helper.getLevel().setBlockAndUpdate(
                    ORIGIN.below(),
                    Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.CEILING)
                            .setValue(LeverBlock.POWERED, true));
            helper.assertValueEqual(
                    helper.getLevel().getDirectSignalTo(ORIGIN),
                    15,
                    "A powered ceiling lever must actually pause the native controller with strong signal");
        }

        private void allowProduction() {
            helper.getLevel().setBlockAndUpdate(ORIGIN.below(), Blocks.AIR.defaultBlockState());
            helper.assertValueEqual(
                    helper.getLevel().getDirectSignalTo(ORIGIN),
                    0,
                    "Release the actual strong-signal production gate");
        }

        private void saveCheckpoint() {
            var level = helper.getLevel();
            var run = controller.runningRecipe().orElseThrow();
            helper.assertTrue(
                    run.progress() >= 4 && run.progress() < DURATION && counters.started == 1 && counters.ticks == run.progress() && counters.finished == 0 && diamondsInRequester() == 0 && diamondsInOutput() == 0,
                    "Save a genuine in-progress paid CPU run without any delivered product");
            assertPaidReceipt(run);
            var data = new CompoundTag();
            data.putInt("schema", 1);
            data.putString("phase", "saved");
            data.putLong("pid", ProcessHandle.current().pid());
            data.putLong("saved_tick", level.getGameTime());
            data.putUUID("job", link.getCraftingID());
            data.put("run", run.save());
            data.put("source", controller.patternRunSources().save());
            data.put("provider", provider.state().save());
            data.put("jobs", PatternJobs.get(level).save(new CompoundTag(), level.registryAccess()));
            data.put("first", mirrorData(first));
            data.put("second", mirrorData(second));
            data.put("cpu_link", linkData(cpu.getCluster().craftingLogic.getLastLink()));
            data.put("requester_link", linkData(link));
            data.put("interface", interfaceData());
            marker(level).replace(data);
            controller.setChanged();
            provider.setChanged();
            first.setChanged();
            second.setChanged();
            cpu.setChanged();
            drive.setChanged();
            power.setChanged();
            requester.setChanged();
            ModularMachine.LOGGER.info(
                    "MMCE_AE_CPU_RESTART phase=save pid={} job={} run={} progress={} provider={} slot={} requester=ae_interface",
                    ProcessHandle.current().pid(),
                    link.getCraftingID(),
                    run.runId(),
                    run.progress(),
                    provider.providerId(),
                    provider.state().current(0).orElseThrow().address());
        }

        private void verifyCheckpoint(CompoundTag data) {
            var level = helper.getLevel();
            var run = controller.runningRecipe().orElseThrow();
            var requested = requester.getInterfaceLogic().getRequestedJobs();
            helper.assertTrue(
                    requested.size() == 1,
                    "The real Interface BE must restore exactly one native requester link from disk");
            link = requested.iterator().next();
            var cpuLink = cpu.getCluster().craftingLogic.getLastLink();
            helper.assertTrue(
                    link.getCraftingID().equals(data.getUUID("job")) && cpuLink != null && cpuLink.getCraftingID().equals(data.getUUID("job")) && linkData(link).equals(data.getCompound("requester_link")) && linkData(cpuLink).equals(data.getCompound("cpu_link")) && interfaceData().equals(data.getCompound("interface")) && !link.isCanceled() && !link.isDone() && !cpuLink.isCanceled() && !cpuLink.isDone() && cpu.getCluster().isBusy(),
                    "Both actual native CPU/requester links, Interface config/storage/upgrades and nonterminal status must survive the JVM");
            helper.assertTrue(
                    run.save().equals(data.getCompound("run")) && controller.patternRunSources().save().equals(data.get("source")) && provider.state().save().equals(data.get("provider")) && PatternJobs.get(level).save(new CompoundTag(), level.registryAccess())
                            .equals(data.getCompound("jobs")),
                    "Disk loading must preserve the complete frozen run, sidecar, stable provider slot/generation/receipt/hold and CPU job authority");
            helper.assertTrue(
                    mirrorData(first).equals(data.getCompound("first")) && mirrorData(second).equals(data.getCompound("second")) && first.resolveProvider().orElseThrow() == provider && second.resolveProvider().orElseThrow() == provider,
                    "Both stable saved mirror references and revisions must still resolve their original provider");
            helper.assertTrue(
                    counters.started == 0 && counters.ticks == 0 && counters.finished == 0 && diamondsInRequester() == 0 && diamondsInOutput() == 0,
                    "World loading and real network restoration must not replay startup, tick payment, finish or delivery");
            assertPaidReceipt(run);
            assertMeInputsEmpty();
            helper.assertTrue(
                    PatternJobs.canStart(level, link.getCraftingID()),
                    "Restored persisted authority must resolve the real same-ID live CPU link rather than a fabricated test receipt");
        }

        private void assertPaidReceipt(FrozenRecipeRun run) {
            var scope = provider.state().current(0).orElseThrow().resources();
            var receipt = scope.receipts().get(link.getCraftingID());
            var remaining = Map.of(waterKey(), (long) (DURATION - run.progress()));
            helper.assertTrue(
                    receipt != null && receipt.status() == JobStatus.ACTIVE && receipt.remaining().equals(remaining) && receipt.runs().equals(Set.of(run.runId())) && scope.physical().equals(remaining) && scope.unowned().isEmpty() && scope.unownedRuns().isEmpty() && scope.receipts().size() == 1,
                    "Exactly the actual CPU receipt must retain all future fluid fees and the sole paid run hold");
            var source = PatternRunSources.source(controller, run);
            helper.assertTrue(
                    source != null && source.provider() == provider && source.current(),
                    "The frozen paid source must resolve the original stable provider after both mirror gateways deduplicate");
        }

        private void nativeOutputReady() {
            helper.assertTrue(
                    controller.runningRecipe().isEmpty() && diamondsInOutput() == 1 && diamondsInRequester() == 0,
                    "The restored native ticker must complete exactly one real diamond before automatic return");
            helper.assertTrue(
                    !link.isDone() && !link.isCanceled() && cpu.getCluster().isBusy(),
                    "The native CPU/requester order must still await the actual produced item returning to ME");
        }

        private void installImporter() {
            importer = PartHelper
                    .setPart(helper.getLevel(), output.getBlockPos().east(), Direction.WEST, player, AEParts.IMPORT_BUS.get());
            helper.assertTrue(importer != null, "Place a real Import Bus addressing the actual output inventory");
            importer.getMainNode().setOwningPlayerId(IPlayerRegistry.getPlayerId(player));
        }

        private void importerReady() {
            helper.assertTrue(importer.getGridNode() != null, "The real output Import Bus node must initialize");
        }

        private void connectImporter() {
            GridHelper.createConnection(providerNode(), importer.getGridNode());
        }

        private void completed(CompoundTag data) {
            var job = PatternJobs.get(helper.getLevel()).job(data.getUUID("job"));
            var scope = provider.state().current(0).orElseThrow().resources();
            var receipt = scope.receipts().get(data.getUUID("job"));
            helper.assertTrue(
                    importer.getGridNode().getGrid() == grid() && importer.getMainNode().isActive() && importer.isPowered() && link.isDone() && !link.isCanceled() && job != null && job.status() == JobStatus.COMPLETED && !cpu.getCluster().isBusy() && requester.getInterfaceLogic().getRequestedJobs().isEmpty() && diamondsInRequester() == 1 && diamondsInOutput() == 0,
                    "Actual automatic import must finish the restored CPU order and deliver one product to the native Interface exactly once");
            helper.assertTrue(
                    controller.runningRecipe().isEmpty() && counters.started == 0 && counters.finished == 1 && counters.ticks == DURATION - data.getCompound("run").getInt("progress") && scope.receipts().size() == 1 && receipt != null && receipt.status() == JobStatus.COMPLETED && receipt.remaining().isEmpty() && receipt.runs().isEmpty() && scope.physical().isEmpty() && scope.unowned().isEmpty() && scope.unownedRuns().isEmpty() && ((CompoundTag) controller.patternRunSources().save()).getList("sources", 10).isEmpty(),
                    "Only remaining ticks may pay after restart; finish, receipt hold/source release and terminal proof must occur once without unowned conversion");
            assertMeInputsEmpty();
        }

        private void assertMeInputsEmpty() {
            var stock = grid().getStorageService().getInventory().getAvailableStacks();
            helper.assertTrue(
                    stock.get(IRON) == 0 && stock.get(GOLD) == 0 && stock.get(WATER) == 0 && stock.get(DIAMOND) == 0,
                    "Real ME inputs must remain withdrawn once and no extra product may remain outside the native requester");
        }

        private void assertJoined(String name, IGridNode node, IGrid expected) {
            helper.assertTrue(
                    node.getGrid() == expected,
                    "Physical node " + name + " must join the provider grid without test-created links; actual=" + nodeDiagnostic(
                            node) + ", provider=" + nodeDiagnostic(providerNode()));
        }

        private String nodeDiagnostic(IGridNode node) {
            if (node == null) {
                return "node=null";
            }
            return "owner=" + node.getOwner().getClass().getSimpleName() + ", grid=" + System
                    .identityHashCode(node.getGrid()) + ", gridSize=" + node.getGrid().size() + ", active=" +
                    node
                            .isActive() +
                    ", powered=" + node.isPowered() + ", booted=" + node.hasGridBooted() + ", channels=" + node
                            .meetsChannelRequirements() +
                    ", connectedSides=" + node
                            .getConnectedSides() +
                    ", links=" + node.getConnections().size();
        }

        private long diamondsInRequester() {
            var stack = requester.getInterfaceLogic().getStorage().getStack(0);
            helper.assertTrue(
                    stack == null || DIAMOND.equals(stack.what()),
                    "The native requester slot must contain only the configured actual product");
            return stack == null ? 0 : stack.amount();
        }

        private int diamondsInOutput() {
            int count = 0;
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                var stack = output.resources().inventory().getStackInSlot(slot);
                if (stack.is(Items.DIAMOND)) {
                    count += stack.getCount();
                }
            }
            return count;
        }

        private PatternResourceKey waterKey() {
            return PatternResourceKey
                    .capture(new NetworkHatchResource.Fluid(new FluidStack(Fluids.WATER, 1)), helper.getLevel().registryAccess());
        }

        private PatternResourceKey itemKey(Item item) {
            return PatternResourceKey
                    .capture(new NetworkHatchResource.Item(new ItemStack(item)), helper.getLevel().registryAccess());
        }

        private CompoundTag interfaceData() {
            var tag = new CompoundTag();
            requester.getInterfaceLogic().writeToNBT(tag, helper.getLevel().registryAccess());
            return tag;
        }

        private CompoundTag mirrorData(PatternMirrorBlockEntity mirror) {
            return mirror.saveWithoutMetadata(helper.getLevel().registryAccess())
                    .getCompound(PatternMirrorBlockEntity.DATA_TAG);
        }

        private void bind(PatternMirrorBlockEntity mirror) {
            player.setPos(mirror.getBlockPos().getCenter());
            helper.assertTrue(
                    mirror.bind(
                            player,
                            mirror.bindingRevision(),
                            new PatternProviderReference(
                                    helper.getLevel().dimension().location(),
                                    provider.getBlockPos(),
                                    provider.providerId())),
                    "Bind a real mirror using nearby-player permissions and the current binding revision");
        }
    }

    private static CompoundTag linkData(ICraftingLink link) {
        var data = new CompoundTag();
        link.writeToNBT(data);
        return data;
    }

    private static Marker marker(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(MARKERS, MARKER);
    }

    private static final class Marker extends SavedData {

        private CompoundTag data = new CompoundTag();

        private void replace(CompoundTag replacement) {
            data = replacement.copy();
            setDirty();
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.put("restart", data.copy());
            return tag;
        }

        private static Marker load(CompoundTag tag, HolderLookup.Provider registries) {
            var marker = new Marker();
            marker.data = tag.getCompound("restart").copy();
            return marker;
        }
    }

    private static final class Counters {

        private int started;
        private int ticks;
        private int finished;
    }
}
