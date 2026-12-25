package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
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
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 256 symbolic rows really consume 257 distinct component keys before a run4
 * save/read round trip.
 */
@GameTestHolder("mmcece_paid_many_keys")
@PrefixGameTestTemplate(false)
public final class PaidRunManyKeysGameTests {

    private static final String BATCH = "paid_many_keys";
    private static final String THREAD = "many_keys";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_paid_many_keys");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_paid_many_keys");
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:paid_many_keys");
    private static final Map<BlockPos, Scenario> SCENARIOS = new HashMap<>();

    private PaidRunManyKeysGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void cleanup(ServerLevel level) {
        RecipeLifecycleEvents.remove(OBSERVER);
        SCENARIOS.values().forEach(Scenario::cleanup);
        SCENARIOS.clear();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 1200)
    public static void ordinary_257_actual_component_keys_pay_once_and_run4_omits_startup(GameTestHelper helper) {
        verify(helper, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 1200)
    public static void factory_257_actual_component_keys_pay_once_and_run4_omits_startup(GameTestHelper helper) {
        verify(helper, true);
    }

    private static void verify(GameTestHelper helper, boolean factory) {
        var scenario = new Scenario(helper, factory);
        helper.startSequence().thenWaitUntil(scenario::ready).thenExecute(scenario::start).thenWaitUntil(scenario::pending)
                .thenExecuteAfter(8, scenario::blocked).thenExecute(scenario::release).thenWaitUntil(scenario::finished)
                .thenExecuteAfter(8, scenario::finished).thenSucceed();
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final BlockPos origin;
        private final StructureService.StructureSubject owner;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity energy;
        private int starts;
        private int ticks;
        private int finishes;
        private UUID runId;
        private CompoundTag pendingRun;
        private long captureNanos;
        private long refreshNanos;
        private long searchOpenNanos;
        private long searchAdvanceNanos;
        private long searchAdvanceMaxNanos;
        private long searchWork;
        private int searchVisits;
        private long starterNanos;
        private long maximumSampledCallNanos;

        private Scenario(GameTestHelper helper, boolean factory) {
            this.helper = helper;
            origin = new BlockPos(factory ? 50136 : 50008, 80, 50008);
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
            input = hatch(level, origin.offset(-1, 0, 1), "item_input_bus_normal");
            output = hatch(level, origin.offset(1, 0, 1), "item_output_bus_normal");
            energy = hatch(level, origin.offset(-1, 1, 1), "energy_input_hatch_normal");
            helper.assertTrue(
                    input.resources().inventory().getSlots() >= 257,
                    "Start the actual JVM with COMMON input normal512 before loading the world");
            owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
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
                                        1,
                                        0,
                                        FactoryThreadState.State.IDLE,
                                        FactoryThreadState.Reason.NONE,
                                        0,
                                        UpgradeSnapshot.identity(0))));
            } else {
                ((MachineControllerBlockEntity) owner).bindMachine(MACHINE);
            }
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

        private void ready() {
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
            boolean ready = owner instanceof FactoryControllerBlockEntity factory ? factory
                    .canCommitStructure() : ((MachineControllerBlockEntity) owner).canCommitProduction();
            helper.assertTrue(
                    ready && MachineRecipeService.catalogFor(owner).filter(catalog -> catalog.definition(RECIPE.toString()) != null)
                            .isPresent(),
                    "Wait for the actual structure and 256-row published catalog");
        }

        private void start() {
            for (int key = 0; key < 257; key++) {
                var stack = new ItemStack(Items.IRON_INGOT);
                stack.set(DataComponents.CUSTOM_NAME, Component.literal("paid_exact_key_" + key));
                input.resources().inventory().setStackInSlot(key, stack);
            }
            helper.assertValueEqual(energy.resources().energy().receiveEnergy(12, false), 12, "Three precise FE ticks");
            long startedAt = System.nanoTime();
            var captured = RecipeExecutionTicket.capture(owner);
            captureNanos = System.nanoTime() - startedAt;
            helper.assertTrue(captured.isPresent(), "The timing sample must capture the actual complete source");
            var sampleTicket = captured.orElse(null);
            startedAt = System.nanoTime();
            var refreshed = sampleTicket.refreshForPreparation();
            refreshNanos = System.nanoTime() - startedAt;
            helper.assertTrue(refreshed.isPresent(), "The measured complete source must still admit a fresh ticket");
            startedAt = System.nanoTime();
            var search = owner instanceof FactoryControllerBlockEntity factory ? RecipeSearch.beginFactory(factory, THREAD)
                    .orElseThrow() : RecipeSearch.begin((MachineControllerBlockEntity) owner).orElseThrow();
            searchOpenNanos = System.nanoTime() - startedAt;
            try (search) {
                RecipeStartPlan selected = null;
                for (int visit = 0; visit < 512 && selected == null; visit++) {
                    startedAt = System.nanoTime();
                    var result = search.advance(65_536);
                    long elapsed = System.nanoTime() - startedAt;
                    searchAdvanceNanos += elapsed;
                    searchAdvanceMaxNanos = Math.max(searchAdvanceMaxNanos, elapsed);
                    searchVisits++;
                    searchWork += result.workUsed();
                    helper.assertTrue(
                            result.status() != RecipePlanner.Status.NO_MATCH,
                            "257 actual physical keys must satisfy the legal 256 mixed rows");
                    selected = result.plan().orElse(null);
                }
                helper.assertTrue(
                        selected != null && selected.recipe().id().equals(RECIPE.toString()),
                        "Select the exact 257-key declaration");
                helper.assertTrue(
                        selected.deductions().stream().map(RecipeStartPlan.Deduction::key).distinct().count() == 257 && selected.deductions().stream().mapToLong(RecipeStartPlan.Deduction::count).sum() == 257,
                        "This witness must contain 257 different exact component keys, rather than one key with amount257");
                startedAt = System.nanoTime();
                boolean started = owner instanceof FactoryControllerBlockEntity factory ? FactoryRecipeStarter
                        .start(factory, THREAD, selected, 1_000_000) == FactoryRecipeStarter.Result.STARTED : AtomicRecipeStarter
                                .start(selected, 1_000_000).committed();
                starterNanos = System.nanoTime() - startedAt;
                helper.assertTrue(started, "The actual starter must commit the entire257-key input proof");
            }
            maximumSampledCallNanos = Math.max(
                    Math.max(captureNanos, refreshNanos),
                    Math.max(searchOpenNanos, Math.max(searchAdvanceMaxNanos, starterNanos)));
            ModularMachine.LOGGER.info(
                    "MMCE_MANY_KEYS_START_TIMING factory={} declarationRows=256 exactKeys=257 physicalInputSlots={} searchWorkBudget=65536 starterWorkBudget=1000000 captureNanos={} freshNanos={} searchOpenNanos={} searchVisits={} searchWork={} searchAdvanceTotalNanos={} searchAdvanceMaxNanos={} starterCallNanos={} maximumSampledSynchronousCallNanos={} sampleOnly=true ordinaryServerBenchmark=false",
                    owner instanceof FactoryControllerBlockEntity,
                    input.resources().inventory().getSlots(),
                    captureNanos,
                    refreshNanos,
                    searchOpenNanos,
                    searchVisits,
                    searchWork,
                    searchAdvanceNanos,
                    searchAdvanceMaxNanos,
                    starterNanos,
                    maximumSampledCallNanos);
            helper.assertTrue(
                    run() != null && run().progress() == 0 && starts == 1 && ticks == 0 && finishes == 0 && energy.resources().energy().stored() == 12,
                    "Install exactly one paid run after consuming all distinct keys");
            allInputsEmpty();
            runId = run().runId();
            verifyPaidRead(run(), "started");
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
            }
        }

        private void verifyPaidRead(FrozenRecipeRun run, String stage) {
            long startedAt = System.nanoTime();
            var saved = run.save();
            long saveNanos = System.nanoTime() - startedAt;
            helper.assertTrue(
                    saved.getInt("schema") == 5 && saved.getCompound("definition").getList("inputs", Tag.TAG_COMPOUND).isEmpty(),
                    "The persisted paid definition must omit its already-consumed257-key startup vector");
            startedAt = System.nanoTime();
            var restored = FrozenRecipeRun.read(saved, helper.getLevel().registryAccess());
            long readNanos = System.nanoTime() - startedAt;
            startedAt = System.nanoTime();
            var savedAgain = restored.save();
            long resaveNanos = System.nanoTime() - startedAt;
            helper.assertTrue(
                    restored.runId().equals(runId) && savedAgain.equals(saved) && restored.resourceData(helper.getLevel().registryAccess()).get(RecipeResourceDefinitions.ITEM).inputs()
                            .isEmpty(),
                    "Actual run4 decoding must retain the full paid state and never reconstruct consumed startup keys");
            maximumSampledCallNanos = Math
                    .max(maximumSampledCallNanos, Math.max(saveNanos, Math.max(readNanos, resaveNanos)));
            ModularMachine.LOGGER.info(
                    "MMCE_MANY_KEYS_CODEC_TIMING factory={} stage={} declarationRows=256 consumedExactKeys=257 schema={} savedStartupRows={} saveNanos={} readNanos={} resaveNanos={} maximumSampledSynchronousCallNanos={} sampleOnly=true jvmRestart=false ordinaryServerBenchmark=false",
                    owner instanceof FactoryControllerBlockEntity,
                    stage,
                    saved.getInt("schema"),
                    saved.getCompound("definition").getList("inputs", Tag.TAG_COMPOUND).size(),
                    saveNanos,
                    readNanos,
                    resaveNanos,
                    maximumSampledCallNanos);
        }

        private void pending() {
            helper.assertTrue(
                    run() != null && run().runId().equals(runId) && run().pendingOutput() && run().progress() == 3,
                    "Normal ticking must advance the same paid257-key run to complete-output blockage");
            pendingRun = run().save();
            verifyPaidRead(run(), "pending_output");
            blocked();
        }

        private void blocked() {
            helper.assertTrue(
                    run() != null && run().save().equals(pendingRun) && energy.resources().energy().stored() == 0 && starts == 1 && ticks == 3 && finishes == 0,
                    "Blocked completion must retain the entire paid257-key run without another debit");
            allInputsEmpty();
        }

        private void release() {
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                output.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
            }
        }

        private void finished() {
            helper.assertTrue(
                    run() == null && starts == 1 && ticks == 3 && finishes == 1 && energy.resources().energy().stored() == 0 && output.resources().inventory().getStackInSlot(0).is(Items.DIAMOND) && output.resources().inventory().getStackInSlot(0).getCount() == 1,
                    "257-key input startup must complete only once and emit one full native output");
            allInputsEmpty();
            for (int slot = 1; slot < output.resources().inventory().getSlots(); slot++) {
                helper.assertTrue(
                        output.resources().inventory().getStackInSlot(slot).isEmpty(),
                        "No extra slot may receive replayed output");
            }
        }

        private void allInputsEmpty() {
            for (int slot = 0; slot < input.resources().inventory().getSlots(); slot++) {
                helper.assertTrue(
                        input.resources().inventory().getStackInSlot(slot).isEmpty(),
                        "Every one of the257 actual source keys must be paid exactly once");
            }
        }

        private FrozenRecipeRun run() {
            return owner instanceof FactoryControllerBlockEntity factory ? factory.run(THREAD)
                    .orElse(null) : ((MachineControllerBlockEntity) owner).runningRecipe().orElse(null);
        }

        private void cleanup() {
            var level = helper.getLevel();
            for (var hatch : List.of(input, output)) {
                for (int slot = 0; slot < hatch.resources().inventory().getSlots(); slot++) {
                    hatch.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
                }
            }
            for (var position : List.of(origin, input.getBlockPos(), output.getBlockPos(), energy.getBlockPos())) {
                level.removeBlock(position, false);
            }
            level.setChunkForced(origin.getX() >> 4, origin.getZ() >> 4, false);
        }
    }

    private static MachineHatchBlockEntity hatch(ServerLevel level, BlockPos position, String id) {
        level.setBlockAndUpdate(position, MachineRegistries.HATCHES.get(id).get().defaultBlockState());
        return (MachineHatchBlockEntity) level.getBlockEntity(position);
    }
}
