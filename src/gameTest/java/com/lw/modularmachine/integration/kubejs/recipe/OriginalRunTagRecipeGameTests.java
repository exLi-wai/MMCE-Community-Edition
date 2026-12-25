package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.controller.registration.DedicatedControllerCatalog;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Copies the confirmed run script/configuration; rebuilt inventory and output
 * jitter are declared test inputs.
 */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_original_run_tag")
@PrefixGameTestTemplate(false)
public final class OriginalRunTagRecipeGameTests {

    private static final String BATCH = "original_run_tag";
    private static final String THREAD = "main";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:ae");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("kubejs:mmcece_bulk/cobblestone/white/1");
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:original_run_tag");
    private static Scenario active;

    private OriginalRunTagRecipeGameTests() {}

    @SubscribeEvent
    public static void beforeServerTick(ServerTickEvent.Pre event) {
        if (active != null) {
            active.beforeTick();
            active.fluctuateOutput();
        }
    }

    @SubscribeEvent
    public static void afterServerTick(ServerTickEvent.Post event) {
        if (active != null) {
            active.afterTick();
        }
    }

    @AfterBatch(batch = BATCH)
    public static void cleanup(ServerLevel level) {
        if (active != null) {
            active.close();
            active = null;
        }
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 30_000)
    public static void original_3500_tag_recipes_finish_with_real_factory_output_changes(GameTestHelper helper) {
        helper.assertTrue(
                Boolean.getBoolean("mmcece.test.originalRunTag"),
                "Run with i9-original-run-tag-1207.init.gradle; this test requires the exact copied main.js and ae.json");
        helper.assertTrue(active == null, "Run the original-script reproduction in isolation");
        active = new Scenario(helper);
        var scenario = active;
        helper.startSequence().thenExecute(scenario::build).thenWaitUntil(scenario::ready)
                .thenExecute(() -> scenario.release(false)).thenWaitUntil(() -> scenario.completed(1))
                .thenExecuteAfter(40, () -> scenario.completed(1)).thenExecute(() -> scenario.release(true))
                .thenWaitUntil(() -> scenario.completed(2)).thenExecuteAfter(40, () -> scenario.completed(2))
                .thenExecute(scenario::report).thenExecute(scenario::close).thenSucceed();
    }

    private static final class Scenario implements AutoCloseable {

        private final GameTestHelper helper;
        private final ServerLevel level;
        private final BlockPos origin;
        private final List<BlockPos> placed = new ArrayList<>();
        private final List<MachineHatchBlockEntity> inputs = new ArrayList<>();
        private final List<MachineHatchBlockEntity> outputs = new ArrayList<>();
        private final Set<RecipeSearch> searches = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Map<String, Integer> invalidations = new LinkedHashMap<>();
        private final Map<RecipeSearch, Integer> searchIds = new IdentityHashMap<>();
        private final List<TickSample> timingSamples = new ArrayList<>();
        private final boolean inputQuantityJitter = Boolean.getBoolean("mmcece.test.originalRunTagInputQuantities");
        private final Set<RecipeSearch> quantitySearches = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Path timingBase;
        private final int originalWork;
        private FactoryControllerBlockEntity controller;
        private RecipeSearch lastSearch;
        private long releaseTick;
        private int round;
        private int started;
        private int ticks;
        private int finished;
        private int outputMutations;
        private int inputQuantityMutations;
        private int suppliedIngots = 2;
        private long tickStarted;
        private long tickGameTime;
        private int tickServerNumber;
        private int tickRound;
        private int tickBudget;
        private int tickSearchId;
        private int tickStartedEvents;
        private String tickState;
        private MetricCounters tickCounters;
        private boolean reportedSuccess;
        private boolean switchedMember;
        private boolean closed;

        private Scenario(GameTestHelper helper) {
            this.helper = helper;
            level = helper.getLevel();
            origin = helper.absolutePos(new BlockPos(8, 2, 3));
            originalWork = MachineConfig.FACTORY_SEARCH_WORK.get();
            String timingPath = System.getProperty("mmcece.test.originalRunTagTimingBase", "");
            helper.assertTrue(
                    !timingPath.isBlank() && Path.of(timingPath).isAbsolute(),
                    "Pass an absolute project output/scripts timing base through the isolated-run init script");
            timingBase = Path.of(timingPath);
            RecipeLifecycleEvents.register(
                    OBSERVER,
                    EnumSet.of(
                            RecipeLifecycleEvents.Type.STARTED,
                            RecipeLifecycleEvents.Type.TICK,
                            RecipeLifecycleEvents.Type.FINISHED),
                    context -> {
                        if (!context.controllerPosition().equals(origin) || !context.machine().equals(MACHINE)) {
                            return;
                        }
                        var runs = context.type() == RecipeLifecycleEvents.Type.FINISHED ? context.before() : context.after();
                        helper.assertTrue(
                                runs.size() == 1 && runs.getFirst().recipeId().equals(RECIPE) && runs.getFirst().parallelInstances() == 1,
                                "The unmodified 3500-recipe source must choose exactly the one physically affordable nonparallel recipe");
                        switch (context.type()) {
                            case STARTED -> started++;
                            case TICK -> ticks++;
                            case FINISHED -> finished++;
                            default -> throw new IllegalStateException("Unexpected original-tag event subscription");
                        }
                    });
        }

        private void build() {
            var definition = StructureService.definition(MACHINE);
            helper.assertTrue(
                    definition != null && definition.parts().size() > 70 && definition.dynamicPatterns().size() == 1,
                    "Load the original ae.json, including its full fixed shell and dynamic segment");
            var entry = DedicatedControllerCatalog.entries().stream()
                    .filter(value -> value.factory() && value.machine().equals(MACHINE)).findFirst().orElseThrow();
            var controllerBlock = BuiltInRegistries.BLOCK
                    .get(ResourceLocation.fromNamespaceAndPath("mmcece", entry.registryPath()));
            helper.assertTrue(
                    controllerBlock instanceof FactoryControllerBlock,
                    "The copied startup=true must register the real independent AE factory controller");
            level.setBlockAndUpdate(
                    origin,
                    FactoryControllerBlock.withOrientation(controllerBlock.defaultBlockState(), MachineOrientation.IDENTITY));
            placed.add(origin);
            controller = (FactoryControllerBlockEntity) level.getBlockEntity(origin);
            helper.assertTrue(
                    controller != null && controller.structureMachineId().equals(MACHINE),
                    "The machine identity must come from its independent registered controller");
            level.setBlockAndUpdate(
                    origin.below(),
                    Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.CEILING)
                            .setValue(LeverBlock.POWERED, true));
            placed.add(origin.below());
            var lengths = definition.dynamicPatterns().stream()
                    .collect(Collectors.toMap(value -> value.id(), value -> value.minimum()));
            var resolved = definition.resolveDynamic(lengths);
            for (var part : resolved.parts()) {
                var position = origin.offset(part.offset());
                level.setBlockAndUpdate(position, state(part));
                placed.add(position);
            }
            controller.threadConfiguration().replaceThreads(
                    List.of(
                            new FactoryThreadState(
                                    THREAD,
                                    MACHINE,
                                    null,
                                    true,
                                    0,
                                    1,
                                    0,
                                    FactoryThreadState.State.IDLE,
                                    FactoryThreadState.Reason.NONE,
                                    0,
                                    UpgradeSnapshot.identity(0))));
            StructureService.register(controller);
        }

        private BlockState state(MachineDefinition.Part part) {
            var input = MachineRegistries.HATCHES.get("item_input_bus_ludicrous").get().defaultBlockState();
            if (part.rule().matches(input)) {
                return input;
            }
            var output = MachineRegistries.HATCHES.get("item_output_bus_ludicrous").get().defaultBlockState();
            if (part.rule().matches(output)) {
                return output;
            }
            return part.rule().alternatives().stream().map(value -> value.block().defaultBlockState())
                    .filter(value -> part.rule().matches(value)).findFirst().orElseThrow();
        }

        private void ready() {
            StructureService.advance(level, 4096, 128, 50_000_000L);
            helper
                    .assertTrue(controller.canCommitStructure(), "The complete copied AE machine must form before reproduction");
            var catalog = MachineRecipeService.catalogFor(controller).orElseThrow();
            long count = catalog.recipes().candidates().stream().filter(value -> value.id().startsWith("kubejs:mmcece_bulk/"))
                    .count();
            helper.assertValueEqual(
                    count,
                    3500L,
                    "Execute the actual seven materials x ten colors x fifty quantities, without shrinking the source");
            var recipe = MachineRecipeService.definition(level.getServer(), RECIPE).orElseThrow();
            var groups = recipe.ingredientArrays().inputs();
            helper.assertTrue(
                    recipe.duration() == 20 && recipe.priority() == -1000 && !recipe.parallelized() && recipe.inputs().size() == 2 && groups.size() == 1 && groups.getFirst().alternatives().size() == 1 && groups.getFirst().alternatives().getFirst().amount() == 2 && groups.getFirst().alternatives().getFirst().itemMatcher().matches(new ItemStack(Items.IRON_INGOT)) && groups.getFirst().alternatives().getFirst().itemMatcher().matches(new ItemStack(Items.COPPER_INGOT)),
                    "The unchanged script must retain the native #c:ingots membership, priority, nonparallel flag and all three input rows");
            if (inputs.isEmpty()) {
                for (int y = 1; y <= 3; y++) {
                    if (level.getBlockEntity(origin.offset(-2, y, 3)) instanceof MachineHatchBlockEntity input) {
                        inputs.add(input);
                    }
                    helper.assertTrue(
                            level.getBlockEntity(origin.offset(2, y, 3)) instanceof MachineHatchBlockEntity,
                            "Every original output position must contain an actual item bus");
                    outputs.add((MachineHatchBlockEntity) level.getBlockEntity(origin.offset(2, y, 3)));
                }
            }
            helper.assertTrue(
                    inputs.size() == 2 && outputs.size() == 3 && inputs.getLast().resources().inventory().getSlots() >= 2,
                    "The unchanged definition forms with two typed input buses, its mixed-list provider position, and three output buses");
            helper.assertValueEqual(
                    level.getDirectSignalTo(origin),
                    15,
                    "Real redstone must prevent production during source validation");
        }

        private void release(boolean diagnosticSmallBudget) {
            round++;
            quantitySearches.clear();
            suppliedIngots = 2;
            helper.assertTrue(
                    round <= 2 && started == round - 1 && finished == round - 1,
                    "Each round begins only after the previous production has completed once");
            if (diagnosticSmallBudget) {
                MachineConfig.FACTORY_SEARCH_WORK.set(8);
            }
            inputs.get(0).resources().inventory().setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 2));
            inputs.get(1).resources().inventory().setStackInSlot(0, new ItemStack(Items.COBBLESTONE));
            inputs.get(1).resources().inventory().setStackInSlot(1, new ItemStack(Items.WHITE_DYE, 50));
            releaseTick = level.getGameTime();
            level.removeBlock(origin.below(), false);
            helper.assertValueEqual(
                    level.getDirectSignalTo(origin),
                    0,
                    "Production is driven by the actual unpaused factory ticker");
            ModularMachine.LOGGER.info(
                    "MMCE_ORIGINAL_TAG_ROUND round={} recipes=3500 work={} originalConfig={} input=2iron+1cobblestone+50white_dye outputJitter=original_offset_2_1_3_each_tick releaseTick={}",
                    round,
                    MachineConfig.FACTORY_SEARCH_WORK.get(),
                    !diagnosticSmallBudget,
                    releaseTick);
        }

        private void fluctuateOutput() {
            if (closed || round == 0 || outputs.isEmpty()) {
                return;
            }
            var inventory = outputs.getFirst().resources().inventory();
            inventory
                    .setStackInSlot(inventory.getSlots() - 1, new ItemStack(Items.DIRT, 1 + (int) (level.getGameTime() & 1)));
            outputMutations++;
            if (round == 2 && !switchedMember && started == 1 && currentSearch() != null) {
                inputs.getFirst().resources().inventory().setStackInSlot(0, new ItemStack(Items.COPPER_INGOT, 2));
                switchedMember = true;
                ModularMachine.LOGGER.info(
                        "MMCE_ORIGINAL_TAG_INPUT_CHANGE tick={} from=2iron to=2copper expectedFreshProof=true",
                        level.getGameTime());
            }
            if (inputQuantityJitter && started == round - 1) {
                var search = currentSearch();
                if (search != null) {
                    quantitySearches.add(search);
                }
                var input = inputs.getFirst().resources().inventory();
                var stack = input.getStackInSlot(0);
                suppliedIngots = 2 + (int) (level.getGameTime() & 1);
                input.setStackInSlot(0, stack.copyWithCount(suppliedIngots));
                inputQuantityMutations++;
            }
        }

        private void beforeTick() {
            if (closed || controller == null) {
                return;
            }
            tickStarted = System.nanoTime();
            tickGameTime = level.getGameTime();
            tickServerNumber = level.getServer().getTickCount();
            tickRound = round;
            tickBudget = MachineConfig.FACTORY_SEARCH_WORK.get();
            tickSearchId = searchId(currentSearch());
            tickState = state();
            tickStartedEvents = started;
            tickCounters = metricCounters();
        }

        private void afterTick() {
            long intervalEnd = System.nanoTime();
            if (closed || tickStarted == 0 || controller == null) {
                return;
            }
            var after = metricCounters();
            long searchNanos = counterDelta(
                    tickCounters.window(),
                    tickCounters.searchNanos(),
                    after.window(),
                    after.searchNanos());
            long runMicros = counterDelta(tickCounters.window(), tickCounters.runMicros(), after.window(), after.runMicros());
            String firstFailure = observeSearch();
            timingSamples.add(
                    new TickSample(
                            tickServerNumber,
                            tickGameTime,
                            tickRound,
                            round,
                            tickState,
                            state(),
                            tickBudget,
                            MachineConfig.FACTORY_SEARCH_WORK.get(),
                            tickSearchId,
                            searchId(currentSearch()),
                            tickCounters.window(),
                            after.window(),
                            searchNanos,
                            runMicros,
                            intervalEnd - tickStarted,
                            firstFailure));
            tickStarted = 0;
        }

        private MetricCounters metricCounters() {
            var metrics = field(controller, "metrics");
            // These are raw accumulators, not ControllerMetrics.snapshot()'s prior
            // 40-tick averages. A reset in this tick makes the post value its delta.
            return new MetricCounters(
                    (long) field(metrics, "window"),
                    (long) field(metrics, "searchNanos"),
                    (long) field(metrics, "tickMicros"));
        }

        private int searchId(RecipeSearch search) {
            return search == null ? 0 : searchIds.computeIfAbsent(search, ignored -> searchIds.size() + 1);
        }

        private String state() {
            var thread = controller.threadConfiguration().scheduler().channel(THREAD);
            String scheduler = thread == null ? "UNINITIALIZED" : thread.state() + ":" + thread.reason();
            if (controller.run(THREAD).isPresent()) {
                return "RUNNING:" + scheduler;
            }
            return (currentSearch() == null ? "IDLE:" : "SEARCH:") + scheduler;
        }

        private String observeSearch() {
            if (closed || round == 0) {
                return "";
            }
            var current = currentSearch();
            String reason = "";
            if (current != lastSearch && lastSearch != null && started == tickStartedEvents && !lastSearch.dependenciesCurrent()) {
                boolean searchClosed = (boolean) field(lastSearch, "closed");
                if (searchClosed) {
                    // The coordinator already caught the real failure and closed the search.
                    // Its post-close invalidation() describes the closed state, not that
                    // original first fence. The server's caught-exception log is authoritative.
                    reason = "RETIRED_CLOSED_SEARCH:first_failure_unavailable_in_post_tick_observer";
                } else {
                    try {
                        reason = lastSearch.invalidation().getMessage();
                    } catch (RuntimeException failure) {
                        reason = "RETIRED_SEARCH:first_failure_unavailable:" + failure;
                    }
                }
                invalidations.merge(reason, 1, Integer::sum);
                ModularMachine.LOGGER.info(
                        "MMCE_ORIGINAL_TAG_SEARCH_RETIRED round={} tick={} searchId={} reason={}",
                        round,
                        level.getGameTime(),
                        searchId(lastSearch),
                        reason);
            }
            if (current != null) {
                searches.add(current);
            }
            lastSearch = current;

            return reason;
        }

        private RecipeSearch currentSearch() {
            if (controller == null) {
                return null;
            }
            var coordinator = field(controller, "searchCoordinator");
            var attempts = (Map<?, ?>) field(coordinator, "searches");
            var attempt = attempts.get(THREAD);
            return attempt == null ? null : (RecipeSearch) field(attempt, "search");
        }

        private void completed(int expected) {
            helper.assertTrue(
                    started == expected && finished == expected && ticks == expected * 20 && controller.run(THREAD).isEmpty(),
                    "Original-script production must finish within the finite window and notify start/20 paid ticks/finish exactly once per round: " + started + "/" + ticks + "/" + finished + ", age=" + (level
                            .getGameTime() - releaseTick) + ", searches=" + searches.size() + ", invalidations=" + invalidations);
            for (var input : inputs) {
                for (int slot = 0; slot < input.resources().inventory().getSlots(); slot++) {
                    if (inputQuantityJitter && input == inputs.getFirst() && slot == 0) {
                        helper.assertValueEqual(
                                input.resources().inventory().getStackInSlot(slot).getCount(),
                                suppliedIngots - 2,
                                "Only two ingots may be deducted from the last real pre-start quantity");
                        continue;
                    }
                    helper.assertTrue(
                            input.resources().inventory().getStackInSlot(slot).isEmpty(),
                            "Each real 2-ingot/1-cobblestone/50-dye payment occurs once");
                }
            }
            int produced = 0;
            for (var output : outputs) {
                for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                    var stack = output.resources().inventory().getStackInSlot(slot);
                    if (stack.is(Items.WHITE_CONCRETE)) {
                        produced += stack.getCount();
                    } else {
                        helper.assertTrue(
                                stack.isEmpty() || stack.is(Items.DIRT),
                                "No unrequested material/color/quantity recipe may produce an item");
                    }
                }
            }
            helper.assertValueEqual(
                    produced,
                    expected,
                    "Actual native outputs must conserve exactly one concrete per paid round");
            if (expected == 2) {
                helper.assertTrue(
                        switchedMember,
                        "The small-budget diagnostic must actually change the tag member during a retained live search");
            }
            if (inputQuantityJitter) {
                helper.assertTrue(
                        !quantitySearches.isEmpty() && quantitySearches.size() <= expected,
                        "Quantity jitter must retain one pre-start search; only the explicit iron-to-copper change may restart it: " + quantitySearches
                                .size());
            }
        }

        private void report() {
            reportedSuccess = true;
            writeTimings("report");
            if (inputQuantityJitter) {
                helper.assertTrue(inputQuantityMutations > 100, "Exercise sustained real input quantity changes");
                ModularMachine.LOGGER.info(
                        "MMCE_ORIGINAL_TAG_INPUT_QUANTITIES passed=true mutations={} finalRoundPreStartSearches={} remainingIngots={} fullDemand=2",
                        inputQuantityMutations,
                        quantitySearches.size(),
                        suppliedIngots - 2);
            }
            ModularMachine.LOGGER.info(
                    "MMCE_ORIGINAL_TAG_RESULT passed=true script=original_main_js recipes=3500 machine=original_ae_json caller=dedicated_factory rounds=2 started={} ticks={} finished={} outputMutations={} uniqueObservedSearches={} inputMemberChanged={} originalWork={} diagnosticWork=8 invalidations={} originalRunModsCopiedReadOnly=true inventoryAndPipeTopology=rebuilt originalSavedInventoryReplayed=false originalNetworkTopologyReplayed=false",
                    started,
                    ticks,
                    finished,
                    outputMutations,
                    searches.size(),
                    switchedMember,
                    originalWork,
                    invalidations);
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            RecipeLifecycleEvents.remove(OBSERVER);
            if (controller != null) {
                controller.onChunkUnloaded();
                controller.setRemoved();
            }
            for (var position : placed) {
                if (level.getBlockEntity(position) instanceof MachineHatchBlockEntity hatch) {
                    for (int slot = 0; slot < hatch.resources().inventory().getSlots(); slot++) {
                        hatch.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
                    }
                }
                level.removeBlock(position, false);
            }
            MachineConfig.FACTORY_SEARCH_WORK.set(originalWork);
            writeTimings("cleanup");
        }

        private void writeTimings(String checkpoint) {
            var csv = new StringBuilder(
                    "serverTick,gameTimeAtPre,roundAtPre,roundAtPost,stateAtPre,stateAtPost,configuredWorkBudgetAtPre,configuredWorkBudgetAtPost,searchIdAtPre,searchIdAtPost,metricsWindowAtPre,metricsWindowAtPost,searchNanos,searchMillis,searchPercentOf50ms,runCoordinatorMicros,observedServerTickNanosPreToPost,observedServerTickMillisPreToPost,observedFirstFailure\n");
            for (var sample : timingSamples) {
                csv.append(sample.csv()).append('\n');
            }
            var summary = new JsonObject();
            summary.addProperty("passed", reportedSuccess);
            summary.addProperty("checkpoint", checkpoint);
            summary.addProperty("samples", timingSamples.size());
            summary.addProperty("recipes", 3500);
            summary.addProperty("inputQuantityJitter", inputQuantityJitter);
            summary.addProperty("inputQuantityMutations", inputQuantityMutations);
            summary.addProperty("originalConfiguredWorkBudget", originalWork);
            summary.addProperty("diagnosticConfiguredWorkBudget", 8);
            summary.addProperty("originalRunModsCopiedReadOnly", true);
            summary.addProperty(
                    "inventoryAndPipeTopology",
                    "Rebuilt inventory and deterministic mutations; the original saved world and original pipe/AE network topology were not replayed.");
            summary.addProperty(
                    "measurement",
                    "Difference of raw ControllerMetrics.searchNanos/tickMicros at ServerTickEvent.Pre/Post; never the 40-tick display average. On a window reset the post accumulator is the current tick delta.");
            summary.addProperty(
                    "searchCoverage",
                    "Existing FactorySearchCoordinator recordSearch regions: begin/search advance and missing-input verification; excludes startSelected/starter commit and the run coordinator.");
            summary.addProperty(
                    "runCoverage",
                    "Existing ControllerMetrics.tickMicros region: FactoryRunCoordinator.advance only, microsecond quantization; not the whole owner ticker.");
            summary.addProperty(
                    "serverTickCoverage",
                    "This subscriber's Pre to Post interval, including fixture input/output mutations and GameTest/world/mod work; not a profiler of every subscriber before/after these hooks.");
            summary.addProperty(
                    "searchIdentityCoverage",
                    "Live RecipeSearch identities and lost proofs observed at tick boundaries; searches created and removed within one tick can have ID 0 while searchNanos is nonzero.");
            summary.addProperty(
                    "workCoverage",
                    "Configured budget only; the existing production metric exposes no exact per-tick work count, so no used-work estimate is emitted.");
            summary.addProperty("completedIntervalsOnly", true);
            summary.addProperty("trailingInProgressTickExcluded", tickStarted != 0);
            summary.addProperty(
                    "activeDefinition",
                    "searchNanos > 0, including real no-match verification; allTick includes zero-search setup/running/idle ticks.");
            summary.add("allTick", statistics(timingSamples));
            summary.add(
                    "searchActiveOnly",
                    statistics(timingSamples.stream().filter(value -> value.searchNanos() > 0).toList()));
            var rounds = new JsonArray();
            for (int number = 0; number <= 2; number++) {
                int selectedRound = number;
                var samples = timingSamples.stream().filter(value -> value.roundAtPost() == selectedRound).toList();
                var result = new JsonObject();
                result.addProperty("round", number);
                result.add("allTick", statistics(samples));
                result.add("searchActiveOnly", statistics(samples.stream().filter(value -> value.searchNanos() > 0).toList()));
                rounds.add(result);
            }
            summary.add("rounds", rounds);
            try {
                Files.createDirectories(timingBase.getParent());
                Files.writeString(Path.of(timingBase + ".csv"), csv, StandardCharsets.UTF_8);
                Files.writeString(Path.of(timingBase + ".json"), summary.toString(), StandardCharsets.UTF_8);
            } catch (IOException failure) {
                throw new IllegalStateException("Cannot save original-tag per-tick acceptance timings: " + timingBase, failure);
            }
            ModularMachine.LOGGER.info(
                    "MMCE_ORIGINAL_TAG_TIMING checkpoint={} passed={} samples={} csv={} json={}",
                    checkpoint,
                    reportedSuccess,
                    timingSamples.size(),
                    timingBase + ".csv",
                    timingBase + ".json");
        }
    }

    private record MetricCounters(long window, long searchNanos, long runMicros) {}

    private record TickSample(
                              int serverTick,
                              long gameTimeAtPre,
                              int roundAtPre,
                              int roundAtPost,
                              String stateAtPre,
                              String stateAtPost,
                              int configuredWorkBudgetAtPre,
                              int configuredWorkBudgetAtPost,
                              int searchIdAtPre,
                              int searchIdAtPost,
                              long metricsWindowAtPre,
                              long metricsWindowAtPost,
                              long searchNanos,
                              long runCoordinatorMicros,
                              long observedServerTickNanosPreToPost,
                              String observedFirstFailure) {

        private String csv() {
            return serverTick + "," + gameTimeAtPre + "," + roundAtPre + "," + roundAtPost + "," + quote(
                    stateAtPre) + "," +
                    quote(
                            stateAtPost) +
                    "," + configuredWorkBudgetAtPre + "," + configuredWorkBudgetAtPost + "," + searchIdAtPre + "," + searchIdAtPost + "," + metricsWindowAtPre + "," + metricsWindowAtPost + "," + searchNanos + "," + searchNanos / 1_000_000.0 + "," + searchNanos / 500_000.0 + "," + runCoordinatorMicros + "," + observedServerTickNanosPreToPost + "," + observedServerTickNanosPreToPost / 1_000_000.0 + "," + quote(
                            observedFirstFailure);
        }
    }

    private static long counterDelta(long beforeWindow, long before, long afterWindow, long after) {
        long delta = beforeWindow == afterWindow ? after - before : after;
        if (delta < 0) {
            throw new IllegalStateException("A raw controller metric decreased without its 40-tick window changing");
        }
        return delta;
    }

    private static JsonObject statistics(List<TickSample> samples) {
        var result = new JsonObject();
        result.addProperty("count", samples.size());
        result.add("searchNanos", distribution(samples.stream().mapToLong(TickSample::searchNanos).sorted().toArray()));
        result.add(
                "runCoordinatorMicros",
                distribution(samples.stream().mapToLong(TickSample::runCoordinatorMicros).sorted().toArray()));
        result.add(
                "observedServerTickNanosPreToPost",
                distribution(samples.stream().mapToLong(TickSample::observedServerTickNanosPreToPost).sorted().toArray()));
        return result;
    }

    private static JsonObject distribution(long[] sorted) {
        var result = new JsonObject();
        long sum = 0;
        for (long value : sorted) {
            sum = Math.addExact(sum, value);
        }
        result.addProperty("sum", sum);
        result.addProperty("mean", sorted.length == 0 ? 0 : (double) sum / sorted.length);
        result.addProperty("p50", percentile(sorted, 0.50));
        result.addProperty("p95", percentile(sorted, 0.95));
        result.addProperty("p99", percentile(sorted, 0.99));
        result.addProperty("max", percentile(sorted, 1.0));
        return result;
    }

    private static long percentile(long[] sorted, double percentile) {
        return sorted.length == 0 ? 0 : sorted[Math
                .min(sorted.length - 1, (int) Math.ceil(sorted.length * percentile) - 1)];
    }

    private static String quote(String value) {
        return "\"" + value.replace("\"", "\"\"").replace('\n', ' ').replace('\r', ' ') + "\"";
    }

    private static Object field(Object receiver, String name) {
        Class<?> type = receiver.getClass();
        while (type != null) {
            try {
                var field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(receiver);
            } catch (NoSuchFieldException ignored) {
                type = type.getSuperclass();
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("The bounded original-tag search diagnostic changed: " + name, failure);
            }
        }
        throw new IllegalStateException(
                "The bounded original-tag search diagnostic changed: " + name,
                new NoSuchFieldException(name));
    }
}
