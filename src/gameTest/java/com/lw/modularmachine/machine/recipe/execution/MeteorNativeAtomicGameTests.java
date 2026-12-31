package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.blockentity.neovitae.MeteorHatchBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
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
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.breakinblocks.neovitae.common.entity.projectile.EntityMeteor;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Native resource completion and an actual deferred NeoVitae meteor share one
 * committed output set.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_meteor_native_atomic")
@PrefixGameTestTemplate(false)
public final class MeteorNativeAtomicGameTests {

    private static final String BATCH = "meteor_native_atomic";
    private static final String THREAD = "meteor_native";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_meteor_native_atomic");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_meteor_native_atomic");
    private static final ResourceLocation CATALYST = ResourceLocation.withDefaultNamespace("iron_block");
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:meteor_native_atomic");
    private static final Map<BlockPos, Scenario> SCENARIOS = new HashMap<>();

    private MeteorNativeAtomicGameTests() {}

    @SubscribeEvent
    public static void recordActualSpawns(EntityJoinLevelEvent event) {
        if (SCENARIOS.isEmpty() || !Mods.NEO_VITAE.isLoaded()) {
            return;
        }
        if (event.getLevel() instanceof ServerLevel && event.getEntity() instanceof EntityMeteor meteor) {
            for (var scenario : SCENARIOS.values()) {
                if (Math.abs(meteor.getX() - scenario.meteor.getBlockPos().getX() - 0.5) < 0.01 && Math.abs(meteor.getZ() - scenario.meteor.getBlockPos().getZ() - 0.5) < 0.01) {
                    scenario.spawned.add(meteor.getUUID());
                }
            }
        }
    }

    @AfterBatch(batch = BATCH)
    public static void cleanObserversAndMeteors(ServerLevel level) {
        RecipeLifecycleEvents.remove(OBSERVER);
        for (var scenario : SCENARIOS.values()) {
            for (var id : scenario.spawned) {
                var entity = level.getEntity(id);
                if (entity != null) {
                    entity.discard();
                }
            }
        }
        SCENARIOS.clear();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void ordinary_blocked_launch_column_cannot_partially_finish_native_outputs(GameTestHelper helper) {
        verify(helper, false, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void factory_blocked_launch_column_cannot_partially_finish_native_outputs(GameTestHelper helper) {
        verify(helper, true, true);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void ordinary_blocked_item_output_cannot_commit_a_meteor_launch(GameTestHelper helper) {
        verify(helper, false, false);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 300)
    public static void factory_blocked_item_output_cannot_commit_a_meteor_launch(GameTestHelper helper) {
        verify(helper, true, false);
    }

    private static void verify(GameTestHelper helper, boolean factory, boolean blockedColumn) {
        var scenario = new Scenario(helper, factory, blockedColumn);
        helper.startSequence().thenWaitUntil(scenario::ready).thenExecute(scenario::startAndBlock)
                .thenWaitUntil(scenario::pending).thenExecuteAfter(8, scenario::blocked).thenExecute(scenario::release)
                .thenWaitUntil(scenario::finished).thenWaitUntil(scenario::spawnedOnce).thenExecute(scenario::removeMeteor)
                .thenExecuteAfter(20, scenario::noReplay).thenSucceed();
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final StructureService.StructureSubject owner;
        private final MachineHatchBlockEntity input;
        private final MachineHatchBlockEntity output;
        private final MachineHatchBlockEntity fluidInput;
        private final MachineHatchBlockEntity fluidOutput;
        private final MachineHatchBlockEntity energy;
        private final MeteorHatchBlockEntity meteor;
        private final boolean blockedColumn;
        private final List<UUID> spawned = new ArrayList<>();
        private int starts;
        private int ticks;
        private int finishes;
        private UUID runId;
        private UUID launchId;
        private CompoundTag pendingRun;

        private Scenario(GameTestHelper helper, boolean factory, boolean blockedColumn) {
            this.helper = helper;
            this.blockedColumn = blockedColumn;
            helper.assertTrue(Mods.NEO_VITAE.isLoaded(), "Use the real NeoVitae launch adapter and meteor entity");
            var level = helper.getLevel();
            var origin = helper.absolutePos(new BlockPos(7, 7, 7));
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
            fluidInput = hatch(level, origin.offset(0, 1, 1), "fluid_input_hatch_normal");
            fluidOutput = hatch(level, origin.offset(0, -1, 1), "fluid_output_hatch_normal");
            energy = hatch(level, origin.offset(-1, 1, 1), "energy_input_hatch_normal");
            level.setBlockAndUpdate(origin.offset(2, 1, 1), MachineRegistries.METEOR_OUTPUT.get().defaultBlockState());
            meteor = (MeteorHatchBlockEntity) level.getBlockEntity(origin.offset(2, 1, 1));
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
            SCENARIOS.put(origin, this);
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
                                default -> throw new IllegalStateException("Unexpected subscribed event");
                            }
                        }
                    });
        }

        private void ready() {
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
            boolean ready = owner instanceof FactoryControllerBlockEntity factory ? factory
                    .canCommitStructure() : ((MachineControllerBlockEntity) owner).canCommitProduction();
            helper.assertTrue(
                    ready && meteor.available(CATALYST) && MachineRecipeService.catalogFor(owner).filter(catalog -> catalog.definition(RECIPE.toString()) != null)
                            .isPresent(),
                    "Wait across real ticks for the structure, published recipe and actual meteor readiness");
        }

        private void startAndBlock() {
            input.resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD));
            setFluid(fluidInput.resources(), new FluidStack(Fluids.WATER, 5));
            helper.assertValueEqual(
                    energy.resources().energy().receiveEnergy(12, false),
                    12,
                    "Seed exactly three actual FE ticks");
            try (var search = owner instanceof FactoryControllerBlockEntity factory ? RecipeSearch
                    .beginFactory(factory, THREAD)
                    .orElseThrow() : RecipeSearch.begin((MachineControllerBlockEntity) owner).orElseThrow()) {
                RecipeStartPlan plan = null;
                for (int visit = 0; visit < 128 && plan == null; visit++) {
                    var result = search.advance(65_536);
                    helper.assertTrue(
                            result.status() != RecipePlanner.Status.NO_MATCH,
                            "The native+meteor recipe must match its complete actual resources");
                    plan = result.plan().orElse(null);
                }
                helper.assertTrue(
                        plan != null && plan.recipe().id().equals(RECIPE.toString()),
                        "Select this exact published native+meteor declaration");
                boolean committed = owner instanceof FactoryControllerBlockEntity factory ? FactoryRecipeStarter
                        .start(factory, THREAD, plan, 65_536) == FactoryRecipeStarter.Result.STARTED : AtomicRecipeStarter
                                .start(plan, 65_536).committed();
                helper.assertTrue(committed, "Pay startup through the actual ordinary/factory starter");
            }
            var run = run();
            helper.assertTrue(
                    run != null && run.progress() == 0 && starts == 1 && ticks == 0 && finishes == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 12 && !launch().contains("id") && spawned.isEmpty(),
                    "Startup must pay Item/Fluid exactly once without creating any early launch or output");
            runId = run.runId();
            if (blockedColumn) {
                helper.getLevel().setBlockAndUpdate(meteor.getBlockPos().above(2), Blocks.STONE.defaultBlockState());
                helper.getLevel().setBlockAndUpdate(meteor.getBlockPos().above(4), Blocks.STONE.defaultBlockState());
                helper.assertTrue(
                        !meteor.available(CATALYST),
                        "Two actual column obstructions must block meteor launch readiness");
            } else {
                for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                    output.resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
                }
            }
        }

        private void pending() {
            var run = run();
            helper.assertTrue(
                    run != null && run.runId().equals(runId) && run.pendingOutput() && run.progress() == 3,
                    "Normal world tickers must advance the same paid run to its blocked full-output boundary");
            pendingRun = run.save();
            blocked();
        }

        private void blocked() {
            helper.assertTrue(
                    run() != null && run().save().equals(pendingRun) && starts == 1 && ticks == 3 && finishes == 0 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 0 && fluidOutput.resources().fluidTank().getFluidAmount() == 0 && !launch().contains("id") && spawned.isEmpty(),
                    "A blocked native or meteor output must retain the full run and cannot partially publish Fluid, launch or FINISHED");
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                var stack = output.resources().inventory().getStackInSlot(slot);
                helper.assertTrue(
                        blockedColumn ? stack.isEmpty() : stack.is(Items.STONE) && stack.getCount() == 64,
                        "Blocked completion changed the actual native output inventory");
            }
        }

        private void release() {
            if (blockedColumn) {
                helper.getLevel().removeBlock(meteor.getBlockPos().above(4), false);
                helper.getLevel().removeBlock(meteor.getBlockPos().above(2), false);
                helper.assertTrue(meteor.available(CATALYST), "Clearing only the actual column must restore launch readiness");
            } else {
                for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                    output.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
                }
            }
        }

        private void finished() {
            nativeFinished();
            var launch = launch();
            helper.assertTrue(
                    launch.hasUUID("id") && launch.getString("catalyst").equals(CATALYST.toString()),
                    "Full output completion must install one actual deferred meteor launch with the original catalyst");
            if (launchId == null) {
                launchId = launch.getUUID("id");
            }
            helper.assertTrue(
                    launchId.equals(launch.getUUID("id")),
                    "The committed launch identity cannot change during retries");
        }

        private void spawnedOnce() {
            finished();
            var entity = helper.getLevel().getEntity(launchId);
            helper.assertTrue(
                    entity instanceof EntityMeteor && spawned.equals(List.of(launchId)),
                    "The normal hatch ticker must publish exactly the committed real meteor UUID once");
            var stack = ((EntityMeteor) entity).getContainedStack();
            helper.assertTrue(
                    stack.is(Items.IRON_BLOCK) && stack.getCount() == 1 && launch().getBoolean("spawned"),
                    "The actual meteor must retain its exact catalyst and mark the committed launch spawned");
        }

        private void removeMeteor() {
            helper.getLevel().getEntity(launchId).discard();
        }

        private void noReplay() {
            nativeFinished();
            helper.assertTrue(
                    helper.getLevel().getEntity(launchId) == null && spawned.equals(List.of(launchId)) && !launch().contains("id"),
                    "Twenty real ticks after cleanup cannot respawn the meteor, reinstall a launch or replay native production");
        }

        private void nativeFinished() {
            helper.assertTrue(
                    run() == null && starts == 1 && ticks == 3 && finishes == 1 && input.resources().inventory().getStackInSlot(0).isEmpty() && fluidInput.resources().fluidTank().getFluidAmount() == 0 && energy.resources().energy().stored() == 0 && FluidStack.matches(fluidOutput.resources().fluidTank().getFluid(), new FluidStack(Fluids.LAVA, 3)) && output.resources().inventory().getStackInSlot(0).is(Items.DIAMOND) && output.resources().inventory().getStackInSlot(0).getCount() == 1,
                    "Actual native resources and run/STARTED/TICK/FINISHED must commit the complete output set exactly once");
            for (int slot = 1; slot < output.resources().inventory().getSlots(); slot++) {
                helper.assertTrue(
                        output.resources().inventory().getStackInSlot(slot).isEmpty(),
                        "A second actual output slot cannot receive a replayed product");
            }
        }

        private FrozenRecipeRun run() {
            return owner instanceof FactoryControllerBlockEntity factory ? factory.run(THREAD)
                    .orElse(null) : ((MachineControllerBlockEntity) owner).runningRecipe().orElse(null);
        }

        private CompoundTag launch() {
            return meteor.saveWithoutMetadata(helper.getLevel().registryAccess()).getCompound("meteor_launch");
        }
    }

    private static MachineHatchBlockEntity hatch(ServerLevel level, BlockPos position, String name) {
        level.setBlockAndUpdate(position, MachineRegistries.HATCHES.get(name).get().defaultBlockState());
        return (MachineHatchBlockEntity) level.getBlockEntity(position);
    }
}
