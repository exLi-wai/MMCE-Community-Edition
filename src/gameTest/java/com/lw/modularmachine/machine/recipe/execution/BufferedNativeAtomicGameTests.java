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
import com.lw.modularmachine.machine.recipe.resource.buffered.RecipeBufferComponent;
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
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.breakinblocks.neovitae.api.soul.AnimaTicket;
import com.breakinblocks.neovitae.common.datacomponent.Anima;
import com.breakinblocks.neovitae.common.datacomponent.Binding;
import com.breakinblocks.neovitae.common.datacomponent.NVDataComponents;
import com.breakinblocks.neovitae.common.item.BloodOrbItem;
import com.breakinblocks.neovitae.util.helper.AnimaHelper;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Real buffered hatches and native resources through the ordinary/factory
 * start, tick and finish engines.
 */
@GameTestHolder("mmcece_buffered_native_atomic")
@PrefixGameTestTemplate(false)
public final class BufferedNativeAtomicGameTests {

    private static final String BATCH = "buffered_native_atomic";
    private static final String THREAD = "buffered_native";
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:buffered_native_atomic");
    private static final Map<BlockPos, Counters> COUNTERS = new HashMap<>();

    private BufferedNativeAtomicGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void removeObserver(ServerLevel level) {
        RecipeLifecycleEvents.remove(OBSERVER);
        COUNTERS.clear();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void ordinary_heat_shortage_and_blocked_heat_output_keep_native_resources_atomic(GameTestHelper helper) {
        verify(helper, BufferKind.HEAT, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void factory_heat_shortage_and_blocked_heat_output_keep_native_resources_atomic(GameTestHelper helper) {
        verify(helper, BufferKind.HEAT, true, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void ordinary_blocked_native_output_does_not_credit_heat_or_fluid(GameTestHelper helper) {
        verify(helper, BufferKind.HEAT, false, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void factory_blocked_native_output_does_not_credit_heat_or_fluid(GameTestHelper helper) {
        verify(helper, BufferKind.HEAT, true, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void ordinary_mana_shortage_and_blocked_mana_output_keep_native_resources_atomic(GameTestHelper helper) {
        verify(helper, BufferKind.MANA, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void factory_mana_shortage_and_blocked_mana_output_keep_native_resources_atomic(GameTestHelper helper) {
        verify(helper, BufferKind.MANA, true, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void ordinary_blocked_native_output_does_not_credit_mana_or_fluid(GameTestHelper helper) {
        verify(helper, BufferKind.MANA, false, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void factory_blocked_native_output_does_not_credit_mana_or_fluid(GameTestHelper helper) {
        verify(helper, BufferKind.MANA, true, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void ordinary_laser_shortage_and_blocked_native_output_remain_atomic(GameTestHelper helper) {
        verify(helper, BufferKind.LASER, false, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void factory_laser_shortage_and_blocked_native_output_remain_atomic(GameTestHelper helper) {
        verify(helper, BufferKind.LASER, true, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void ordinary_fractional_ember_shortage_and_blocked_native_output_remain_atomic(GameTestHelper helper) {
        verify(helper, BufferKind.EMBER, false, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void factory_fractional_ember_shortage_and_blocked_native_output_remain_atomic(GameTestHelper helper) {
        verify(helper, BufferKind.EMBER, true, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void ordinary_bound_life_essence_shortage_and_blocked_external_output_remain_atomic(GameTestHelper helper) {
        verify(helper, BufferKind.LIFE_ESSENCE, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void factory_bound_life_essence_shortage_and_blocked_external_output_remain_atomic(GameTestHelper helper) {
        verify(helper, BufferKind.LIFE_ESSENCE, true, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void ordinary_bound_life_essence_and_blocked_native_output_remain_atomic(GameTestHelper helper) {
        verify(helper, BufferKind.LIFE_ESSENCE, false, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void factory_bound_life_essence_and_blocked_native_output_remain_atomic(GameTestHelper helper) {
        verify(helper, BufferKind.LIFE_ESSENCE, true, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void ordinary_local_aura_shortage_and_blocked_native_output_remain_atomic(GameTestHelper helper) {
        verify(helper, BufferKind.AURA, false, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void factory_local_aura_shortage_and_blocked_native_output_remain_atomic(GameTestHelper helper) {
        verify(helper, BufferKind.AURA, true, false);
    }

    private enum BufferKind {

        HEAT("test_buffered_native_atomic", "heat_input_hatch", "heat_output_hatch", Mods.MEKANISM),
        MANA("test_mana_native_atomic", "spark_mana_input_hatch", "spark_mana_output_hatch", Mods.BOTANIA),
        LASER("test_laser_native_atomic", "laser_input_hatch", null, Mods.MEKANISM),
        EMBER("test_ember_native_atomic", "ember_input_hatch_tiny", null, Mods.EMBERS),
        LIFE_ESSENCE(
                "test_life_essence_native_atomic",
                "life_essence_input_hatch",
                "life_essence_output_hatch",
                Mods.NEO_VITAE),
        AURA("test_aura_native_atomic", "aura_input_hatch", null, Mods.NATURES_AURA);

        private final ResourceLocation machine;
        private final ResourceLocation recipe;
        private final ResourceLocation input;
        private final ResourceLocation output;
        private final Mods mod;

        BufferKind(String fixture, String input, String output, Mods mod) {
            machine = ResourceLocation.fromNamespaceAndPath("mmcece", fixture);
            recipe = ResourceLocation.fromNamespaceAndPath("mmcece", "mmcece/" + fixture);
            this.input = ResourceLocation.fromNamespaceAndPath("mmcece", input);
            this.output = output == null ? null : ResourceLocation.fromNamespaceAndPath("mmcece", output);
            this.mod = mod;
        }
    }

    private static void verify(GameTestHelper helper, BufferKind kind, boolean factory, boolean blockedBuffer) {
        var scenario = new Scenario(helper, kind, factory, blockedBuffer);
        helper.startSequence().thenWaitUntil(scenario::awaitProofs).thenExecute(scenario::startWithStaleBufferAndRetry)
                .thenWaitUntil(scenario::outputPending).thenExecuteAfter(8, scenario::stillBlocked)
                .thenExecute(scenario::releaseOutput).thenWaitUntil(scenario::finished).thenExecuteAfter(8, scenario::finished)
                .thenSucceed();
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final BufferKind kind;
        private final StructureService.StructureSubject owner;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity fluidInput;
        private final MachineHatchBlockEntity fluidOutput;
        private final MachineHatchBlockEntity energy;
        private final RecipeBufferComponent.Host bufferInput;
        private final RecipeBufferComponent.Host bufferOutput;
        private final Counters counters;
        private final boolean blockedBuffer;
        private final LifeEssenceAccounts lifeEssence;
        private final long outputLimit;
        private long retainedInput;
        private UUID runId;
        private CompoundTag pendingRun;

        private Scenario(GameTestHelper helper, BufferKind kind, boolean factory, boolean blockedBuffer) {
            this.helper = helper;
            this.kind = kind;
            counters = new Counters(kind.machine);
            this.blockedBuffer = blockedBuffer;
            helper.assertTrue(
                    kind.mod.isLoaded() && BuiltInRegistries.BLOCK.containsKey(kind.input) && (kind.output == null || BuiltInRegistries.BLOCK.containsKey(kind.output)),
                    "The combined fixture requires actual registered hatches for " + kind);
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
            level.setBlockAndUpdate(origin.offset(-2, 1, 1), BuiltInRegistries.BLOCK.get(kind.input).defaultBlockState());
            if (kind.output != null) {
                level.setBlockAndUpdate(origin.offset(2, 1, 1), BuiltInRegistries.BLOCK.get(kind.output).defaultBlockState());
            }
            owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
            if (owner instanceof FactoryControllerBlockEntity controller) {
                controller.bindMachine(kind.machine);
                controller.threadConfiguration().replaceThreads(
                        List.of(
                                new FactoryThreadState(
                                        THREAD,
                                        kind.machine,
                                        kind.recipe,
                                        true,
                                        0,
                                        1,
                                        0,
                                        FactoryThreadState.State.IDLE,
                                        FactoryThreadState.Reason.NONE,
                                        0,
                                        UpgradeSnapshot.identity(0))));
            } else {
                ((MachineControllerBlockEntity) owner).bindMachine(kind.machine);
            }
            input = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 0, 1));
            output = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(1, 0, 1));
            fluidInput = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(0, 1, 1));
            fluidOutput = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(0, -1, 1));
            energy = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 1, 1));
            bufferInput = (RecipeBufferComponent.Host) level.getBlockEntity(origin.offset(-2, 1, 1));
            bufferOutput = kind.output == null ? null : (RecipeBufferComponent.Host) level
                    .getBlockEntity(origin.offset(2, 1, 1));
            lifeEssence = kind == BufferKind.LIFE_ESSENCE ? new LifeEssenceAccounts(helper, bufferInput, bufferOutput) : null;
            outputLimit = bufferOutput == null ? 0 : bufferOutput.recipeBuffer().snapshot(true).amount();
            helper.assertTrue(
                    bufferOutput == null || outputLimit >= 9,
                    "The real orb or hatch limit must admit one complete external output");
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

        private void startWithStaleBufferAndRetry() {
            unchangedExternalAccounts();
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD));
            setFluid(fluidInput.resources(), new FluidStack(Fluids.WATER, 5));
            helper.assertValueEqual(
                    energy.resources().energy().receiveEnergy(12, false),
                    12,
                    "Seed exactly three paid FE ticks");
            if (kind == BufferKind.AURA) {
                // Isolate local persisted stock from world-area gathering and its transfer
                // quota.
                restoreLocalAura(7);
            } else {
                helper.assertValueEqual(
                        bufferInput.recipeBuffer().receive(7, false),
                        7L,
                        "Seed exactly one external startup demand");
            }
            if (lifeEssence != null) {
                rejectUnboundOrbAndRestore();
            }
            try (var search = search()) {
                var stale = selected(search);
                try (var lease = bufferInput.recipeBuffer().acquire()) {
                    helper
                            .assertTrue(lease.extractExact(1), "Change the actual external resource after search selected its plan");
                    lease.resolve(true);
                }
                helper.assertTrue(!start(stale), "A prepared start accepted a now-short external buffer witness");
            }
            helper.assertTrue(
                    run() == null && input.resources().inventory().getStackInSlot(0).is(Items.ECHO_SHARD) && input.resources().inventory().getStackInSlot(0).getCount() == 1 && fluidInput.resources().fluidTank().getFluidAmount() == 5 && energy.resources().energy().stored() == 12 && bufferInput.recipeBuffer().stored() == 6 && counters.started == 0 && counters.ticks == 0 && counters.finished == 0,
                    "The rejected external start partially paid native Item/Fluid/FE, installed a run or emitted events");
            unchangedExternalAccounts();
            if (kind == BufferKind.AURA) {
                restoreLocalAura(7);
            } else {
                helper.assertValueEqual(
                        bufferInput.recipeBuffer().receive(1, false),
                        1L,
                        "Replenish only the missing external startup unit");
            }
            try (var search = search()) {
                helper.assertTrue(
                        start(selected(search)),
                        "The fresh complete native+buffer startup failed through its real starter");
            }
            var paid = run();
            helper.assertTrue(
                    paid != null && paid.progress() == 0 && paid.parallelInstances() == 1 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && bufferInput.recipeBuffer().stored() == 0 && energy.resources().energy().stored() == 12 && counters.started == 1 && counters.ticks == 0 && counters.finished == 0,
                    "The retry did not install exactly one run with its full native and external startup debit");
            runId = paid.runId();
            if (kind == BufferKind.AURA) {
                // A full post-start refill cannot gather more world aura. Any replayed
                // startup debit now leaves an observable hole in this retained stock.
                retainedInput = bufferInput.recipeBuffer().capacity();
                restoreLocalAura(retainedInput);
            }
            if (blockedBuffer) {
                try (var lease = bufferOutput.recipeBuffer().acquire()) {
                    helper.assertTrue(
                            lease.insertExact(outputLimit),
                            "Block the actual orb-limited buffered output only after admission");
                    lease.resolve(true);
                }
            } else {
                for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                    output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
                }
            }
        }

        private void restoreLocalAura(long amount) {
            var registries = helper.getLevel().registryAccess();
            var saved = bufferInput.recipeBuffer().owner().saveWithoutMetadata(registries);
            saved.putLong("natural_aura", amount);
            bufferInput.recipeBuffer().owner().loadWithComponents(saved, registries);
            helper.assertValueEqual(
                    bufferInput.recipeBuffer().stored(),
                    amount,
                    "Restore exactly the fixture's local persisted Aura balance");
        }

        private void rejectUnboundOrbAndRestore() {
            var registries = helper.getLevel().registryAccess();
            var bound = bufferInput.recipeBuffer().owner().saveWithoutMetadata(registries);
            var unbound = bound.copy();
            var orb = ItemStack.parseOptional(registries, unbound.getCompound("blood_orb"));
            orb.remove(NVDataComponents.BINDING.get());
            unbound.put("blood_orb", orb.save(registries));
            try (var search = search()) {
                var oldPlan = selected(search);
                bufferInput.recipeBuffer().owner().loadWithComponents(unbound, registries);
                helper.assertTrue(
                        bufferInput.recipeBuffer().stored() == 7 && bufferInput.recipeBuffer().available() == 0 && !start(oldPlan),
                        "An actual lost orb binding must retain stored essence while rejecting the old prepared start");
            }
            // The next search captures current resource availability after restoration.
            // Factory starts can also recapture a declaration, so no permanent ban is
            // implied.
            bufferInput.recipeBuffer().owner().loadWithComponents(bound, registries);
            helper.assertTrue(
                    run() == null && input.resources().inventory().getStackInSlot(0).is(Items.ECHO_SHARD) && input.resources().inventory().getStackInSlot(0).getCount() == 1 && fluidInput.resources().fluidTank().getFluidAmount() == 5 && energy.resources().energy().stored() == 12 && bufferInput.recipeBuffer().stored() == 7 && bufferInput.recipeBuffer().available() == 7 && counters.started == 0 && counters.ticks == 0 && counters.finished == 0,
                    "The rejected unbound start and restoration must leave every startup resource and event unchanged");
            unchangedExternalAccounts();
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
                            plan.recipe().id().equals(kind.recipe.toString()),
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
                    pending != null && pending.save().equals(pendingRun) && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 0 && bufferInput.recipeBuffer().stored() == retainedInput && fluidOutput.resources().fluidTank().getFluidAmount() == 0 && (bufferOutput == null || bufferOutput.recipeBuffer().stored() == (blockedBuffer ? outputLimit : 0)) && count(output, Items.DIAMOND) == 0 && count(output, Items.STONE) == (blockedBuffer ? 0 : 64 * output.resources().inventory().getSlots()) && counters.started == 1 && counters.ticks == 3 && counters.finished == 0,
                    "A blocked completion changed its paid run, repeated fees or partially credited another output resource");
            unchangedExternalAccounts();
        }

        private void releaseOutput() {
            if (blockedBuffer) {
                try (var lease = bufferOutput.recipeBuffer().acquire()) {
                    helper.assertTrue(lease.extractExternalExact(outputLimit), "Free the actual external output buffer");
                    lease.resolve(true);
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
                    run() == null && count(output, Items.DIAMOND) == 1 && count(output, Items.STONE) == 0 && FluidStack.matches(fluidOutput.resources().fluidTank().getFluid(), new FluidStack(Fluids.LAVA, 3)) && (bufferOutput == null || bufferOutput.recipeBuffer().stored() == 9) && bufferInput.recipeBuffer().stored() == retainedInput && energy.resources().energy().stored() == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && counters.started == 1 && counters.ticks == 3 && counters.finished == 1,
                    "The complete output set, run release and lifecycle did not commit exactly once after space recovered");
            unchangedExternalAccounts();
        }

        private void unchangedExternalAccounts() {
            if (lifeEssence != null) {
                lifeEssence.unchanged(helper);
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

        private void awaitProofs() {
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
            helper.assertTrue(
                    ready() && MachineRecipeService.catalogFor(owner)
                            .filter(catalog -> catalog.definition(kind.recipe.toString()) != null).isPresent(),
                    "Wait across actual ticks for the structure and published recipe proof for " + kind);
        }

        private boolean ready() {
            return owner instanceof FactoryControllerBlockEntity factory ? factory
                    .canCommitStructure() : ((MachineControllerBlockEntity) owner).canCommitProduction();
        }
    }

    private static final class LifeEssenceAccounts {

        private final Anima input;
        private final Anima output;
        private final int outputCapacity;

        private LifeEssenceAccounts(GameTestHelper helper, RecipeBufferComponent.Host inputHatch, RecipeBufferComponent.Host outputHatch) {
            var inputOrb = boundOrb(helper);
            var outputOrb = boundOrb(helper);
            var inputItem = (BloodOrbItem) inputOrb.getItem();
            var outputItem = (BloodOrbItem) outputOrb.getItem();
            input = AnimaHelper.getAnima(inputItem.getBinding(inputOrb));
            output = AnimaHelper.getAnima(outputItem.getBinding(outputOrb));
            helper.assertTrue(
                    input != null && output != null && input != output && input.getCurrentEV() == 0 && output.getCurrentEV() == 0,
                    "Use two independent real NeoVitae SavedData networks, initially empty");
            outputCapacity = outputItem.getAnimaCapacity(outputOrb);
            helper.assertTrue(
                    outputCapacity >= 9 && output.add(AnimaTicket.create(outputCapacity), outputCapacity) == outputCapacity,
                    "Fill only the separate output network so normal hatch ticks cannot export test output");
            installOrb(helper, inputHatch, inputOrb);
            installOrb(helper, outputHatch, outputOrb);
            helper.assertValueEqual(
                    inputHatch.recipeBuffer().snapshot(true).amount(),
                    (long) inputItem.getAnimaCapacity(inputOrb) / 10,
                    "The input buffer must use the actual bound orb capacity divided by ten");
            helper.assertValueEqual(
                    outputHatch.recipeBuffer().snapshot(true).amount(),
                    (long) outputCapacity,
                    "The output buffer must use the actual bound orb capacity");
            unchanged(helper);
        }

        private static ItemStack boundOrb(GameTestHelper helper) {
            var orb = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse("neovitae:blood_orb_weak")));
            helper.assertTrue(orb.getItem() instanceof BloodOrbItem, "Use an actual registered weak blood orb");
            orb.set(NVDataComponents.BINDING.get(), new Binding(UUID.randomUUID(), "MMCE acceptance"));
            return orb;
        }

        private static void installOrb(GameTestHelper helper, RecipeBufferComponent.Host hatch, ItemStack orb) {
            var saved = hatch.recipeBuffer().owner().saveWithoutMetadata(helper.getLevel().registryAccess());
            saved.put("blood_orb", orb.save(helper.getLevel().registryAccess()));
            hatch.recipeBuffer().owner().loadWithComponents(saved, helper.getLevel().registryAccess());
        }

        private void unchanged(GameTestHelper helper) {
            helper.assertTrue(
                    input.getCurrentEV() == 0 && output.getCurrentEV() == outputCapacity,
                    "Recipe buffer transactions must not invent, double-pay or leak into the two real external networks");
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
