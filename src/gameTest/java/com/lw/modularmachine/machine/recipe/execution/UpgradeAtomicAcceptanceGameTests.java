package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.upgrade.UpgradeBusData;
import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeItemData;
import com.lw.modularmachine.api.upgrade.UpgradeRuntimeData;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.api.upgrade.UpgradeStartCost;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.UpgradeBusBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeCatalogService;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeCompatibility;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeDefinition;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeRestrictions;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.BeforeBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Actual aggregate and multi-run transactions with current-source runtime
 * proposals.
 */
@GameTestHolder("mmcece_upgrade_atomic_acceptance")
@PrefixGameTestTemplate(false)
public final class UpgradeAtomicAcceptanceGameTests {

    private static final String BATCH = "upgrade_atomic_acceptance";
    private static final String THREAD = "upgrade_atomic";
    private static final ResourceLocation MACHINE = id("test_upgrade_atomic_acceptance");
    private static final ResourceLocation RECIPE = id("mmcece/test_upgrade_atomic_acceptance");
    private static final ResourceLocation HANDLER = id("test_upgrade_atomic_handler");
    private static final ResourceLocation INITIAL = id("test_upgrade_atomic_initial");
    private static final ResourceLocation ACTIVE = id("test_upgrade_atomic_active");
    private static final ResourceLocation OBSERVER = id("test_upgrade_atomic_observer");
    private static final Map<BlockPos, Scenario> SCENARIOS = new HashMap<>();
    private static List<UpgradeDefinition> savedDefinitions;

    private UpgradeAtomicAcceptanceGameTests() {}

    @BeforeBatch(batch = BATCH)
    public static void install(ServerLevel level) {
        savedDefinitions = UpgradeCatalogService.snapshot().definitions();
        UpgradeRuntimeData.register(HANDLER, (context, data) -> SCENARIOS.get(context.controller()).propose(context, data));
        var definitions = new ArrayList<>(savedDefinitions);
        definitions.add(definition("echo_shard", INITIAL, 1));
        definitions.add(definition("prismarine_shard", ACTIVE, 2));
        UpgradeCatalogService.replaceDefinitions(definitions);
        RecipeLifecycleEvents.register(
                OBSERVER,
                EnumSet.of(
                        RecipeLifecycleEvents.Type.STARTED,
                        RecipeLifecycleEvents.Type.TICK,
                        RecipeLifecycleEvents.Type.FINISHED),
                context -> {
                    var scenario = SCENARIOS.get(context.controllerPosition());
                    if (scenario != null && context.machine().equals(MACHINE)) {
                        switch (context.type()) {
                            case STARTED -> scenario.starts += context.after().size();
                            case TICK -> scenario.ticks += context.after().size();
                            case FINISHED -> scenario.finishes += context.before().size();
                            default -> throw new IllegalStateException("Unexpected lifecycle event");
                        }
                    }
                });
    }

    @AfterBatch(batch = BATCH)
    public static void cleanup(ServerLevel level) {
        SCENARIOS.values().forEach(Scenario::cleanup);
        SCENARIOS.clear();
        RecipeLifecycleEvents.remove(OBSERVER);
        UpgradeRuntimeData.remove(HANDLER);
        UpgradeCatalogService.replaceDefinitions(savedDefinitions);
        savedDefinitions = null;
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 1000)
    public static void ordinary_two_instances_runtime_proposals_are_atomic_with_native_progress(GameTestHelper helper) {
        verify(helper, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 1000)
    public static void factory_two_runs_runtime_proposals_are_atomic_with_native_progress(GameTestHelper helper) {
        verify(helper, true);
    }

    private static void verify(GameTestHelper helper, boolean factory) {
        var scenario = new Scenario(helper, factory);
        helper.startSequence().thenWaitUntil(scenario::ready).thenExecute(scenario::start)
                .thenExecuteAfter(8, scenario::resourceBlocked).thenExecute(scenario::supply).thenWaitUntil(scenario::pending)
                .thenExecuteAfter(8, scenario::outputBlocked).thenExecute(scenario::release).thenWaitUntil(scenario::finished)
                .thenExecuteAfter(8, scenario::finished).thenSucceed();
    }

    private static UpgradeDefinition definition(String item, ResourceLocation id, int tickConsume) {
        return new UpgradeDefinition(
                ResourceLocation.withDefaultNamespace(item),
                new UpgradeEntry(id, 1, 1, 1, 1, 1, 1, 1),
                new UpgradeCompatibility(Set.of(MACHINE), Set.of()),
                null,
                null,
                null,
                null,
                new UpgradeStartCost(0, 1),
                null,
                null,
                UpgradeRestrictions.NONE,
                new UpgradeStartCost(0, tickConsume),
                HANDLER,
                HANDLER);
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final boolean factory;
        private final int runCount;
        private final BlockPos origin;
        private final StructureService.StructureSubject owner;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity energy;
        private final UpgradeBusBlockEntity bus;
        private List<UUID> runIds;
        private List<CompoundTag> blockedRuns;
        private CompoundTag blockedBus;
        private int starts;
        private int ticks;
        private int finishes;
        private int finishOffers;
        private int tickOffers;
        private String lastOffer = "none";
        private String lastDiagnostic;

        private Scenario(GameTestHelper helper, boolean factory) {
            this.helper = helper;
            this.factory = factory;
            runCount = factory ? 2 : 1;
            origin = new BlockPos(factory ? 54136 : 54008, 80, 54008);
            var level = helper.getLevel();
            level.setChunkForced(origin.getX() >> 4, origin.getZ() >> 4, true);
            for (var position : List
                    .of(origin, origin.offset(-1, 0, 1), origin.offset(1, 0, 1), origin.offset(-1, 1, 1), origin.south())) {
                level.removeBlock(position, false);
            }
            level.setBlockAndUpdate(
                    origin,
                    factory ? FactoryControllerBlock.withOrientation(
                            MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                            MachineOrientation.IDENTITY) :
                            MachineControllerBlock.withOrientation(
                                    MachineRegistries.CONTROLLER.get().defaultBlockState(),
                                    MachineOrientation.IDENTITY));
            owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
            input = hatch(level, origin.offset(-1, 0, 1), "item_input_bus_normal");
            output = hatch(level, origin.offset(1, 0, 1), "item_output_bus_normal");
            energy = hatch(level, origin.offset(-1, 1, 1), "energy_input_hatch_normal");
            level.setBlockAndUpdate(
                    origin.south(),
                    MachineRegistries.UPGRADE_BUSES.get("upgrade_bus_normal").get().defaultBlockState());
            bus = (UpgradeBusBlockEntity) level.getBlockEntity(origin.south());
            bus.inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD, 32));
            SCENARIOS.put(origin, this);
            if (owner instanceof FactoryControllerBlockEntity controller) {
                controller.bindMachine(MACHINE);
                controller.threadConfiguration().replaceThreads(
                        List.of(
                                new FactoryThreadState(
                                        THREAD,
                                        MACHINE,
                                        RECIPE,
                                        true,
                                        0,
                                        2,
                                        0,
                                        FactoryThreadState.State.IDLE,
                                        FactoryThreadState.Reason.NONE,
                                        0,
                                        UpgradeSnapshot.identity(0))));
            } else {
                ((MachineControllerBlockEntity) owner).bindMachine(MACHINE);
            }
        }

        private void ready() {
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
            bus.serverTick();
            if (owner instanceof FactoryControllerBlockEntity controller) {
                controller.serverTick();
            } else {
                ((MachineControllerBlockEntity) owner).serverTick();
            }
            helper.assertTrue(
                    bus.upgradeCatalogValid() && bus.boundOwner().filter(origin::equals).isPresent() && MachineRecipeService.catalogFor(owner).filter(c -> c.definition(RECIPE.toString()) != null)
                            .isPresent(),
                    "Wait for the actual structure, upgrade binding and published native recipe");
        }

        private void start() {
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 2));
            input.resources().inventory().setStackInSlot(1, new ItemStack(Items.EMERALD, 2));
            helper.assertValueEqual(
                    energy.resources().energy().receiveEnergy(18, false),
                    18,
                    "Supply exactly three native ticks for two instances");
            try (var search = factory ? RecipeSearch.beginFactory((FactoryControllerBlockEntity) owner, THREAD)
                    .orElseThrow() : RecipeSearch.begin((MachineControllerBlockEntity) owner).orElseThrow()) {
                RecipeStartPlan selected = null;
                for (int attempt = 0; attempt < 100 && selected == null; attempt++) {
                    var result = search.advance(65_536);
                    helper.assertTrue(
                            result.status() != RecipePlanner.Status.NO_MATCH,
                            "The legal upgraded two-instance recipe must match");
                    selected = result.plan().orElse(null);
                }
                helper.assertTrue(selected != null, "Select the actual native recipe");
                boolean committed = factory ? FactoryParallelStarter.commit(
                        (FactoryControllerBlockEntity) owner,
                        THREAD,
                        Collections.nCopies(2, selected),
                        1_000_000) == FactoryParallelStarter.Result.STARTED : AtomicRecipeStarter.start(selected, 1_000_000)
                                .committed();
                helper.assertTrue(committed, "The real starter must commit the aggregate or independent run batch");
            }
            var runs = runs();
            runIds = runs.stream().map(FrozenRecipeRun::runId).toList();
            helper.assertTrue(
                    runs.size() == runCount && runIds.stream().distinct().count() == runCount && runs.stream().mapToInt(FrozenRecipeRun::parallelInstances).sum() == 2 && runs.stream().allMatch(run -> run.progress() == 0) && starts == runCount && ticks == 0 && finishes == 0,
                    "Ordinary must install one two-instance run; factory must install two distinct one-instance runs");
            helper.assertTrue(
                    input.resources().inventory().getStackInSlot(0).isEmpty() && input.resources().inventory().getStackInSlot(1).getCount() == (factory ? 0 : 1) && bus.inventory().getStackInSlot(0).getCount() == 30,
                    "Scaled dirt and fixed emerald must pay per paid run, and startup upgrade costs per instance");
            try (var debit = energy.resources().energyStorage().acquire(energy.resources().resourceRevision())) {
                helper.assertTrue(debit.extractExact(17), "Internally debit17FE through the real input-hatch lease");
                debit.resolve(true);
                debit.publish();
            }
            helper.assertValueEqual(
                    energy.resources().energy().stored(),
                    1L,
                    "Leave an insufficient native FE balance after startup");
            bus.inventory().setStackInSlot(0, new ItemStack(Items.PRISMARINE_SHARD, 30));
            bus.serverTick();
            output.resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 62));
            for (int slot = 1; slot < output.resources().inventory().getSlots(); slot++) {
                output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
            }
            blockedRuns = runs.stream().map(FrozenRecipeRun::save).toList();
            blockedBus = bus.saveWithoutMetadata(helper.getLevel().registryAccess());
        }

        private void resourceBlocked() {
            helper.assertTrue(
                    runs().stream().map(FrozenRecipeRun::save).toList().equals(blockedRuns) && energy.resources().energy().stored() == 1 && starts == runCount && ticks == 0 && finishes == 0 && bus.inventory().getStackInSlot(0).getCount() == 30 && UpgradeItemData.read(bus.inventory().getStackInSlot(0)).isEmpty() && bus.upgradeCustomData(ACTIVE).isEmpty() && output.resources().inventory().getStackInSlot(0).getCount() == 62,
                    "Insufficient native FE cannot commit runtime proposals, upgrade fees, trigger output or progress");
        }

        private void supply() {
            helper.assertValueEqual(
                    energy.resources().energy().receiveEnergy(17, false),
                    17,
                    "Resume using the exact unpaid native balance");
        }

        private UpgradeRuntimeData.Update propose(UpgradeRuntimeData.Context context, CompoundTag data) {
            lastOffer = context.phase() + "/definition=" + context.definition() + "/instances=" + context
                    .instances() + "/runs=" + context.runs();
            if (context.phase() == UpgradeRuntimeData.Phase.TICK) {
                tickOffers++;
            }
            helper.assertTrue(
                    context.definition().equals(ACTIVE) && context.instances() == 2 && context.runs().size() == runCount && context.runs().stream().mapToInt(UpgradeRuntimeData.Run::instances).sum() == 2 && context.runs().stream().map(UpgradeRuntimeData.Run::runId).toList().equals(runIds),
                    "Runtime proposals must use the currently installed source and exact paid run identities");
            var item = context.items().getFirst();
            var itemData = item.data();
            String phase = context.phase() == UpgradeRuntimeData.Phase.TICK ? "tick" : "finish";
            data.putInt(phase + "_commits", data.getInt(phase + "_commits") + 1);
            data.putLong(phase + "_instances", data.getLong(phase + "_instances") + context.instances());
            itemData.putInt(phase + "_commits", itemData.getInt(phase + "_commits") + 1);
            itemData.putLong(phase + "_instances", itemData.getLong(phase + "_instances") + context.instances());
            if (context.phase() == UpgradeRuntimeData.Phase.FINISHED) {
                finishOffers++;
                helper.assertTrue(
                        context.runs().stream().allMatch(run -> run.progress() == 3),
                        "FINISHED receives only duration-complete paid runs");
            }
            return new UpgradeRuntimeData.Update(
                    Optional.of(new UpgradeBusData.Update(data)),
                    List.of(
                            new UpgradeRuntimeData.ItemUpdate(
                                    item.slot(),
                                    Optional.of(new UpgradeItemData.Update(itemData)),
                                    new UpgradeStartCost(0, context.phase() == UpgradeRuntimeData.Phase.FINISHED ? 1 : 0))));
        }

        private void pending() {
            var current = diagnostic();
            if (!current.equals(lastDiagnostic)) {
                ModularMachine.LOGGER.info("Upgrade atomic acceptance pending {}", current);
                lastDiagnostic = current;
            }
            helper.assertTrue(
                    runs().size() == runCount && runs().stream().allMatch(run -> run.pendingOutput() && run.progress() == 3),
                    "Both actual run forms must reach complete-output blockage: " + current);
            blockedRuns = runs().stream().map(FrozenRecipeRun::save).toList();
            blockedBus = bus.saveWithoutMetadata(helper.getLevel().registryAccess());
            outputBlocked();
        }

        private void outputBlocked() {
            helper.assertTrue(
                    runs().stream().map(FrozenRecipeRun::save).toList().equals(blockedRuns) && energy.resources().energy().stored() == 0 && starts == runCount && ticks == 3 * runCount && finishes == 0 && finishOffers == 0 && bus.inventory().getStackInSlot(0).is(Items.PRISMARINE_SHARD) && bus.inventory().getStackInSlot(0).getCount() == 18 && bus.saveWithoutMetadata(helper.getLevel().registryAccess()).equals(blockedBus) && output.resources().inventory().getStackInSlot(0).is(Items.IRON_INGOT) && output.resources().inventory().getStackInSlot(0).getCount() == 64,
                    "Three successful ticks must jointly charge current-source costs and native FE; blocked finish cannot publish or charge again");
            data(3, 0);
        }

        private void release() {
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                output.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
            }
        }

        private void finished() {
            helper.assertTrue(
                    runs().isEmpty() && energy.resources().energy().stored() == 0 && starts == runCount && ticks == 3 * runCount && finishes == runCount && finishOffers == 1 && bus.inventory().getStackInSlot(0).getCount() == 16 && output.resources().inventory().getStackInSlot(0).is(Items.DIAMOND) && output.resources().inventory().getStackInSlot(0).getCount() == 2 && input.resources().inventory().getStackInSlot(0).isEmpty() && input.resources().inventory().getStackInSlot(1).getCount() == (factory ? 0 : 1),
                    "FINISHED proposal, fee, all native outputs and run removal must commit exactly once without startup or trigger replay");
            data(3, 1);
            for (int slot = 1; slot < output.resources().inventory().getSlots(); slot++) {
                helper.assertTrue(
                        output.resources().inventory().getStackInSlot(slot).isEmpty(),
                        "Completion cannot replay trigger or output into another slot");
            }
        }

        private void data(int tick, int finish) {
            for (var data : List.of(bus.upgradeCustomData(ACTIVE), UpgradeItemData.read(bus.inventory().getStackInSlot(0)))) {
                helper.assertTrue(
                        data.getInt("tick_commits") == tick && data.getLong("tick_instances") == tick * 2L && data.getInt("finish_commits") == finish && data.getLong("finish_instances") == finish * 2L,
                        "Both bus and item proposals must reflect only the same committed native progress and completion");
            }
        }

        private List<FrozenRecipeRun> runs() {
            return owner instanceof FactoryControllerBlockEntity controller ? controller.runSet(THREAD)
                    .runs() : ((MachineControllerBlockEntity) owner).runningRecipe().stream().toList();
        }

        private String diagnostic() {
            return "owner=" + origin + ", factory=" + factory + ", runs=" + runs().stream()
                    .map(
                            run -> run.runId() + "/" + run.progress() + "/" + run.duration() + "/pending=" + run
                                    .pendingOutput() + "/instances=" + run.parallelInstances() + "/lastTick=" + run.lastProgressTick())
                    .toList() + ", status=" +
                    (owner instanceof FactoryControllerBlockEntity controller ? controller.scheduler()
                            .channel(THREAD).reason() :
                            ((MachineControllerBlockEntity) owner)
                                    .recipeRunStatus()) +
                    ", commit=" + (owner instanceof FactoryControllerBlockEntity controller ? controller
                            .canCommitStructure() :
                            ((MachineControllerBlockEntity) owner)
                                    .canCommitProduction()) +
                    ", structure=" + owner.structureRegistration().verifier
                            .state() +
                    ", energy=" + energy.resources().energy()
                            .stored() +
                    ", events=" + starts + "/" + ticks + "/" + finishes + ", offers=" + tickOffers + "/" + finishOffers + ", bus=" + bus
                            .inventory().getStackInSlot(0) +
                    ", busValid=" + bus
                            .upgradeCatalogValid() +
                    ", busData=" + bus
                            .upgradeCustomData(ACTIVE) +
                    ", itemData=" + UpgradeItemData
                            .read(bus.inventory().getStackInSlot(0)) +
                    ", output=" + output
                            .saveWithoutMetadata(
                                    helper.getLevel()
                                            .registryAccess()) +
                    ", lastOffer=" + lastOffer;
        }

        private void cleanup() {
            ModularMachine.LOGGER.info("Upgrade atomic acceptance cleanup {}", diagnostic());
            var level = helper.getLevel();
            for (var position : List
                    .of(origin, input.getBlockPos(), output.getBlockPos(), energy.getBlockPos(), bus.getBlockPos())) {
                level.removeBlock(position, false);
            }
            level.setChunkForced(origin.getX() >> 4, origin.getZ() >> 4, false);
        }
    }

    private static MachineHatchBlockEntity hatch(ServerLevel level, BlockPos position, String id) {
        level.setBlockAndUpdate(position, MachineRegistries.HATCHES.get(id).get().defaultBlockState());
        return (MachineHatchBlockEntity) level.getBlockEntity(position);
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("mmcece", path);
    }
}
