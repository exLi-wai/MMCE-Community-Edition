package com.lw.modularmachine.machine.recipe.allocation;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.execution.PatternProductionService;
import com.lw.modularmachine.machine.recipe.execution.RecipeLifecyclePublisher;
import com.lw.modularmachine.machine.recipe.execution.TickOutputWork;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.callback.ServerCallbackRegistry;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Real controller-owned searches under controlled shared-pool saturation, not a
 * load benchmark.
 */
@GameTestHolder("mmcece_solver_owner_lifecycle")
@PrefixGameTestTemplate(false)
public final class SolverOwnerLifecycleGameTests {

    private static final String BATCH = "solver_owner_lifecycle";
    private static final String THREAD = "lifecycle";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_recipe_resources");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_native_a");
    private static final ResourceLocation OBSERVER = ResourceLocation.parse("mmcece_test:solver_owner_lifecycle");
    private static final int ROUNDS = 3;
    private static final int[][] OFFSETS = { { -1, 0, 1 }, { 1, 0, 1 }, { 0, 1, 1 }, { 0, -1, 1 }, { -1, 1, 1 }, { 1, -1, 1 } };
    private static final String[] HATCHES = { "item_input_bus_normal", "item_output_bus_normal", "fluid_input_hatch_normal",
            "fluid_output_hatch_normal", "energy_input_hatch_normal", "energy_output_hatch_normal" };
    private static ItemSolverMemoryAdmission.Request blocker;
    private static int ordinaryWork = -1;
    private static int factoryWork = -1;
    private static final List<Scenario> SCENARIOS = new ArrayList<>();

    private SolverOwnerLifecycleGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void restoreBudgetAndReleaseBlocker(ServerLevel level) {
        RecipeLifecycleEvents.remove(OBSERVER);
        SCENARIOS.forEach(Scenario::cleanBlocks);
        SCENARIOS.clear();
        if (blocker != null) {
            blocker.close();
            blocker = null;
        }
        if (ordinaryWork >= 0) {
            MachineConfig.RECIPE_OUTPUT_WORK.set(ordinaryWork);
            ordinaryWork = -1;
        }
        if (factoryWork >= 0) {
            MachineConfig.FACTORY_SEARCH_WORK.set(factoryWork);
            factoryWork = -1;
        }
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 7200)
    public static void registeredOwnersCancelWaitingAndActiveSearchesOnTheirRealLifecycle(GameTestHelper helper) {
        helper.assertTrue(SCENARIOS.isEmpty(), "Run the repeated lifecycle namespace in isolation");
        var baseline = registryCounts(helper.getLevel());
        var sequence = helper.startSequence();
        for (int round = 0; round < ROUNDS; round++) {
            int index = round;
            sequence.thenExecute(() -> {
                SCENARIOS.forEach(Scenario::detached);
                helper.assertTrue(
                        registryCounts(helper.getLevel()).equals(baseline),
                        "Every new cycle must begin at the original registry counts");
                SCENARIOS.add(new Scenario(helper, index, baseline));
            }).thenWaitUntil(() -> SCENARIOS.get(index).registered())
                    .thenExecute(() -> SCENARIOS.get(index).saturateAndReleaseOrdinary())
                    .thenWaitUntil(() -> SCENARIOS.get(index).ordinaryWaiting())
                    .thenExecute(() -> SCENARIOS.get(index).releaseFactory())
                    .thenWaitUntil(() -> SCENARIOS.get(index).bothWaiting())
                    .thenExecute(() -> SCENARIOS.get(index).replaceFactorySearch())
                    .thenWaitUntil(() -> SCENARIOS.get(index).bothWaiting())
                    .thenExecute(() -> SCENARIOS.get(index).unloadOrdinary())
                    .thenExecute(() -> SCENARIOS.get(index).releasePool())
                    .thenWaitUntil(() -> SCENARIOS.get(index).factoryAdmitted())
                    .thenExecute(() -> SCENARIOS.get(index).removeFactory())
                    .thenExecuteAfter(8, () -> SCENARIOS.get(index).stillReleased())
                    .thenExecute(() -> SCENARIOS.get(index).cleanBlocks())
                    .thenWaitUntil(() -> SCENARIOS.get(index).registryReleased());
        }
        sequence.thenExecute(() -> {
            SCENARIOS.forEach(Scenario::detached);
            helper.assertValueEqual(SCENARIOS.size(), ROUNDS, "Complete all equal-load cycles in the same JVM");
            ModularMachine.LOGGER.info(
                    "MMCE_OWNER_LIFECYCLE_RESULT rounds={} owners={} retainedClosedSearches={} retainedClosedRequests={} registryBaseline={} registryFinal={} heapLeakProof=false",
                    ROUNDS,
                    ROUNDS * 2,
                    SCENARIOS.stream().flatMap(scenario -> scenario.retained.stream()).map(Retained::search).distinct().count(),
                    SCENARIOS.stream().flatMap(scenario -> scenario.retained.stream()).map(Retained::request).distinct().count(),
                    baseline,
                    registryCounts(helper.getLevel()));
        }).thenSucceed();
    }

    private static Object field(Object target, String name) {
        if (target == null) {
            return null;
        }
        try {
            var type = target instanceof Class<?> staticType ? staticType : target.getClass();
            var field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(target instanceof Class<?> ? null : target);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Read current lifecycle ownership field " + name, failure);
        }
    }

    private static Map<?, ?> map(Object target, String name) {
        return (Map<?, ?>) field(target, name);
    }

    private static int indexedReferences(Object state, String name) {
        return map(state, name).values().stream().mapToInt(value -> ((Collection<?>) value).size()).sum();
    }

    private static ServerCallbackRegistry<?> observers() {
        return (ServerCallbackRegistry<?>) field(RecipeLifecyclePublisher.class, "HANDLERS");
    }

    private static ItemSolverMemoryAdmission.Request requestOf(Object search) {
        for (int depth = 0; search != null && depth < 4; depth++) {
            var grouped = field(search, "groupSearch");
            if (grouped == null) {
                var selectedInputs = field(search, "selectedInputs");
                var reservations = field(selectedInputs, "reservations");
                var cursor = field(reservations, "ordinary");
                var solver = field(cursor, "solver");
                return (ItemSolverMemoryAdmission.Request) field(solver, "memory");
            }
            search = grouped;
        }
        if (search != null) {
            throw new IllegalStateException("Lifecycle fixture exceeded its known grouped-search chain");
        }
        return null;
    }

    private record Retained(Object search, ItemSolverMemoryAdmission.Request request) {}

    private static Map<String, Integer> registryCounts(ServerLevel level) {
        var result = new LinkedHashMap<String, Integer>();
        var state = map(StructureService.class, "LEVELS").get(level);
        for (var name : List.of("anchors", "scriptCleanup")) {
            result.put(name, state == null ? 0 : map(state, name).size());
        }
        for (var name : List.of("sections", "chunks", "dynamicSections", "dynamicChunks")) {
            result.put(name, state == null ? 0 : indexedReferences(state, name));
        }
        for (var name : List.of("queue", "ready")) {
            result.put(name, state == null ? 0 : ((Collection<?>) field(state, name)).size());
        }
        result.put("patternOwners", map(PatternProductionService.class, "OWNERS").size());
        result.put("tickOwners", map(TickOutputWork.class, "OWNERS").size());
        result.put("observers", observers().snapshot().size());
        result.put(
                "deliveries",
                map(RecipeLifecyclePublisher.class, "DELIVERIES").values().stream()
                        .mapToInt(value -> ((Collection<?>) value).size()).sum());
        result.put("active", (Integer) field(ItemSolverMemoryAdmission.SHARED, "active"));
        result.put("cached", ((Collection<?>) field(ItemSolverMemoryAdmission.SHARED, "cached")).size());
        result.put("waiting", ItemSolverMemoryAdmission.SHARED.waitingCount());
        return Map.copyOf(result);
    }

    private static final class Scenario {

        private final GameTestHelper helper;
        private final ServerLevel level;
        private final BlockPos ordinaryPosition;
        private final BlockPos factoryPosition;
        private final MachineControllerBlockEntity ordinary;
        private final FactoryControllerBlockEntity factory;
        private final MachineHatchBlockEntity ordinaryInput;
        private final MachineHatchBlockEntity factoryInput;
        private final int round;
        private final Map<String, Integer> baseline;
        private Object ordinarySearch;
        private Object factorySearch;
        private Object replacedFactorySearch;
        private ItemSolverMemoryAdmission.Request ordinaryRequest;
        private ItemSolverMemoryAdmission.Request factoryRequest;
        private ItemSolverMemoryAdmission.Request replacedFactoryRequest;
        private final List<Retained> retained = new ArrayList<>();
        private int notifications;
        private long admittedBytes;
        private long lastWaitingDiagnostic = Long.MIN_VALUE;

        private Scenario(GameTestHelper helper, int round, Map<String, Integer> baseline) {
            this.helper = helper;
            this.round = round;
            this.baseline = baseline;
            level = helper.getLevel();
            ordinaryPosition = helper.absolutePos(new BlockPos(4, 5, 5));
            factoryPosition = helper.absolutePos(new BlockPos(11, 5, 5));
            build(ordinaryPosition, false);
            build(factoryPosition, true);
            ordinary = (MachineControllerBlockEntity) level.getBlockEntity(ordinaryPosition);
            factory = (FactoryControllerBlockEntity) level.getBlockEntity(factoryPosition);
            ordinary.bindMachine(MACHINE);
            factory.bindMachine(MACHINE);
            factory.threadConfiguration().replaceThreads(
                    List.of(
                            new FactoryThreadState(
                                    THREAD,
                                    MACHINE,
                                    RECIPE,
                                    false,
                                    0,
                                    1,
                                    0,
                                    FactoryThreadState.State.IDLE,
                                    FactoryThreadState.Reason.NONE,
                                    0,
                                    UpgradeSnapshot.identity(0))));
            ordinaryInput = (MachineHatchBlockEntity) level.getBlockEntity(ordinaryPosition.offset(-1, 0, 1));
            factoryInput = (MachineHatchBlockEntity) level.getBlockEntity(factoryPosition.offset(-1, 0, 1));
            ordinaryInput.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 2));
            factoryInput.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 2));
            RecipeLifecycleEvents.register(
                    OBSERVER,
                    EnumSet.of(
                            RecipeLifecycleEvents.Type.STARTED,
                            RecipeLifecycleEvents.Type.TICK,
                            RecipeLifecycleEvents.Type.FINISHED),
                    event -> {
                        if (event.controllerPosition().equals(ordinaryPosition) || event.controllerPosition().equals(factoryPosition)) {
                            notifications++;
                        }
                    });
            helper.assertValueEqual(
                    observers().snapshot().size(),
                    baseline.get("observers") + 1,
                    "Each cycle must install one real observer that captures its current owner scenario");
        }

        private void build(BlockPos origin, boolean integrated) {
            level.setBlockAndUpdate(
                    origin,
                    integrated ? FactoryControllerBlock.withOrientation(
                            MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                            MachineOrientation.IDENTITY) :
                            MachineControllerBlock.withOrientation(
                                    MachineRegistries.CONTROLLER.get().defaultBlockState(),
                                    MachineOrientation.IDENTITY));
            level.setBlockAndUpdate(
                    origin.below(),
                    Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.CEILING)
                            .setValue(LeverBlock.POWERED, true));
            helper.assertValueEqual(
                    level.getDirectSignalTo(origin),
                    15,
                    "Each owner must be strongly paused during lifecycle setup");
            for (int index = 0; index < OFFSETS.length; index++) {
                level.setBlockAndUpdate(
                        origin.offset(OFFSETS[index][0], OFFSETS[index][1], OFFSETS[index][2]),
                        MachineRegistries.HATCHES.get(HATCHES[index]).get().defaultBlockState());
            }
        }

        private void registered() {
            for (int visit = 0; visit < 20 && (!ordinary.canCommitStructure() || !factory.canCommitStructure()); visit++) {
                StructureService.advance(level, 512, 64, 50_000_000L);
            }
            helper.assertTrue(
                    ordinary.canCommitStructure() && factory.canCommitStructure(),
                    "Both real controllers must own confirmed structure registrations before searching");
            helper.assertTrue(
                    MachineRecipeService.catalogFor(ordinary).orElseThrow().recipes().candidate(RECIPE.toString()).isPresent() && MachineRecipeService.catalogFor(factory).orElseThrow().recipes().candidate(RECIPE.toString())
                            .isPresent(),
                    "Both owners must use the actually published native recipe catalog");
        }

        private void saturateAndReleaseOrdinary() {
            helper.assertTrue(
                    ItemSolverMemoryAdmission.SHARED.reservedBytes() == 0 && ItemSolverMemoryAdmission.SHARED.waitingCount() == 0,
                    "Run the lifecycle namespace in isolation so shared-pool ownership is unambiguous");
            if (ordinaryWork < 0) {
                ordinaryWork = MachineConfig.RECIPE_OUTPUT_WORK.get();
                factoryWork = MachineConfig.FACTORY_SEARCH_WORK.get();
            }
            MachineConfig.RECIPE_OUTPUT_WORK.set(1);
            MachineConfig.FACTORY_SEARCH_WORK.set(1);
            blocker = ItemSolverMemoryAdmission.SHARED.request(ItemSolverMemoryAdmission.SHARED_BYTES, () -> {});
            helper.assertTrue(blocker.acquire(), "The controlled blocker must occupy the unchanged production pool");
            level.setBlockAndUpdate(ordinaryPosition.below(), Blocks.AIR.defaultBlockState());
            helper.assertValueEqual(
                    level.getDirectSignalTo(ordinaryPosition),
                    0,
                    "Release only the ordinary owner's strong production gate");
        }

        private void ordinaryWaiting() {
            untouched();
            helper.assertTrue(
                    map(field(factory, "searchCoordinator"), "searches").isEmpty(),
                    "The disabled factory thread must not own an early search while only the ordinary owner is released");
            String diagnostic = waitingDiagnostic();
            helper.assertTrue(
                    ItemSolverMemoryAdmission.SHARED.waitingCount() == 1,
                    "The ordinary owner's actual ticker has not queued its retained search solver: " + diagnostic);
            helper.assertValueEqual(
                    ItemSolverMemoryAdmission.SHARED.reservedBytes(),
                    ItemSolverMemoryAdmission.SHARED_BYTES,
                    "A waiting real search must not acquire an item graph");
            ordinarySearch = field(field(ordinary, "recipeSearch"), "recipeSearch");
            ordinaryRequest = requestOf(ordinarySearch);
            remember(ordinarySearch, ordinaryRequest);
            waiting("ordinary", ordinarySearch, ordinaryRequest);
        }

        private void releaseFactory() {
            level.setBlockAndUpdate(factoryPosition.below(), Blocks.AIR.defaultBlockState());
            helper.assertValueEqual(
                    level.getDirectSignalTo(factoryPosition),
                    0,
                    "Release the factory owner's strong production gate");
            // Factory threads use their explicit enabled flag, not the ordinary
            // controller's strong-redstone production gate.
            factory.threadConfiguration().replaceThreads(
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
        }

        private String waitingDiagnostic() {
            var coordinator = field(ordinary, "recipeSearch");
            var search = field(coordinator, "recipeSearch");
            var leaf = search;
            for (int depth = 0; leaf != null && depth < 4; depth++) {
                var grouped = field(leaf, "groupSearch");
                if (grouped == null) {
                    break;
                }
                leaf = grouped;
            }
            var request = requestOf(search);
            String diagnostic = "round=" + round + ", tick=" + level.getGameTime() + ", signal=" + level
                    .getDirectSignalTo(ordinaryPosition) + ", commit=" +
                    ordinary
                            .canCommitProduction() +
                    ", structure=" + ordinary.structureRegistration().verifier
                            .state() +
                    ", status=" + ordinary.recipeRunStatus() + ", failure=" + field(
                            coordinator,
                            "lastRecipeFailure") +
                    ", retry=" + field(coordinator, "recipeRetryAfter") + ", search=" + System
                            .identityHashCode(
                                    search) +
                    ", bootstrap=" + field(leaf, "bootstrapComplete") + ", screening=" + field(
                            leaf,
                            "screeningCursor") +
                    ", selectedInputs=" + System
                            .identityHashCode(field(leaf, "selectedInputs")) +
                    ", requestState=" + field(
                            request,
                            "state") +
                    ", poolWaiting=" + ItemSolverMemoryAdmission.SHARED
                            .waitingCount() +
                    ", poolBytes=" + ItemSolverMemoryAdmission.SHARED
                            .reservedBytes();
            if (lastWaitingDiagnostic == Long.MIN_VALUE || level.getGameTime() - lastWaitingDiagnostic >= 200) {
                ModularMachine.LOGGER.info("MMCE_OWNER_LIFECYCLE_WAIT {}", diagnostic);
                lastWaitingDiagnostic = level.getGameTime();
            }
            return diagnostic;
        }

        private void bothWaiting() {
            untouched();
            helper.assertTrue(
                    ItemSolverMemoryAdmission.SHARED.waitingCount() == 2,
                    "The factory's real locked-thread ticker must queue behind the ordinary search");
            helper.assertValueEqual(
                    ItemSolverMemoryAdmission.SHARED.reservedBytes(),
                    ItemSolverMemoryAdmission.SHARED_BYTES,
                    "Both waiting owner searches must leave the blocker as the sole reservation");
            // Building the other structure can legitimately replace the first search.
            // Follow each current owner's solver; queue order cannot identify its owner.
            ordinarySearch = field(field(ordinary, "recipeSearch"), "recipeSearch");
            ordinaryRequest = requestOf(ordinarySearch);
            remember(ordinarySearch, ordinaryRequest);
            waiting("ordinary while both queued", ordinarySearch, ordinaryRequest);
            var attempt = map(field(factory, "searchCoordinator"), "searches").get(THREAD);
            factorySearch = attempt == null ? null : field(attempt, "search");
            factoryRequest = requestOf(factorySearch);
            remember(factorySearch, factoryRequest);
            waiting("factory", factorySearch, factoryRequest);
            helper.assertTrue(
                    factorySearch != null && factorySearch != replacedFactorySearch && factoryRequest != replacedFactoryRequest,
                    "Every real factory replacement must own a new search and request rather than revive the previous generation");
            helper.assertTrue(
                    map(PatternProductionService.class, "OWNERS").containsKey(ordinary) && map(PatternProductionService.class, "OWNERS").containsKey(factory),
                    "Both live searches must actually enroll their owner-scoped catalog observations before testing teardown");
        }

        private void replaceFactorySearch() {
            replacedFactorySearch = factorySearch;
            replacedFactoryRequest = factoryRequest;
            factory.threadConfiguration().replaceThreads(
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
            closed("replace factory configuration", replacedFactorySearch, replacedFactoryRequest);
            helper.assertValueEqual(
                    ItemSolverMemoryAdmission.SHARED.waitingCount(),
                    1,
                    "Replacing actual factory configuration must remove only its old request while retaining the ordinary waiter");
        }

        private void unloadOrdinary() {
            ordinary.onChunkUnloaded();
            helper.assertValueEqual(
                    ItemSolverMemoryAdmission.SHARED.waitingCount(),
                    1,
                    "Ordinary chunk-unload registration teardown must close its search request");
            level.removeBlock(ordinaryPosition, false);
            ordinary.onChunkUnloaded();
            ordinary.setRemoved();
            closed("unload ordinary", ordinarySearch, ordinaryRequest);
            helper.assertValueEqual(
                    ItemSolverMemoryAdmission.SHARED.waitingCount(),
                    1,
                    "Repeated ordinary cleanup cannot remove the factory's queued request");
            helper.assertValueEqual(
                    ItemSolverMemoryAdmission.SHARED.reservedBytes(),
                    ItemSolverMemoryAdmission.SHARED_BYTES,
                    "Ordinary teardown cannot close another owner's active reservation");
        }

        private void releasePool() {
            blocker.close();
            blocker = null;
            helper.assertValueEqual(
                    ItemSolverMemoryAdmission.SHARED.reservedBytes(),
                    0L,
                    "Release the controlled blocker once");
            helper.assertValueEqual(
                    ItemSolverMemoryAdmission.SHARED.waitingCount(),
                    1,
                    "The factory's original request must remain queued");
        }

        private void factoryAdmitted() {
            untouched();
            admittedBytes = ItemSolverMemoryAdmission.SHARED.reservedBytes();
            helper.assertTrue(
                    admittedBytes > 0 && admittedBytes < ItemSolverMemoryAdmission.SHARED_BYTES && ItemSolverMemoryAdmission.SHARED.waitingCount() == 0,
                    "The surviving real factory search has not resumed with its actual admitted working set");
        }

        private void removeFactory() {
            level.removeBlock(factoryPosition, false);
            helper.assertTrue(factory.isRemoved(), "Removing the real factory block must invoke its lifecycle");
            factory.onChunkUnloaded();
            factory.setRemoved();
            stillReleased();
        }

        private void untouched() {
            helper.assertTrue(
                    ordinary.runningRecipe().isEmpty() && factory.run(THREAD).isEmpty() && notifications == 0,
                    "Memory waiting and partial graph work cannot install a paid run");
            helper.assertTrue(
                    ordinaryInput.resources().inventory().getStackInSlot(0).is(Items.DIRT) && ordinaryInput.resources().inventory().getStackInSlot(0).getCount() == 2 && factoryInput.resources().inventory().getStackInSlot(0).is(Items.DIRT) && factoryInput.resources().inventory().getStackInSlot(0).getCount() == 2,
                    "Memory admission and owner cancellation cannot debit either actual input bus");
        }

        private void stillReleased() {
            untouched();
            helper.assertTrue(
                    admittedBytes > 0 && ItemSolverMemoryAdmission.SHARED.reservedBytes() == 0 && ItemSolverMemoryAdmission.SHARED.waitingCount() == 0,
                    "Factory teardown must close its admitted graph and leave no permit or waiter after repeated cleanup");
            detached();
        }

        private void remember(Object search, ItemSolverMemoryAdmission.Request request) {
            helper.assertTrue(
                    search != null && request != null,
                    "Capture an actual owner-to-solver request chain in round " + round);
            if (retained.stream().noneMatch(previous -> previous.search() == search && previous.request() == request)) {
                retained.add(new Retained(search, request));
            }
        }

        private void waiting(String stage, Object search, ItemSolverMemoryAdmission.Request request) {
            helper.assertTrue(
                    search != null && !(Boolean) field(search, "closed") && request != null && field(request, "state").toString().equals("WAITING") && ((Collection<?>) field(ItemSolverMemoryAdmission.SHARED, "waiting")).stream()
                            .anyMatch(value -> value == request),
                    "The exact current owner's solver request must be waiting: stage=" + stage + ", round=" + round);
        }

        private void closed(String stage, Object search, ItemSolverMemoryAdmission.Request request) {
            boolean searchClosed = search != null && (Boolean) field(search, "closed");
            String state = request == null ? "null" : field(request, "state").toString();
            boolean queued = ((Collection<?>) field(ItemSolverMemoryAdmission.SHARED, "waiting")).stream()
                    .anyMatch(value -> value == request);
            boolean cached = ((Collection<?>) field(ItemSolverMemoryAdmission.SHARED, "cached")).stream()
                    .anyMatch(value -> value == request);
            helper.assertTrue(
                    searchClosed && state.equals("CLOSED") && !queued && !cached,
                    "Old search/request identities must be closed and absent from both shared strong-reference collections: round=" + round + ", stage=" + stage + ", searchClosed=" + searchClosed + ", requestState=" + state + ", queuedByIdentity=" + queued + ", cachedByIdentity=" + cached + ", searchIdentity=" + System
                            .identityHashCode(search) + ", requestIdentity=" + System.identityHashCode(request));
        }

        private void detached() {
            closed("retired ordinary", ordinarySearch, ordinaryRequest);
            closed("retired replaced factory", replacedFactorySearch, replacedFactoryRequest);
            closed("retired factory", factorySearch, factoryRequest);
            retained.forEach(previous -> closed("every observed retired generation", previous.search(), previous.request()));
            helper.assertTrue(
                    field(field(ordinary, "recipeSearch"), "recipeSearch") == null && field(field(ordinary, "recipeSearch"), "preparedRecipe") == null && map(field(factory, "searchCoordinator"), "searches").isEmpty() && map(field(factory, "searchCoordinator"), "lockedRestarts").isEmpty() && ordinary.structureRegistration() == null && factory.structureRegistration() == null,
                    "Old controllers must detach current search, prepared plan, locked restart and structure references after teardown in round " + round);
            for (var type : List.of(PatternProductionService.class, TickOutputWork.class)) {
                var owners = map(type, "OWNERS");
                helper.assertTrue(
                        !owners.containsKey(ordinary) && !owners.containsKey(factory),
                        "Owner-scoped registry must explicitly forget both old identities in round " + round + ": " + type
                                .getSimpleName());
            }
            helper.assertTrue(
                    !RecipeLifecyclePublisher.isDispatching(ordinary) && !RecipeLifecyclePublisher.isDispatching(factory),
                    "No active event dispatch may retain a removed owner");
        }

        private void cleanBlocks() {
            RecipeLifecycleEvents.remove(OBSERVER);
            for (var origin : List.of(ordinaryPosition, factoryPosition)) {
                level.removeBlock(origin, false);
                level.removeBlock(origin.below(), false);
                for (var offset : OFFSETS) {
                    var position = origin.offset(offset[0], offset[1], offset[2]);
                    if (level.getBlockEntity(position) instanceof MachineHatchBlockEntity hatch) {
                        for (int slot = 0; slot < hatch.resources().inventory().getSlots(); slot++) {
                            hatch.resources().inventory().setStackInSlot(slot, ItemStack.EMPTY);
                        }
                    }
                    level.removeBlock(position, false);
                }
            }
        }

        private void registryReleased() {
            StructureService.advance(level, 1024, 128, 50_000_000L);
            detached();
            var actual = registryCounts(level);
            helper.assertTrue(
                    retained.size() >= 3,
                    "Each round must retain the ordinary, replaced factory and final factory solver generations");
            helper.assertTrue(
                    actual.equals(baseline),
                    "Every cycle must restore structure subscriptions, queues, owner registries, observer tables and pool counters: round=" + round + ", expected=" + baseline + ", actual=" + actual);
            helper.assertTrue(
                    observers().find(OBSERVER) == null && map(RecipeLifecyclePublisher.class, "DELIVERIES").values().stream()
                            .flatMap(value -> ((Collection<?>) value).stream())
                            .noneMatch(value -> ((Map.Entry<?, ?>) value).getKey().equals(OBSERVER)),
                    "Removing the round observer must clear both callback registry and cached delivery references");
            ModularMachine.LOGGER.info(
                    "MMCE_OWNER_LIFECYCLE_CYCLE round={} counts={} retainedOwnerSolverPairs={} closed=true",
                    round,
                    actual,
                    retained.size());
        }
    }
}
