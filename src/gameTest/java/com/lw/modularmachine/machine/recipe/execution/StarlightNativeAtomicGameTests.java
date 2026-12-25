package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightComponent;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightInputHatch;
import com.lw.modularmachine.blockentity.astralsorcery.StarlightOutputHatch;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.integration.astral.StarlightOutputTestAccess;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import hellfirepvp.astralsorcery.common.starlight.transmission.StarlightTransmissionPacket;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Real Astral transmission packets, local hatches and native resources share
 * ordinary/factory production commits.
 */
@GameTestHolder("mmcece_starlight_native_atomic")
@PrefixGameTestTemplate(false)
public final class StarlightNativeAtomicGameTests {

    private static final String BATCH = "starlight_native_atomic";
    private static final String THREAD = "starlight_native";
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:starlight_native_atomic");
    private static final Map<BlockPos, Scenario> SCENARIOS = new HashMap<>();

    private StarlightNativeAtomicGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void cleanFixtures(ServerLevel level) {
        RecipeLifecycleEvents.remove(OBSERVER);
        for (var scenario : SCENARIOS.values()) {
            scenario.cleanup();
        }
        SCENARIOS.clear();
    }

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_starlight_native_atomic");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_starlight_native_atomic");

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_blocked_starlight_output(GameTestHelper helper) {
        verify(helper, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_blocked_native_output(GameTestHelper helper) {
        verify(helper, false, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_blocked_starlight_output(GameTestHelper helper) {
        verify(helper, true, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_blocked_native_output(GameTestHelper helper) {
        verify(helper, true, false);
    }

    private static void verify(GameTestHelper helper, boolean factory, boolean blockedPool) {
        var scenario = new Scenario(helper, factory, blockedPool);
        helper.startSequence().thenWaitUntil(scenario::ready).thenExecute(scenario::rejectStaleAndStart)
                .thenWaitUntil(scenario::pending).thenExecuteAfter(8, scenario::blocked).thenExecute(scenario::release)
                .thenWaitUntil(scenario::finished).thenExecuteAfter(8, scenario::finished).thenSucceed();
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final boolean blockedPool;
        private final BlockPos origin;
        private final List<BlockPos> placed = new ArrayList<>();
        private final StructureService.StructureSubject owner;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity fluidInput;
        private final MachineHatchBlockEntity fluidOutput;
        private final MachineHatchBlockEntity energy;
        private final RealPool poolInput;
        private final RealPool poolOutput;
        private int starts;
        private int ticks;
        private int finishes;
        private UUID runId;
        private CompoundTag pendingRun;

        private Scenario(GameTestHelper helper, boolean factory, boolean blockedPool) {
            this.helper = helper;
            this.blockedPool = blockedPool;
            helper.assertTrue(Mods.ASTRAL_SORCERY.isLoaded(), "This fixture requires the actual upstream Starlight mod");
            int index = (factory ? 2 : 0) + (blockedPool ? 1 : 0);
            origin = new BlockPos(18008 + index * 128, 80, 18008);
            var level = helper.getLevel();
            var in = origin.offset(-2, 1, 1);
            var out = origin.offset(18, 1, 1);
            level.setChunkForced(in.getX() >> 4, in.getZ() >> 4, true);
            level.setChunkForced(out.getX() >> 4, out.getZ() >> 4, true);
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
            place(in, "starlight_input_hatch");
            place(out, "starlight_output_hatch");
            poolInput = new RealPool((StarlightInputHatch) level.getBlockEntity(in));
            poolOutput = new RealPool((StarlightOutputHatch) level.getBlockEntity(out));
            level.setBlockAndUpdate(in.above(), Blocks.STONE.defaultBlockState());
            placed.add(in.above());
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
                                default -> throw new IllegalStateException("Unexpected subscribed lifecycle event");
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
                    "Wait across actual ticks for the real structure and published Starlight recipe");
        }

        private void rejectStaleAndStart() {
            poolInput.set(7_000);
            poolOutput.set(0);
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD));
            setFluid(fluidInput.resources(), new FluidStack(Fluids.WATER, 5));
            helper.assertValueEqual(
                    energy.resources().energy().receiveEnergy(12, false),
                    12,
                    "Seed exactly three paid FE ticks");
            try (var search = search()) {
                var stale = selected(search);
                poolInput.set(6_000);
                helper.assertTrue(!start(stale), "The starter accepted a Starlight balance changed after its real search");
            }
            helper.assertTrue(
                    run() == null && input.resources().inventory().getStackInSlot(0).is(Items.ECHO_SHARD) && input.resources().inventory().getStackInSlot(0).getCount() == 1 && fluidInput.resources().fluidTank().getFluidAmount() == 5 && energy.resources().energy().stored() == 12 && starts == 0 && ticks == 0 && finishes == 0,
                    "Stale world stock must reject without native payment, run installation or lifecycle events");
            poolInput.assertAmount(helper, 6_000);
            poolOutput.assertAmount(helper, 0);
            poolInput.set(poolInput.amount() + 1_000);
            try (var search = search()) {
                helper.assertTrue(
                        start(selected(search)),
                        "A fresh actual Starlight/native search must start through the production starter");
            }
            var run = run();
            helper.assertTrue(
                    run != null && run.progress() == 0 && starts == 1 && ticks == 0 && finishes == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 12,
                    "Startup must install one paid run and pay Item/Fluid/world input exactly once");
            runId = run.runId();
            poolInput.assertAmount(helper, 0);
            poolOutput.assertAmount(helper, 0);
            if (blockedPool) {
                poolOutput.set(2_000_000);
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
            for (int visit = 0; visit < 128; visit++) {
                var result = search.advance(65_536);
                helper.assertTrue(
                        result.status() != RecipePlanner.Status.NO_MATCH,
                        "Complete native and actual upstream world stock must match");
                if (result.plan().isPresent()) {
                    var plan = result.plan().orElseThrow();
                    helper.assertTrue(
                            plan.recipe().id().equals(RECIPE.toString()),
                            "Select this exact published Starlight declaration");
                    return plan;
                }
            }
            throw new IllegalStateException("World-pool search did not finish its supplied work budget");
        }

        private boolean start(RecipeStartPlan plan) {
            if (owner instanceof FactoryControllerBlockEntity factory) {
                var result = FactoryRecipeStarter.start(factory, THREAD, plan, 65_536);
                helper.assertTrue(
                        result != FactoryRecipeStarter.Result.BUSY && result != FactoryRecipeStarter.Result.CHECK_PENDING,
                        "The supplied start slice must reach a definitive result: " + result);
                return result == FactoryRecipeStarter.Result.STARTED;
            }
            var result = AtomicRecipeStarter.start(plan, 65_536);
            helper.assertTrue(
                    result != AtomicRecipeStarter.Result.BUSY,
                    "The supplied start slice cannot count pending as rejection");
            return result.committed();
        }

        private void pending() {
            var run = run();
            helper.assertTrue(
                    run != null && run.runId().equals(runId) && run.pendingOutput() && run.progress() == 3,
                    "Normal world tickers must advance this paid run to its full-output boundary");
            pendingRun = run.save();
            blocked();
        }

        private void blocked() {
            helper.assertTrue(
                    run() != null && run().save().equals(pendingRun) && starts == 1 && ticks == 3 && finishes == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 0 && fluidOutput.resources().fluidTank().getFluidAmount() == 0,
                    "Blocked native/world output must retain the full run without extra fees, partial Fluid or FINISHED");
            poolInput.assertAmount(helper, 0);
            poolOutput.assertAmount(helper, blockedPool ? 2_000_000 : 0);
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                var stack = output.resources().inventory().getStackInSlot(slot);
                helper.assertTrue(
                        blockedPool ? stack.isEmpty() : stack.is(Items.STONE) && stack.getCount() == 64,
                        "A blocked output transaction changed the actual native inventory");
            }
        }

        private void release() {
            if (blockedPool) {
                var packet = StarlightOutputTestAccess.emit((StarlightOutputHatch) poolOutput.hatch);
                helper.assertTrue(
                        packet.constellation() == null && packet.amount() == 10F,
                        "Free exactly10000 milliunits through the actual once-per-tick emission API");
                poolOutput.assertAmount(helper, 1_990_000);
            } else {
                for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                    output.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
                }
            }
        }

        private void finished() {
            helper.assertTrue(
                    run() == null && starts == 1 && ticks == 3 && finishes == 1 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 0 && FluidStack.matches(fluidOutput.resources().fluidTank().getFluid(), new FluidStack(Fluids.LAVA, 3)) && output.resources().inventory().getStackInSlot(0).is(Items.DIAMOND) && output.resources().inventory().getStackInSlot(0).getCount() == 1,
                    "World/native outputs, paid run release and events must commit the entire output set once");
            poolInput.assertAmount(helper, 0);
            poolOutput.assertAmount(helper, blockedPool ? 1_999_000 : 9_000);
            for (int slot = 1; slot < output.resources().inventory().getSlots(); slot++) {
                helper.assertTrue(
                        output.resources().inventory().getStackInSlot(slot).isEmpty(),
                        "No second slot may receive replayed output");
            }
        }

        private FrozenRecipeRun run() {
            return owner instanceof FactoryControllerBlockEntity factory ? factory.run(THREAD)
                    .orElse(null) : ((MachineControllerBlockEntity) owner).runningRecipe().orElse(null);
        }

        private MachineHatchBlockEntity hatch(BlockPos position, String id) {
            helper.getLevel().setBlockAndUpdate(position, MachineRegistries.HATCHES.get(id).get().defaultBlockState());
            placed.add(position);
            return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(position);
        }

        private void place(BlockPos position, String id) {
            helper.getLevel().setBlockAndUpdate(
                    position,
                    BuiltInRegistries.BLOCK.get(ResourceLocation.fromNamespaceAndPath("mmcece", id)).defaultBlockState());
            placed.add(position);
        }

        private void cleanup() {
            var level = helper.getLevel();
            for (var position : placed) {
                if (level.getBlockEntity(position) instanceof MachineHatchBlockEntity hatch) {
                    for (int slot = 0; slot < hatch.resources().inventory().getSlots(); slot++) {
                        hatch.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
                    }
                }
                level.removeBlock(position, false);
            }
            var in = origin.offset(-2, 1, 1);
            var out = origin.offset(18, 1, 1);
            level.setChunkForced(in.getX() >> 4, in.getZ() >> 4, false);
            level.setChunkForced(out.getX() >> 4, out.getZ() >> 4, false);
        }
    }

    private static final class RealPool {

        private final StarlightComponent.Host hatch;

        private RealPool(StarlightComponent.Host hatch) {
            this.hatch = hatch;
        }

        private long amount() {
            return hatch instanceof StarlightInputHatch ? hatch.keyedHatch().available(StarlightComponent.UNATTUNED) : hatch
                    .keyedHatch().storedStarlight();
        }

        private void set(long desired) {
            long difference = desired - amount();
            if (difference == 0) {
                return;
            }
            if (hatch instanceof StarlightInputHatch input && difference > 0) {
                input.receiveStarlight(
                        (ServerLevel) hatch.keyedHatch().owner().getLevel(),
                        new StarlightTransmissionPacket(null, difference / 1_000F));
            } else {
                hatch.keyedHatch().acquire(StarlightComponent.UNATTUNED, difference).resolve(true);
            }
            if (amount() != desired) {
                throw new IllegalStateException("Actual starlight packet/payment did not preserve exact milliunits");
            }
        }

        private void assertAmount(GameTestHelper helper, long expected) {
            helper.assertTrue(
                    hatch.keyedHatch().owner().getLevel().getBlockEntity(hatch.keyedHatch().owner().getBlockPos()) == hatch && amount() == expected && hatch.keyedHatch().storedStarlight() == expected,
                    "Actual Starlight hatch identity and unattenuated milliunits must remain exact: expected=" + expected + ", actual=" + amount() + ", total=" + hatch
                            .keyedHatch().storedStarlight());
        }
    }
}
