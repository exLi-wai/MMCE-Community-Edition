package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestListener;
import net.minecraft.gametest.framework.GameTestRunner;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Two opt-in server processes retain actual block entities outside the GameTest
 * template.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_restart_execution")
@PrefixGameTestTemplate(false)
public final class JVMRestartExecutionGameTests {

    private static final String NAMESPACE = "mmcece_restart_execution";
    private static final String THREAD = "restart_execution";
    private static final String MARKER_NAME = "mmcece_execution_restart_1207";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_startup_fluid_budgeted");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:restart_execution");
    private static final ResourceLocation MODIFIER = ResourceLocation.parse("mmcece_test:restart_execution_output");
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:restart_execution_observer");
    private static final BlockPos ORDINARY = new BlockPos(110_008, 80, 110_008);
    private static final BlockPos FACTORY = new BlockPos(110_040, 80, 110_008);
    private static final int ROWS = 65;
    private static final int DURATION = 20;
    private static final int INITIAL_WATER = ROWS + 17;
    private static final int SENTINEL = 19;
    private static final int RUNNING_PROGRESS = 4;
    private static final int TICK_FLUID = 2;
    private static final long SEED = 918273;
    private static final String FROZEN_NAME = "Restart frozen callback";
    private static final Map<BlockPos, Counters> COUNTERS = new HashMap<>();
    private static final SavedData.Factory<Marker> MARKERS = new SavedData.Factory<>(Marker::new, Marker::load);
    private static int dedicatedStartTick = -1;
    private static int dedicatedStopTick = -1;
    private static boolean dedicatedStarted;

    private JVMRestartExecutionGameTests() {}

    @SubscribeEvent
    public static void startDedicatedAcceptance(ServerStartedEvent event) {
        if (dedicated()) {
            dedicatedStartTick = event.getServer().getTickCount() + 10;
            dedicatedStopTick = -1;
            dedicatedStarted = false;
            ModularMachine.LOGGER.info(
                    "MMCE_DEDICATED_RESTART phase={} pid={} server={} awaitingTest=true",
                    phase(),
                    ProcessHandle.current().pid(),
                    event.getServer().getClass().getName());
        }
    }

    @SubscribeEvent
    public static void tickDedicatedAcceptance(ServerTickEvent.Post event) {
        if (!dedicated() || dedicatedStartTick < 0) {
            return;
        }
        var server = event.getServer();
        int now = server.getTickCount();
        if (!dedicatedStarted && now >= dedicatedStartTick) {
            dedicatedStarted = true;
            server.getCommands().performPrefixedCommand(
                    server.createCommandSourceStack().withPosition(new Vec3(0, 80, 0)),
                    "test run ordinary_and_factory_paid_runs_restore_from_world_files_in_another_jvm");
        }
        if (dedicatedStopTick < 0 && now > dedicatedStartTick + 800) {
            ModularMachine.LOGGER
                    .error("MMCE_DEDICATED_RESTART_RESULT phase={} passed=false reason=watchdogTimeout", phase());
            dedicatedStopTick = now + 2;
        }
        if (dedicatedStopTick >= 0 && now >= dedicatedStopTick) {
            dedicatedStartTick = -1;
            server.halt(false);
        }
    }

    @SubscribeEvent
    public static void register(RegisterMachineRecipesEvent event) {
        if (List.of(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(",")).contains(NAMESPACE)) {
            event.add(RECIPE, RecipeTestDefinitions.decode(declaration(phase().equals("restore")), event.registries()));
        }
    }

    @GameTest(template = "empty16", batch = "execution_jvm_restart", timeoutTicks = 600)
    public static void ordinary_and_factory_paid_runs_restore_from_world_files_in_another_jvm(GameTestHelper helper) {
        if (dedicated()) {
            helper.testInfo.addListener(new GameTestListener() {

                @Override
                public void testStructureLoaded(GameTestInfo test) {}

                @Override
                public void testPassed(GameTestInfo test, GameTestRunner runner) {
                    dedicatedResult(helper, true, "passed");
                }

                @Override
                public void testFailed(GameTestInfo test, GameTestRunner runner) {
                    dedicatedResult(helper, false, String.valueOf(test.getError()));
                }

                @Override
                public void testAddedForRerun(GameTestInfo oldTest, GameTestInfo newTest, GameTestRunner runner) {}
            });
        }
        checked(helper, () -> {
            helper.assertTrue(
                    !dedicated() || helper.getLevel().getServer() instanceof DedicatedServer,
                    "Dedicated acceptance must execute on an actual DedicatedServer");
            helper.assertTrue(
                    phase().equals("save") || phase().equals("restore"),
                    "This opt-in test requires mmcece.restart.phase=save or restore");
            helper.assertTrue(
                    checkpoint().equals("output_pending") || runningCheckpoint(),
                    "The restart checkpoint must be output_pending or running");
            installCallbacks();
            if (phase().equals("save")) {
                savePhase(helper);
            } else {
                restorePhase(helper);
            }
        });
    }

    private static boolean dedicated() {
        return Boolean.getBoolean("mmcece.restart.dedicated");
    }

    private static void dedicatedResult(GameTestHelper helper, boolean passed, String reason) {
        ModularMachine.LOGGER.info(
                "MMCE_DEDICATED_RESTART_RESULT phase={} pid={} passed={} reason={}",
                phase(),
                ProcessHandle.current().pid(),
                passed,
                reason);
        dedicatedStopTick = helper.getLevel().getServer().getTickCount() + 2;
    }

    private static String phase() {
        return System.getProperty("mmcece.restart.phase", "");
    }

    private static String checkpoint() {
        return System.getProperty("mmcece.restart.checkpoint", "output_pending");
    }

    private static boolean runningCheckpoint() {
        return checkpoint().equals("running");
    }

    private static void installCallbacks() {
        COUNTERS.clear();
        COUNTERS.put(ORDINARY, new Counters());
        COUNTERS.put(FACTORY, new Counters());
        RecipeItemCallbackService.registerModifier(MODIFIER, (context, item) -> {
            var counters = COUNTERS.get(context.controllerPosition());
            if (counters != null) {
                boolean factory = context.controllerPosition().equals(FACTORY);
                if (context.factory() != factory || factory && !context.threadId().filter(THREAD::equals).isPresent() || !factory && context.threadId().isPresent()) {
                    throw new IllegalStateException("Output callback lost its ordinary/factory thread identity");
                }
                counters.callbacks++;
            }
            var output = new ItemStack(phase().equals("save") ? Items.DIAMOND : Items.NETHER_STAR);
            output.set(DataComponents.CUSTOM_NAME, Component.literal(FROZEN_NAME));
            return output;
        });
        RecipeLifecycleEvents.register(
                OBSERVER,
                EnumSet.of(
                        RecipeLifecycleEvents.Type.STARTED,
                        RecipeLifecycleEvents.Type.TICK,
                        RecipeLifecycleEvents.Type.FINISHED),
                context -> {
                    var counters = COUNTERS.get(context.controllerPosition());
                    if (counters == null || !context.machine().equals(MACHINE)) {
                        return;
                    }
                    switch (context.type()) {
                        case STARTED -> counters.started += context.after().size();
                        case TICK -> counters.ticks += context.after().size();
                        case FINISHED -> counters.finished += context.before().size();
                        default -> throw new IllegalStateException("Unsubscribed restart observer event");
                    }
                });
    }

    private static JsonObject declaration(boolean changedAfterRestart) {
        var json = JsonParser.parseString("""
                {"machine":"mmcece:test_startup_fluid_budgeted","duration":20,"parallelized":false,"random_seed":918273,
                 "inputs":[{"stack":{"id":"minecraft:echo_shard"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                 "item_callbacks":[{"io":"output","row":0,"modifiers":["mmcece_test:restart_execution_output"]}],
                 "triggered_resources":[{"resource":"item","io":"input","tick":3,"amount":2,
                   "item":{"id":"minecraft:redstone"}}]}
                """).getAsJsonObject();
        var outputs = json.getAsJsonArray("outputs");
        var fluids = new JsonArray();
        for (int row = 0; row < ROWS; row++) {
            outputs.add(JsonParser.parseString("""
                    {"stack":{"id":"minecraft:emerald"},"amount":1,"chance":0.5}
                    """));
            fluids.add(JsonParser.parseString("""
                    {"id":"minecraft:water","amount":1,"selector":"feed","chance":0.5}
                    """));
        }
        json.add("fluid_inputs", fluids);
        if (runningCheckpoint()) {
            json.addProperty("failure_action", "still");
            var tickFluids = new JsonArray();
            var tickFluid = new JsonObject();
            tickFluid.addProperty("id", "minecraft:water");
            tickFluid.addProperty("amount", changedAfterRestart ? TICK_FLUID + 1 : TICK_FLUID);
            tickFluid.addProperty("selector", "other");
            tickFluids.add(tickFluid);
            json.add("fluid_per_tick_inputs", tickFluids);
        }
        if (changedAfterRestart) {
            json.addProperty("random_seed", SEED + 1);
            json.getAsJsonArray("triggered_resources").get(0).getAsJsonObject().addProperty("amount", 3);
            for (var row : fluids) {
                row.getAsJsonObject().addProperty("chance", 0.75);
            }
            for (int row = 1; row < outputs.size(); row++) {
                outputs.get(row).getAsJsonObject().addProperty("chance", 0.25);
            }
        }
        return json;
    }

    private static void savePhase(GameTestHelper helper) {
        var level = helper.getLevel();
        forceFixtureChunks(level);
        var ordinary = build(helper, ORDINARY, false);
        var factory = build(helper, FACTORY, true);
        helper.runAfterDelay(2, () -> awaitProofs(helper, ordinary, factory, () -> {
            seedInputs(ordinary);
            seedInputs(factory);
            start(helper, ordinary);
            start(helper, factory);
            fillOutput(ordinary);
            fillOutput(factory);
            helper.runAfterDelay(1, () -> awaitSavedCheckpoint(helper, ordinary, factory, 0));
        }, 0));
    }

    private static void awaitSavedCheckpoint(GameTestHelper helper, Fixture ordinary, Fixture factory, int visits) {
        checked(helper, () -> {
            tick(ordinary);
            tick(factory);
            var first = run(ordinary);
            var second = run(factory);
            if (!atCheckpoint(first) || !atCheckpoint(second)) {
                helper.assertTrue(visits < 180, "Paid runs did not reach their real " + checkpoint() + " checkpoint");
                helper.runAfterDelay(1, () -> awaitSavedCheckpoint(helper, ordinary, factory, visits + 1));
                return;
            }
            if (runningCheckpoint() && visits < 64) {
                // Let real world ticks advance while the paid runs remain short of
                // tick fluid, so the next GameTest process must restore their clock.
                helper.runAfterDelay(64 - visits, () -> awaitSavedCheckpoint(helper, ordinary, factory, 64));
                return;
            }
            assertSavedCheckpoint(helper, ordinary, first);
            assertSavedCheckpoint(helper, factory, second);
            var marker = marker(helper.getLevel());
            var data = new CompoundTag();
            data.putInt("schema", 1);
            data.putString("phase", "saved");
            data.putString("checkpoint", checkpoint());
            data.putLong("pid", ProcessHandle.current().pid());
            data.putLong("saved_tick", helper.getLevel().getGameTime());
            data.put("ordinary", savedFixture(ordinary, first));
            data.put("factory", savedFixture(factory, second));
            marker.replace(data);
            dirty(ordinary);
            dirty(factory);
            ModularMachine.LOGGER.info(
                    "MMCE_RESTART phase=save pid={} ordinary={} factory={} trigger={} outputSample={} startupSample={} checkpoint={} progress={} tickFluid={}",
                    ProcessHandle.current().pid(),
                    first.runId(),
                    second.runId(),
                    first.triggerProgress(),
                    sample(SEED),
                    sample(SEED ^ 0x52AA06AB184ECB22L),
                    checkpoint(),
                    first.progress(),
                    ordinary.other().resources().fluidTank().getFluidAmount());
            helper.succeed();
        });
    }

    private static boolean atCheckpoint(FrozenRecipeRun run) {
        return run != null && (runningCheckpoint() ? !run.pendingOutput() && run.progress() == RUNNING_PROGRESS : run.pendingOutput());
    }

    private static void assertSavedCheckpoint(GameTestHelper helper, Fixture fixture, FrozenRecipeRun run) {
        var counters = COUNTERS.get(fixture.origin());
        int progress = runningCheckpoint() ? RUNNING_PROGRESS : DURATION;
        helper.assertTrue(
                atCheckpoint(run) && run.progress() == progress && run.triggerProgress() == progress && run.parallelInstances() == 1 && run.randomSeed() == SEED,
                "The real paid run did not retain its checkpoint progress, trigger fence and frozen seed");
        assertInputBalances(helper, fixture, INITIAL_WATER - sample(SEED ^ 0x52AA06AB184ECB22L));
        helper.assertTrue(
                counters.started == 1 && counters.finished == 0 && counters.ticks == progress && counters.callbacks == 1,
                "Save-phase callbacks or committed lifecycle events repeated: " + counters);
        if (!runningCheckpoint()) {
            var outputs = run.outputClaims(helper.getLevel().registryAccess());
            helper.assertTrue(
                    outputs.stream().filter(output -> output.key().item() == Items.DIAMOND).mapToLong(output -> output.count())
                            .sum() == 1 &&
                            outputs.stream().filter(output -> output.key().item() == Items.EMERALD)
                                    .mapToLong(output -> output.count()).sum() == sample(SEED),
                    "Pending run sampling differs from the independent sequential completion stream");
        }
        assertBlocked(helper, fixture);
    }

    private static CompoundTag savedFixture(Fixture fixture, FrozenRecipeRun run) {
        var tag = new CompoundTag();
        tag.putLong("origin", fixture.origin().asLong());
        tag.put("run", run.save());
        tag.putInt("water", fixture.feed().resources().fluidTank().getFluidAmount());
        tag.putInt("tick_water", fixture.other().resources().fluidTank().getFluidAmount());
        tag.putInt("progress", run.progress());
        tag.putInt("trigger_reserve", fixture.input().resources().inventory().getStackInSlot(1).getCount());
        tag.putInt("callback_count", COUNTERS.get(fixture.origin()).callbacks);
        tag.putInt("started", COUNTERS.get(fixture.origin()).started);
        tag.putInt("ticks", COUNTERS.get(fixture.origin()).ticks);
        tag.putInt("finished", COUNTERS.get(fixture.origin()).finished);
        return tag;
    }

    private static void restorePhase(GameTestHelper helper) {
        var data = marker(helper.getLevel()).data;
        helper.assertTrue(
                data.getInt("schema") == 1 && data.getString("phase").equals("saved"),
                "The save process did not persist its world SavedData marker");
        helper.assertTrue(
                (data.contains("checkpoint") ? data.getString("checkpoint") : "output_pending").equals(checkpoint()),
                "The save process used a different paid-run checkpoint");
        helper.assertTrue(
                data.getLong("pid") != ProcessHandle.current().pid(),
                "The restore phase must run in a different JVM process");
        // GameTestServer creates new PrimaryLevelData for every process. Only
        // that harness requires clock calibration; a real DedicatedServer must
        // demonstrate that level.dat restored the clock without any adjustment.
        var level = helper.getLevel();
        long initialTick = level.getGameTime();
        long savedTick = data.getLong("saved_tick");
        helper.assertTrue(
                savedTick >= data.getCompound("ordinary").getCompound("run").getLong("last_progress_tick") && savedTick >= data.getCompound("factory").getCompound("run").getLong("last_progress_tick"),
                "The saved world clock precedes its committed paid-run progress");
        if (dedicated()) {
            helper.assertTrue(
                    level.getServer() instanceof DedicatedServer && initialTick >= savedTick,
                    "DedicatedServer did not restore the real level.dat clock: initial=" + initialTick + ", saved=" + savedTick);
        } else {
            level.getServer().getWorldData().overworldData().setGameTime(Math.max(initialTick, Math.addExact(savedTick, 1)));
        }
        ModularMachine.LOGGER.info(
                "MMCE_RESTART_CLOCK initialTick={} savedTick={} restoredTick={} dedicated={}",
                initialTick,
                savedTick,
                level.getGameTime(),
                dedicated());
        forceFixtureChunks(helper.getLevel());
        var ordinary = existing(helper, ORDINARY, false);
        var factory = existing(helper, FACTORY, true);
        helper.runAfterDelay(8, () -> awaitProofs(helper, ordinary, factory, () -> {
            assertRestoredCheckpoint(helper, ordinary, data.getCompound("ordinary"));
            assertRestoredCheckpoint(helper, factory, data.getCompound("factory"));
            if (runningCheckpoint()) {
                seedRemainingTickFluid(ordinary, data.getCompound("ordinary"));
                seedRemainingTickFluid(factory, data.getCompound("factory"));
            }
            clearOutput(ordinary);
            clearOutput(factory);
            helper.runAfterDelay(1, () -> awaitRestoredFinish(helper, ordinary, factory, data, 0));
        }, 0));
    }

    private static void assertRestoredCheckpoint(GameTestHelper helper, Fixture fixture, CompoundTag expected) {
        var run = run(fixture);
        var counters = COUNTERS.get(fixture.origin());
        int progress = runningCheckpoint() ? RUNNING_PROGRESS : DURATION;
        helper.assertTrue(
                expected.getLong("origin") == fixture.origin().asLong() && expected.getInt("callback_count") == 1 && expected.getInt("started") == 1 && expected.getInt("ticks") == progress && expected.getInt("finished") == 0,
                "The persisted marker does not describe one actually paid checkpoint run");
        helper.assertTrue(
                atCheckpoint(run) && run.save().equals(expected.getCompound("run")),
                "World loading changed the paid run identity, frozen definition, output draws or trigger fence");
        var liveDefinition = MachineRecipeService.catalogFor(fixture.owner()).orElseThrow().definition(RECIPE.toString());
        helper.assertTrue(
                liveDefinition != null && liveDefinition.randomSeed() == SEED + 1 && run.randomSeed() == SEED,
                "The restored catalog must publish the changed declaration while the paid run retains its original seed");
        assertInputBalances(helper, fixture, expected.getInt("water"));
        if (runningCheckpoint()) {
            var liveFluids = liveDefinition.fluidPerTickInputs();
            var paidFluids = run.resourceData(helper.getLevel().registryAccess()).get(RecipeResourceDefinitions.FLUID)
                    .perTickInputs();
            helper.assertTrue(
                    liveFluids.size() == 1 && liveFluids.getFirst().stack().getAmount() == TICK_FLUID + 1 && liveFluids.getFirst().selector().equals("other") && paidFluids.size() == 1 && paidFluids.getFirst().stack().getAmount() == TICK_FLUID && paidFluids.getFirst().selector().equals("other"),
                    "The changed live tick fee must remain distinct from the restored run's frozen fee");
            helper.assertTrue(
                    expected.getInt("tick_water") == 0 && fixture.other().resources().fluidTank().getFluidAmount() == 0,
                    "The running checkpoint was not paused by its exhausted real tick-fluid stock");
        }
        helper.assertTrue(
                expected.getInt("trigger_reserve") == 5 && counters.callbacks == 0 && counters.started == 0 && counters.ticks == 0 && counters.finished == 0,
                "Restart repeated startup preparation or an already committed lifecycle event: " + counters);
        assertBlocked(helper, fixture);
    }

    private static void seedRemainingTickFluid(Fixture fixture, CompoundTag expected) {
        int remaining = DURATION - expected.getInt("progress");
        setFluid(fixture.other().resources(), new FluidStack(Fluids.WATER, remaining * TICK_FLUID));
    }

    private static void awaitRestoredFinish(GameTestHelper helper, Fixture ordinary, Fixture factory, CompoundTag saved, int visits) {
        checked(helper, () -> {
            tick(ordinary);
            tick(factory);
            if (run(ordinary) != null || run(factory) != null) {
                helper.assertTrue(visits < 180, "Restored paid runs did not submit their original complete outputs");
                helper.runAfterDelay(1, () -> awaitRestoredFinish(helper, ordinary, factory, saved, visits + 1));
                return;
            }
            assertFinished(helper, ordinary, saved.getCompound("ordinary"));
            assertFinished(helper, factory, saved.getCompound("factory"));
            helper.runAfterDelay(10, () -> checked(helper, () -> {
                assertFinished(helper, ordinary, saved.getCompound("ordinary"));
                assertFinished(helper, factory, saved.getCompound("factory"));
                var marker = marker(helper.getLevel());
                var completed = marker.data.copy();
                completed.putString("phase", "restored");
                completed.putLong("restored_pid", ProcessHandle.current().pid());
                completed.putLong("restored_tick", helper.getLevel().getGameTime());
                marker.replace(completed);
                ModularMachine.LOGGER.info(
                        "MMCE_RESTART phase=restore pid={} savedPid={} ordinary={} factory={} outputSample={} noRepeatedTriggers=true noRepeatedStarts=true checkpoint={} remainingTicks={} tickFluid={}",
                        ProcessHandle.current().pid(),
                        saved.getLong("pid"),
                        saved.getCompound("ordinary").getCompound("run").getUUID("run_id"),
                        saved.getCompound("factory").getCompound("run").getUUID("run_id"),
                        sample(SEED),
                        checkpoint(),
                        DURATION - saved.getCompound("ordinary").getInt("ticks"),
                        ordinary.other().resources().fluidTank().getFluidAmount());
                helper.getLevel().setChunkForced(ORDINARY.getX() >> 4, ORDINARY.getZ() >> 4, false);
                helper.getLevel().setChunkForced(FACTORY.getX() >> 4, FACTORY.getZ() >> 4, false);
                helper.succeed();
            }));
        });
    }

    private static void assertFinished(GameTestHelper helper, Fixture fixture, CompoundTag expected) {
        helper.assertTrue(run(fixture) == null, "A restored completed run reappeared after its output transaction");
        assertInputBalances(helper, fixture, expected.getInt("water"));
        var counters = COUNTERS.get(fixture.origin());
        int remainingTicks = DURATION - expected.getInt("ticks");
        helper.assertTrue(
                counters.callbacks == 0 && counters.started == 0 && counters.ticks == remainingTicks && counters.finished == 1,
                "Restart produced duplicate notifications or reran a preparation callback: " + counters);
        helper.assertTrue(
                count(fixture.output(), Items.DIAMOND) == 1 && count(fixture.output(), Items.EMERALD) == sample(SEED),
                "Restored outputs differ from the original frozen callback and independent probability draws");
        for (int slot = 0; slot < fixture.output().resources().inventory().getSlots(); slot++) {
            var stack = fixture.output().resources().inventory().getStackInSlot(slot);
            helper.assertTrue(
                    stack.isEmpty() || stack.is(Items.DIAMOND) || stack.is(Items.EMERALD),
                    "Restored output used the changed recipe/callback or retained a blockage item");
            if (stack.is(Items.DIAMOND)) {
                helper.assertTrue(
                        Component.literal(FROZEN_NAME).equals(stack.get(DataComponents.CUSTOM_NAME)),
                        "The frozen callback's exact output components changed after process restart");
            }
        }
    }

    private static Fixture build(GameTestHelper helper, BlockPos origin, boolean factory) {
        var level = helper.getLevel();
        for (int x = -2; x <= 2; x++) {
            for (int y = -1; y <= 2; y++) {
                for (int z = -1; z <= 2; z++) {
                    level.setBlockAndUpdate(origin.offset(x, y, z), Blocks.AIR.defaultBlockState());
                }
            }
        }
        level.setBlockAndUpdate(
                origin,
                factory ? FactoryControllerBlock.withOrientation(
                        MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                        MachineOrientation.IDENTITY) :
                        MachineControllerBlock
                                .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        place(level, origin.offset(-1, 0, 1), "item_input_bus_reinforced");
        place(level, origin.offset(1, 0, 1), "item_output_bus_reinforced");
        place(level, origin.offset(0, 1, 1), "fluid_input_hatch_normal");
        place(level, origin.offset(1, 1, 1), "fluid_input_hatch_normal");
        place(level, origin.offset(-1, 1, 1), "fluid_input_hatch_normal");
        var fixture = existing(helper, origin, factory);
        if (fixture.owner() instanceof FactoryControllerBlockEntity controller) {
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
            ((MachineControllerBlockEntity) fixture.owner()).bindMachine(MACHINE);
        }
        return fixture;
    }

    private static Fixture existing(GameTestHelper helper, BlockPos origin, boolean factory) {
        var level = helper.getLevel();
        var blockEntity = level.getBlockEntity(origin);
        helper.assertTrue(
                factory ? blockEntity instanceof FactoryControllerBlockEntity : blockEntity instanceof MachineControllerBlockEntity,
                "World loading did not restore the original controller block entity at " + origin);
        return new Fixture(
                origin,
                (StructureService.StructureSubject) blockEntity,
                hatch(helper, origin.offset(-1, 0, 1)),
                hatch(helper, origin.offset(1, 0, 1)),
                hatch(helper, origin.offset(0, 1, 1)),
                hatch(helper, origin.offset(1, 1, 1)),
                hatch(helper, origin.offset(-1, 1, 1)));
    }

    private static void seedInputs(Fixture fixture) {
        fixture.input().resources().inventory().setStackInSlot(0, new ItemStack(Items.ECHO_SHARD));
        fixture.input().resources().inventory().setStackInSlot(1, new ItemStack(Items.REDSTONE, 7));
        fixture.input().resources().inventory().setStackInSlot(2, new ItemStack(Items.NETHERITE_INGOT, 2));
        setFluid(fixture.feed().resources(), new FluidStack(Fluids.WATER, INITIAL_WATER));
        var named = new FluidStack(Fluids.WATER, SENTINEL);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Restart exact sentinel"));
        setFluid(fixture.named().resources(), named);
        setFluid(fixture.other().resources(), new FluidStack(Fluids.WATER, runningCheckpoint() ? RUNNING_PROGRESS * TICK_FLUID : SENTINEL));
    }

    private static void start(GameTestHelper helper, Fixture fixture) {
        var search = fixture.owner() instanceof FactoryControllerBlockEntity factory ? RecipeSearch
                .beginFactory(factory, THREAD)
                .orElseThrow() : RecipeSearch.begin((MachineControllerBlockEntity) fixture.owner()).orElseThrow();
        try (search) {
            RecipeStartPlan plan = null;
            for (int attempt = 0; attempt < 200 && plan == null; attempt++) {
                var result = search.advance(65_536);
                helper.assertTrue(
                        result.status() != RecipePlanner.Status.NO_MATCH,
                        "The restart source recipe did not match its seeded real resources");
                plan = result.plan().orElse(null);
            }
            helper.assertTrue(plan != null, "Restart startup search did not produce a complete resource plan");
            helper.assertTrue(
                    plan.recipe().id().equals(RECIPE.toString()),
                    "Restart search selected another fixture's source recipe: " + plan.recipe().id());
            helper.assertTrue(
                    plan.validateForStart(),
                    "Restart search emitted a stale plan before its starter: " + plan.sourceInvalidation());
            if (fixture.owner() instanceof FactoryControllerBlockEntity factory) {
                var result = FactoryRecipeStarter.start(factory, THREAD, plan, 65_536);
                helper.assertTrue(
                        result == FactoryRecipeStarter.Result.STARTED,
                        "Factory restart run did not pay through its real starter: " + result + ", source=" + plan
                                .sourceInvalidation());
            } else {
                var result = AtomicRecipeStarter.start(plan, 65_536);
                helper.assertTrue(
                        result.committed(),
                        "Ordinary restart run did not pay through its real starter: " + result + ", source=" + plan
                                .sourceInvalidation());
            }
            helper.assertTrue(
                    run(fixture) != null && run(fixture).progress() == 0 && fixture.input().resources().inventory().getStackInSlot(0).isEmpty(),
                    "The starter did not atomically commit its real run and startup item input");
        }
    }

    private static void assertInputBalances(GameTestHelper helper, Fixture fixture, int water) {
        var input = fixture.input().resources().inventory();
        helper.assertTrue(
                input.getStackInSlot(0).isEmpty() && input.getStackInSlot(1).is(Items.REDSTONE) && input.getStackInSlot(1).getCount() == 5 && input.getStackInSlot(2).is(Items.NETHERITE_INGOT) && input.getStackInSlot(2).getCount() == 2 && fixture.feed().resources().fluidTank().getFluidAmount() == water,
                "Restart repeated startup/trigger payment or changed an unrelated item reserve");
        var named = new FluidStack(Fluids.WATER, SENTINEL);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Restart exact sentinel"));
        helper.assertTrue(
                FluidStack.matches(fixture.named().resources().fluidTank().getFluid(), named) && (runningCheckpoint() ? fixture.other().resources().fluidTank().getFluid().isEmpty() : FluidStack
                        .matches(fixture.other().resources().fluidTank().getFluid(), new FluidStack(Fluids.WATER, SENTINEL))),
                "Restart consumed another exact Fluid component key or selector's stock");
    }

    private static void awaitProofs(GameTestHelper helper, Fixture ordinary, Fixture factory, Runnable continuation, int visits) {
        checked(helper, () -> {
            // A newly forced normal-server chunk may still be completing BE onLoad,
            // and its pure structure builder may finish between actual server ticks.
            // Repeated same-tick polling cannot establish either readiness proof.
            tick(ordinary);
            tick(factory);
            for (int attempt = 0; attempt < 4 && (!proofReady(ordinary) || !proofReady(factory)); attempt++) {
                StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
            }
            if (!proofReady(ordinary) || !proofReady(factory)) {
                helper.assertTrue(
                        visits < 180,
                        "The persistent restart structures did not obtain current definition proofs: ordinary=" + proofState(
                                helper,
                                ordinary) + ", factory=" + proofState(helper, factory));
                helper.runAfterDelay(1, () -> awaitProofs(helper, ordinary, factory, continuation, visits + 1));
                return;
            }
            continuation.run();
        });
    }

    private static boolean proofReady(Fixture fixture) {
        return ready(fixture.owner()) && MachineRecipeService.catalogFor(fixture.owner()).isPresent();
    }

    private static String proofState(GameTestHelper helper, Fixture fixture) {
        var owner = fixture.owner();
        var state = owner instanceof FactoryControllerBlockEntity factory ? factory
                .verificationState() : ((MachineControllerBlockEntity) owner).verificationState();
        var failure = owner instanceof FactoryControllerBlockEntity factory ? factory
                .verificationFailure() : ((MachineControllerBlockEntity) owner).verificationFailure();
        return "position=" + fixture.origin() + ", state=" + state + ", failure=" + failure + ", registration=" + (owner
                .structureRegistration() != null) + ", definition=" +
                (StructureService
                        .definition(owner.structureMachineId()) != null) +
                ", catalog=" + MachineRecipeService.catalogFor(owner)
                        .isPresent() +
                ", chunk=" + helper.getLevel().hasChunkAt(
                        fixture.origin()) +
                ", liveBE=" + (helper.getLevel().getBlockEntity(fixture.origin()) == owner);
    }

    private static boolean ready(StructureService.StructureSubject owner) {
        return owner instanceof FactoryControllerBlockEntity factory ? factory
                .canCommitStructure() : ((MachineControllerBlockEntity) owner).canCommitProduction();
    }

    private static void forceFixtureChunks(ServerLevel level) {
        for (var origin : List.of(ORDINARY, FACTORY)) {
            level.setChunkForced(origin.getX() >> 4, origin.getZ() >> 4, true);
            level.getChunkAt(origin);
        }
    }

    private static FrozenRecipeRun run(Fixture fixture) {
        return fixture.owner() instanceof FactoryControllerBlockEntity factory ? factory.run(THREAD)
                .orElse(null) : ((MachineControllerBlockEntity) fixture.owner()).runningRecipe().orElse(null);
    }

    private static void tick(Fixture fixture) {
        if (fixture.owner() instanceof FactoryControllerBlockEntity factory) {
            factory.serverTick();
        } else {
            ((MachineControllerBlockEntity) fixture.owner()).serverTick();
        }
    }

    private static void fillOutput(Fixture fixture) {
        for (int slot = 0; slot < fixture.output().resources().inventory().getSlots(); slot++) {
            fixture.output().resources().inventory().setStackInSlot(slot, new ItemStack(Items.STONE, 64));
        }
    }

    private static void clearOutput(Fixture fixture) {
        for (int slot = 0; slot < fixture.output().resources().inventory().getSlots(); slot++) {
            fixture.output().resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
        }
    }

    private static void assertBlocked(GameTestHelper helper, Fixture fixture) {
        helper.assertTrue(
                count(fixture.output(), Items.STONE) == 64 * fixture.output().resources().inventory().getSlots(),
                "The blocked-output fixture changed while retaining its pending run");
    }

    private static int count(MachineHatchBlockEntity hatch, Item item) {
        int amount = 0;
        for (int slot = 0; slot < hatch.resources().inventory().getSlots(); slot++) {
            var stack = hatch.resources().inventory().getStackInSlot(slot);
            if (stack.is(item)) {
                amount += stack.getCount();
            }
        }
        return amount;
    }

    private static int sample(long seed) {
        var random = new Random(seed);
        int amount = 0;
        for (int row = 0; row < ROWS; row++) {
            if (random.nextDouble() < 0.5) {
                amount++;
            }
        }
        return amount;
    }

    private static void place(ServerLevel level, BlockPos position, String hatch) {
        level.setBlockAndUpdate(position, MachineRegistries.HATCHES.get(hatch).get().defaultBlockState());
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, BlockPos position) {
        helper.assertTrue(
                helper.getLevel().getBlockEntity(position) instanceof MachineHatchBlockEntity,
                "World loading did not restore the actual restart resource port at " + position);
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(position);
    }

    private static void dirty(Fixture fixture) {
        if (fixture.owner() instanceof FactoryControllerBlockEntity factory) {
            factory.setChanged();
        } else {
            ((MachineControllerBlockEntity) fixture.owner()).setChanged();
        }
        for (var hatch : List.of(fixture.input(), fixture.output(), fixture.feed(), fixture.named(), fixture.other())) {
            hatch.setChanged();
        }
    }

    private static Marker marker(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(MARKERS, MARKER_NAME);
    }

    private static void checked(GameTestHelper helper, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException | AssertionError failure) {
            helper.fail("JVM restart " + phase() + " phase failed: " + failure);
        }
    }

    private static final class Counters {

        int callbacks;
        int started;
        int ticks;
        int finished;

        @Override
        public String toString() {
            return "callbacks=" + callbacks + ",started=" + started + ",ticks=" + ticks + ",finished=" + finished;
        }
    }

    private static final class Marker extends SavedData {

        private CompoundTag data = new CompoundTag();

        private void replace(CompoundTag value) {
            data = value.copy();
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

    private record Fixture(
                           BlockPos origin,
                           StructureService.StructureSubject owner,
                           MachineHatchBlockEntity input,
                           MachineHatchBlockEntity output,
                           MachineHatchBlockEntity feed,
                           MachineHatchBlockEntity named,
                           MachineHatchBlockEntity other) {}
}
