package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.blockentity.pneumaticcraft.CompressedAirHatchBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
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

import me.desht.pneumaticcraft.api.PNCCapabilities;
import me.desht.pneumaticcraft.common.upgrades.ModUpgrades;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Actual pressure/volume and native resources through both real controller
 * execution chains.
 */
@GameTestHolder("mmcece_pneumatic_native_atomic")
@PrefixGameTestTemplate(false)
public final class PneumaticNativeAtomicGameTests {

    private static final String BATCH = "pneumatic_native_atomic";
    private static final String THREAD = "pneumatic_native";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_pneumatic_native_atomic");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_pneumatic_native_atomic");
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:pneumatic_native_atomic");
    private static final int INITIAL_AIR = 32_000;
    private static final int INPUT_AIR = 4_000;
    private static final int OUTPUT_AIR = 9_000;
    private static final Map<BlockPos, Counters> COUNTERS = new HashMap<>();

    private PneumaticNativeAtomicGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void removeObserver(ServerLevel level) {
        RecipeLifecycleEvents.remove(OBSERVER);
        COUNTERS.clear();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void ordinary_volume_change_and_blocked_air_output_keep_native_resources_atomic(GameTestHelper helper) {
        verify(helper, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void factory_volume_change_and_blocked_air_output_keep_native_resources_atomic(GameTestHelper helper) {
        verify(helper, true, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void ordinary_blocked_native_output_does_not_credit_air_or_fluid(GameTestHelper helper) {
        verify(helper, false, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void factory_blocked_native_output_does_not_credit_air_or_fluid(GameTestHelper helper) {
        verify(helper, true, false);
    }

    private static void verify(GameTestHelper helper, boolean factory, boolean blockedAir) {
        var scenario = new Scenario(helper, factory, blockedAir);
        helper.startSequence().thenExecuteAfter(2, scenario::startWithChangedVolumeAndRetry)
                .thenWaitUntil(scenario::outputPending).thenExecuteAfter(8, scenario::stillBlocked)
                .thenExecute(scenario::releaseOutput).thenWaitUntil(scenario::finished).thenExecuteAfter(8, scenario::finished)
                .thenSucceed();
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final StructureService.StructureSubject owner;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity fluidInput;
        private final MachineHatchBlockEntity fluidOutput;
        private final MachineHatchBlockEntity energy;
        private final CompressedAirHatchBlockEntity airInput;
        private final CompressedAirHatchBlockEntity airOutput;
        private final Counters counters = new Counters();
        private final boolean blockedAir;
        private int initialVolume;
        private int blockedOutputAir;
        private UUID runId;
        private CompoundTag pendingRun;

        private Scenario(GameTestHelper helper, boolean factory, boolean blockedAir) {
            this.helper = helper;
            this.blockedAir = blockedAir;
            helper.assertTrue(
                    Mods.PNEUMATIC_CRAFT.isLoaded(),
                    "This combined fixture requires actual PneumaticCraft pressure handlers");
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
            level
                    .setBlockAndUpdate(origin.offset(-2, 1, 1), MachineRegistries.COMPRESSED_AIR_INPUT.get().defaultBlockState());
            level
                    .setBlockAndUpdate(origin.offset(2, 1, 1), MachineRegistries.COMPRESSED_AIR_OUTPUT.get().defaultBlockState());
            owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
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
            input = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 0, 1));
            output = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(1, 0, 1));
            fluidInput = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(0, 1, 1));
            fluidOutput = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(0, -1, 1));
            energy = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 1, 1));
            airInput = (CompressedAirHatchBlockEntity) level.getBlockEntity(origin.offset(-2, 1, 1));
            airOutput = (CompressedAirHatchBlockEntity) level.getBlockEntity(origin.offset(2, 1, 1));
            COUNTERS.put(origin, counters);
            RecipeLifecycleEvents.register(
                    OBSERVER,
                    EnumSet.of(
                            RecipeLifecycleEvents.Type.STARTED,
                            RecipeLifecycleEvents.Type.TICK,
                            RecipeLifecycleEvents.Type.FINISHED),
                    context -> {
                        var count = COUNTERS.get(context.controllerPosition());
                        if (count == null || !context.machine().equals(MACHINE)) {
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

        private void startWithChangedVolumeAndRetry() {
            settle();
            tick();
            settle();
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD));
            setFluid(fluidInput.resources(), new FluidStack(Fluids.WATER, 5));
            helper.assertValueEqual(
                    energy.resources().energy().receiveEnergy(12, false),
                    12,
                    "Seed exactly three native FE ticks");
            changeAir(airInput, INITIAL_AIR);
            initialVolume = airInput.volume();
            helper.assertTrue(
                    initialVolume == 16_000 && airInput.air() == INITIAL_AIR,
                    "The native input must begin at exactly the two-bar startup threshold");
            try (var search = search()) {
                var stale = selected(search);
                volumeUpgrade(true);
                helper.assertTrue(
                        airInput.air() == INITIAL_AIR && airInput.volume() > initialVolume && airInput.air() < 2L * airInput.volume(),
                        "The actual volume upgrade must preserve air while lowering pressure below the required two bar");
                helper.assertTrue(!start(stale), "A selected start accepted an obsolete actual pressure-volume witness");
            }
            helper.assertTrue(
                    run() == null && input.resources().inventory().getStackInSlot(0).is(Items.ECHO_SHARD) && input.resources().inventory().getStackInSlot(0).getCount() == 1 && fluidInput.resources().fluidTank().getFluidAmount() == 5 && energy.resources().energy().stored() == 12 && airInput.air() == INITIAL_AIR && airOutput.air() == 0 && counters.started == 0 && counters.ticks == 0 && counters.finished == 0,
                    "The rejected pressure-volume start partially paid native resources or air, installed a run or notified listeners");
            volumeUpgrade(false);
            helper.assertTrue(
                    airInput.volume() == initialVolume && airInput.air() == INITIAL_AIR,
                    "Removing only the real volume upgrade must recover pressure without restoring or adding air");
            try (var search = search()) {
                helper.assertTrue(
                        start(selected(search)),
                        "The complete native+pressure recipe failed through its actual starter");
            }
            var paid = run();
            helper.assertTrue(
                    paid != null && paid.progress() == 0 && paid.parallelInstances() == 1 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && airInput.air() == INITIAL_AIR - INPUT_AIR && energy.resources().energy().stored() == 12 && counters.started == 1 && counters.ticks == 0 && counters.finished == 0,
                    "The retry did not atomically install exactly one paid run and debit its native/air startup inputs");
            runId = paid.runId();
            if (blockedAir) {
                changeAir(airOutput, airOutput.outputSpace());
                blockedOutputAir = airOutput.air();
                helper.assertTrue(
                        blockedOutputAir > OUTPUT_AIR && airOutput.outputSpace() == 0,
                        "Fill the actual output exactly to its safe capacity after initial output admission");
            } else {
                for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                    output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
                }
            }
        }

        private void volumeUpgrade(boolean installed) {
            var registries = helper.getLevel().registryAccess();
            var data = airInput.saveWithoutMetadata(registries);
            var upgrades = new CompoundTag();
            if (installed) {
                upgrades.put("0", ModUpgrades.VOLUME.get().getItemStack().save(registries));
            }
            data.put("pressure_upgrades", upgrades);
            airInput.loadWithComponents(data, registries);
        }

        private void changeAir(CompressedAirHatchBlockEntity hatch, int delta) {
            var handler = helper.getLevel()
                    .getCapability(PNCCapabilities.AIR_HANDLER_MACHINE, hatch.getBlockPos(), Direction.NORTH);
            helper.assertTrue(handler != null, "The real native pressure capability must be present");
            int before = hatch.air();
            handler.addAir(delta);
            helper.assertValueEqual(
                    hatch.air(),
                    Math.addExact(before, delta),
                    "The actual handler must accept the exact fixture air change");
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
                        "The published combined pressure source did not match complete stock");
                if (result.plan().isPresent()) {
                    var plan = result.plan().orElseThrow();
                    helper.assertTrue(
                            plan.recipe().id().equals(RECIPE.toString()),
                            "The combined fixture selected another source recipe");
                    return plan;
                }
            }
            throw new IllegalStateException("The stable combined pressure recipe did not finish its actual search");
        }

        private boolean start(RecipeStartPlan plan) {
            if (owner instanceof FactoryControllerBlockEntity factory) {
                var result = FactoryRecipeStarter.start(factory, THREAD, plan, 65_536);
                helper.assertTrue(
                        result != FactoryRecipeStarter.Result.BUSY && result != FactoryRecipeStarter.Result.CHECK_PENDING,
                        "The combined pressure startup must finish its supplied work rather than look rejected while pending: " + result);
                return result == FactoryRecipeStarter.Result.STARTED;
            }
            var result = AtomicRecipeStarter.start(plan, 65_536);
            helper.assertTrue(
                    result != AtomicRecipeStarter.Result.BUSY,
                    "The combined pressure startup must finish its supplied work rather than look rejected while pending");
            return result.committed();
        }

        private void outputPending() {
            tick();
            var pending = run();
            helper.assertTrue(
                    pending != null && pending.runId().equals(runId) && pending.pendingOutput() && pending.progress() == 3,
                    "The actual paid pressure run has not reached the blocked complete-output boundary");
            pendingRun = pending.save();
            stillBlocked();
        }

        private void stillBlocked() {
            var pending = run();
            helper.assertTrue(
                    pending != null && pending.save().equals(pendingRun) && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 0 && airInput.air() == INITIAL_AIR - INPUT_AIR && airInput.volume() == initialVolume && fluidOutput.resources().fluidTank().getFluidAmount() == 0 && airOutput.air() == (blockedAir ? blockedOutputAir : 0) && count(output, Items.DIAMOND) == 0 && count(output, Items.STONE) == (blockedAir ? 0 : 64 * output.resources().inventory().getSlots()) && counters.started == 1 && counters.ticks == 3 && counters.finished == 0,
                    "Blocked completion changed its paid run, repeated native/air fees or partially credited another output");
        }

        private void releaseOutput() {
            if (blockedAir) {
                changeAir(airOutput, -blockedOutputAir);
            } else {
                for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                    output.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
                }
            }
        }

        private void finished() {
            tick();
            helper.assertTrue(
                    run() == null && count(output, Items.DIAMOND) == 1 && count(output, Items.STONE) == 0 && FluidStack.matches(fluidOutput.resources().fluidTank().getFluid(), new FluidStack(Fluids.LAVA, 3)) && airOutput.air() == OUTPUT_AIR && airInput.air() == INITIAL_AIR - INPUT_AIR && airInput.volume() == initialVolume && energy.resources().energy().stored() == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && counters.started == 1 && counters.ticks == 3 && counters.finished == 1,
                    "The real complete output set, paid run release and lifecycle did not commit exactly once after space recovered");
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

        private void settle() {
            for (int visit = 0; visit < 400 && !ready(); visit++) {
                StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
            }
            helper.assertTrue(
                    ready() && MachineRecipeService.catalogFor(owner).orElseThrow().definition(RECIPE.toString()) != null,
                    "The combined fixture did not obtain its actual structure and published recipe proof");
        }

        private boolean ready() {
            return owner instanceof FactoryControllerBlockEntity factory ? factory
                    .canCommitStructure() : ((MachineControllerBlockEntity) owner).canCommitProduction();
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

        private int started;
        private int ticks;
        private int finished;
    }
}
