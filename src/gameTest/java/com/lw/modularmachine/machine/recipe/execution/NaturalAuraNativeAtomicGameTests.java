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
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import de.ellpeck.naturesaura.api.NaturesAuraAPI;
import de.ellpeck.naturesaura.api.aura.chunk.IAuraChunk;
import de.ellpeck.naturesaura.chunk.AuraChunk;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Real upstream chunk attachments and native resources share ordinary/factory
 * production commits.
 */
@GameTestHolder("mmcece_natural_aura_native_atomic")
@PrefixGameTestTemplate(false)
public final class NaturalAuraNativeAtomicGameTests {

    private static final String BATCH = "natural_aura_native_atomic";
    private static final String THREAD = "natural_aura_native";
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:natural_aura_native_atomic");
    private static final Map<BlockPos, Scenario> SCENARIOS = new HashMap<>();

    private NaturalAuraNativeAtomicGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void cleanFixtures(ServerLevel level) {
        RecipeLifecycleEvents.remove(OBSERVER);
        for (var scenario : SCENARIOS.values()) {
            scenario.cleanup();
        }
        SCENARIOS.clear();
    }

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_natural_aura_native_atomic");
    private static final ResourceLocation RECIPE = ResourceLocation
            .parse("mmcece:mmcece/test_natural_aura_native_atomic");

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_blocked_world_aura_output(GameTestHelper helper) {
        verify(helper, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void ordinary_blocked_native_output(GameTestHelper helper) {
        verify(helper, false, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 400)
    public static void factory_blocked_world_aura_output(GameTestHelper helper) {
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
        private final RealPool poolOutput;
        private int starts;
        private int ticks;
        private int finishes;
        private UUID runId;
        private CompoundTag pendingRun;

        private Scenario(GameTestHelper helper, boolean factory, boolean blockedPool) {
            this.helper = helper;
            this.blockedPool = blockedPool;
            helper.assertTrue(Mods.NATURES_AURA.isLoaded(), "This fixture requires the actual upstream world-pool mod");
            int index = (factory ? 2 : 0) + (blockedPool ? 1 : 0);
            origin = new BlockPos(16008 + index * 128, 80, 16008);
            var level = helper.getLevel();
            var in = origin.offset(-2, 1, 1);
            var out = origin.offset(18, 1, 1);
            level.setChunkForced(in.getX() >> 4, in.getZ() >> 4, true);
            level.setChunkForced(out.getX() >> 4, out.getZ() >> 4, true);
            poolOutput = new RealPool(level.getChunkAt(out), out);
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
            place(out, "aura_output_hatch");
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
                    "Wait across actual ticks for the real structure and published world-pool recipe");
        }

        private void rejectStaleAndStart() {
            poolOutput.set(0);
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD));
            setFluid(fluidInput.resources(), new FluidStack(Fluids.WATER, 5));
            helper.assertValueEqual(
                    energy.resources().energy().receiveEnergy(12, false),
                    12,
                    "Seed exactly three paid FE ticks");
            try (var search = search()) {
                var stale = selected(search);
                poolOutput.set(200_000);
                helper.assertTrue(
                        !start(stale),
                        "The starter accepted world aura output filled beyond its limit after the real search");
            }
            helper.assertTrue(
                    run() == null && input.resources().inventory().getStackInSlot(0).is(Items.ECHO_SHARD) && input.resources().inventory().getStackInSlot(0).getCount() == 1 && fluidInput.resources().fluidTank().getFluidAmount() == 5 && energy.resources().energy().stored() == 12 && starts == 0 && ticks == 0 && finishes == 0,
                    "Stale world output capacity must reject without native payment, run installation or lifecycle events");
            poolOutput.assertAmount(helper, 200_000);
            poolOutput.set(0);
            try (var search = search()) {
                helper.assertTrue(
                        start(selected(search)),
                        "A fresh actual world-pool/native search must start through the production starter");
            }
            var run = run();
            helper.assertTrue(
                    run != null && run.progress() == 0 && starts == 1 && ticks == 0 && finishes == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 12,
                    "Startup must install one paid run and pay Item/Fluid exactly once");
            runId = run.runId();
            poolOutput.assertAmount(helper, 0);
            if (blockedPool) {
                poolOutput.set(200_000);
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
                            "Select this exact published world-pool declaration");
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
            poolOutput.assertAmount(helper, blockedPool ? 200_000 : 0);
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                var stack = output.resources().inventory().getStackInSlot(slot);
                helper.assertTrue(
                        blockedPool ? stack.isEmpty() : stack.is(Items.STONE) && stack.getCount() == 64,
                        "A blocked output transaction changed the actual native inventory");
            }
        }

        private void release() {
            if (blockedPool) {
                poolOutput.set(0);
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
            poolOutput.assertAmount(helper, 9_000);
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
            level.setChunkForced(origin.getX() >> 4, origin.getZ() >> 4, false);
            poolOutput.restore(level);
        }
    }

    private static final class RealPool {

        private final LevelChunk chunk;
        private final BlockPos hatch;
        private final IAuraChunk previous;
        private final IAuraChunk aura;
        private final int baseline;

        private RealPool(LevelChunk chunk, BlockPos hatch) {
            this.chunk = chunk;
            this.hatch = hatch;
            previous = chunk.getExistingData(NaturesAuraAPI.AURA_CHUNK_ATTACHMENT).orElse(null);
            aura = new AuraChunk(chunk);
            chunk.setData(NaturesAuraAPI.AURA_CHUNK_ATTACHMENT, aura);
            if (aura.storeAura(hatch.above(3), 37, false, false) != 37) {
                throw new IllegalStateException("Seed an actual unrelated aura drain spot");
            }
            baseline = IAuraChunk.getAuraInArea(chunk.getLevel(), hatch, 1);
        }

        private void set(int desired) {
            int difference = desired - aura.getDrainSpot(hatch);
            int changed = difference >= 0 ? aura.storeAura(hatch, difference, false, false) : aura
                    .drainAura(hatch, -difference, false, false);
            if (changed != Math.abs(difference)) {
                throw new IllegalStateException("The actual Nature's Aura spot rejected the fixture write");
            }
        }

        private void assertAmount(GameTestHelper helper, int expected) {
            helper.assertTrue(
                    chunk.getExistingData(NaturesAuraAPI.AURA_CHUNK_ATTACHMENT).orElse(null) == aura && aura.getType() == NaturesAuraAPI.TYPE_OVERWORLD && aura.getDrainSpot(hatch) == expected && aura.getDrainSpot(hatch.above(3)) == 37 && IAuraChunk.getAuraInArea(chunk.getLevel(), hatch, 1) == baseline + expected,
                    "Actual Nature's Aura spot/area/identity must agree: expected=" + expected + ", spot=" + aura
                            .getDrainSpot(hatch) + ", area=" +
                            IAuraChunk.getAuraInArea(
                                    chunk.getLevel(),
                                    hatch,
                                    1) +
                            ", baseline=" + baseline + ", sentinel=" + aura.getDrainSpot(hatch.above(3)));
        }

        private void restore(ServerLevel level) {
            if (previous == null) {
                chunk.removeData(NaturesAuraAPI.AURA_CHUNK_ATTACHMENT);
            } else {
                chunk.setData(NaturesAuraAPI.AURA_CHUNK_ATTACHMENT, previous);
            }
            chunk.setUnsaved(true);
            level.setChunkForced(chunk.getPos().x, chunk.getPos().z, false);
        }
    }
}
