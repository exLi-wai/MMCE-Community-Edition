package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.blockentity.thaumaturge.EssentiaComponent;
import com.lw.modularmachine.blockentity.thaumaturge.PipeEssentiaHatch;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchInvalidation;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.features.IPlayerRegistry;
import appeng.api.networking.GridHelper;
import appeng.api.networking.IGridNode;
import appeng.api.networking.IInWorldGridNodeHost;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import appeng.blockentity.networking.CreativeEnergyCellBlockEntity;
import appeng.core.definitions.AEBlocks;
import com.mojang.authlib.GameProfile;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Real provider publication and keyed replenishment cannot starve immediately
 * payable work.
 */
@GameTestHolder("mmcece_waiting_queue_acceptance")
@PrefixGameTestTemplate(false)
public final class WaitingQueueAcceptanceGameTests {

    private static final String BATCH = "waiting_queue_acceptance";
    private static final List<Scenario> SCENARIOS = new ArrayList<>();
    private static final ResourceLocation AER = ResourceLocation.parse("thaumaturge:aer");
    private static final ResourceLocation IGNIS = ResourceLocation.parse("thaumaturge:ignis");
    private static final ResourceLocation TERRA = ResourceLocation.parse("thaumaturge:terra");

    private WaitingQueueAcceptanceGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void cleanup(ServerLevel level) {
        SCENARIOS.forEach(Scenario::cleanup);
        SCENARIOS.clear();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 1200)
    public static void real_provider_three_publications_and_low_budget_ready_work_finish_without_delivery(GameTestHelper helper) {
        helper.assertTrue(Mods.AE2.isLoaded(), "Requires the real AE provider and crafting grid");
        var scenario = new ProviderScenario(helper);
        helper.startSequence().thenWaitUntil(scenario::ready).thenExecute(scenario::connect)
                .thenWaitUntil(scenario::networkReady).thenExecute(scenario::begin).thenWaitUntil(scenario::select)
                .thenExecute(scenario::start).thenWaitUntil(scenario::finished).thenWaitUntil(scenario::published)
                .thenExecuteAfter(8, scenario::finished).thenSucceed();
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 1200)
    public static void keyed_waiters_publish_once_without_starving_stock_and_resume_after_real_delivery(GameTestHelper helper) {
        helper.assertTrue(Mods.THAUMATURGE.isLoaded(), "Requires actual essentia hatches and conduit transfers");
        var scenario = new KeyedScenario(helper);
        helper.startSequence().thenWaitUntil(scenario::ready).thenExecute(scenario::begin).thenWaitUntil(scenario::select)
                .thenExecute(scenario::start).thenWaitUntil(scenario::finished).thenExecute(scenario::beginWaiters)
                .thenWaitUntil(scenario::publishWaiters).thenExecute(scenario::repeatWaiters)
                .thenWaitUntil(scenario::publishWaiters).thenExecuteAfter(5, scenario::waiting).thenExecute(scenario::supply)
                .thenWaitUntil(scenario::allFinished).thenExecuteAfter(20, scenario::allFinished).thenSucceed();
    }

    private abstract static class Scenario {

        protected final GameTestHelper helper;
        protected final BlockPos origin;
        protected final MachineControllerBlockEntity controller;
        protected final MachineHatchBlockEntity input;
        protected final MachineHatchBlockEntity output;
        protected final List<BlockPos> positions = new ArrayList<>();
        protected final String prefix;
        protected RecipeSearch search;
        protected RecipeStartPlan selected;
        protected int slices;
        protected long startedAt;
        protected int invalidations;
        protected String firstInvalidation;

        private Scenario(GameTestHelper helper, boolean keyed) {
            this.helper = helper;
            prefix = keyed ? "test_keyed_queue_" : "test_provider_queue_";
            origin = new BlockPos(keyed ? 56136 : 56008, 80, 56008);
            var level = helper.getLevel();
            level.setChunkForced(origin.getX() >> 4, origin.getZ() >> 4, true);
            for (var position : List.of(
                    origin,
                    origin.below(),
                    origin.below(2),
                    origin.offset(-1, 0, 1),
                    origin.offset(1, 0, 1),
                    origin.south(),
                    origin.offset(-2, 0, 1),
                    origin.offset(-2, 0, 0),
                    origin.offset(4, 0, 4))) {
                level.removeBlock(position, false);
            }
            place(origin, MachineRegistries.CONTROLLER.get().defaultBlockState());
            level.setBlockAndUpdate(
                    origin,
                    MachineControllerBlock.withOrientation(level.getBlockState(origin), MachineOrientation.IDENTITY));
            controller = (MachineControllerBlockEntity) level.getBlockEntity(origin);
            pause();
            input = hatch(origin.offset(-1, 0, 1), "item_input_bus_normal");
            output = hatch(origin.offset(1, 0, 1), "item_output_bus_normal");
            controller.bindMachine(id(keyed ? "test_keyed_waiting_queue" : "test_provider_waiting_queue"));
            SCENARIOS.add(this);
        }

        protected void ready() {
            StructureService.advance(helper.getLevel(), 1024, 128, 50_000_000L);
            helper.assertTrue(
                    controller.canCommitStructure() && MachineRecipeService.catalogFor(controller)
                            .filter(c -> c.definition(id("mmcece/" + prefix + "ready").toString()) != null).isPresent(),
                    "Wait for the actual confirmed owner and three native candidates");
        }

        protected void begin() {
            withCallerPausedBetweenTicks(this::beginSearch);
        }

        private void beginSearch() {
            input.resources().inventory().setStackInSlot(
                    0,
                    new ItemStack(prefix.contains("keyed") ? Items.PAPER : Items.DIRT, prefix.contains("keyed") ? 3 : 1));
            helper.assertTrue(
                    helper.getLevel().getDirectSignalTo(origin) == 0,
                    "The independent search needs live production authority inside its synchronous manual slice");
            search = RecipeSearch.begin(controller).orElseThrow();
            selected = null;
            startedAt = helper.getLevel().getGameTime();
        }

        protected void select() {
            withCallerPausedBetweenTicks(this::advanceSelection);
        }

        private void advanceSelection() {
            helper.assertTrue(
                    helper.getLevel().getDirectSignalTo(origin) == 0,
                    "The independent search needs valid current production authority during its bounded visit");
            helper.assertTrue(controller.runningRecipe().isEmpty(), "A computation or supply promise must not install a run");
            helper.assertTrue(
                    count(Items.REDSTONE) == 0 && count(Items.DIAMOND) == 0 && count(Items.EMERALD) == 0,
                    "The paused actual ticker must not finish a recipe before the independently selected plan is explicitly started");
            if (search == null) {
                search = RecipeSearch.begin(controller).orElse(null);
                helper.assertTrue(
                        search != null,
                        "Wait for a current replacement search after the initial structure notification");
            }
            RecipeSearch.Result result;
            try {
                result = search.advance(16);
            } catch (RecipeSearchInvalidation stale) {
                search.close();
                search = null;
                invalidated(stale);
                helper.assertTrue(false, "The real caller discards this stale proof and retries on the next tick: " + stale);
                return;
            }
            slices++;
            helper.assertTrue(
                    result.workUsed() <= 16,
                    "Every candidate, resource and pattern subcursor shares the owner16-work slice");
            if (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
                helper.assertTrue(selected == null, "Budget exhaustion is computation pending and exposes no start authority");
            }
            helper.assertTrue(
                    result.status() == RecipePlanner.Status.SELECTED,
                    "The16-work owner search is still computing: status=" + result
                            .status() + ", slices=" + slices + ", totalWork=" + search.totalWork() + ", inputs=" + input.saveWithoutMetadata(helper.getLevel().registryAccess()) + ", missingRole=" +
                            search
                                    .missingResource() +
                            ", contextCurrent=" + search.dependenciesCurrent());
            selected = result.plan().orElseThrow();
            helper.assertTrue(
                    slices > 1 && selected.recipe().id().equals(id("mmcece/" + prefix + "ready").toString()),
                    "Two higher-ranked absent candidates cannot starve the actually stocked recipe");
            helper.assertTrue(
                    helper.getLevel().getGameTime() - startedAt < 300,
                    "Finite candidate queue must finish within300ticks");
        }

        protected void start() {
            helper.getLevel().removeBlock(origin.below(), false);
            helper.assertTrue(
                    AtomicRecipeStarter.start(selected, 1_000_000).committed(),
                    "Commit the selected current-stock recipe through the real starter");
            search.close();
            search = null;
        }

        protected void invalidated(RecipeSearchInvalidation stale) {
            invalidations++;
            if (firstInvalidation == null) {
                firstInvalidation = stale.toString();
                ModularMachine.LOGGER
                        .info("Waiting queue acceptance first invalidation owner={} {}", origin, firstInvalidation);
            }
            helper.assertTrue(
                    invalidations <= 8,
                    "Finite fixture initialization cannot retry indefinitely: invalidations=" + invalidations + ", first=" + firstInvalidation + ", latest=" + stale);
        }

        protected void finished() {
            helper.assertTrue(
                    controller.runningRecipe().isEmpty() && count(Items.REDSTONE) == 1 && count(Items.DIAMOND) == 0 && count(Items.EMERALD) == 0,
                    "Exactly one stocked recipe must finish while absent candidates remain unstarted");
        }

        protected int count(Item item) {
            int count = 0;
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                var stack = output.resources().inventory().getStackInSlot(slot);
                count += stack.is(item) ? stack.getCount() : 0;
            }
            return count;
        }

        protected void pause() {
            place(origin.below(2), Blocks.STONE.defaultBlockState());
            place(
                    origin.below(),
                    Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.CEILING)
                            .setValue(LeverBlock.FACING, Direction.NORTH).setValue(LeverBlock.POWERED, true));
        }

        protected void withCallerPausedBetweenTicks(Runnable visit) {
            helper.assertValueEqual(
                    helper.getLevel().getDirectSignalTo(origin),
                    15,
                    "The real block ticker must remain strongly paused between manual search visits");
            helper.getLevel().removeBlock(origin.below(), false);
            try {
                visit.run();
            } finally {
                pause();
            }
        }

        protected void place(BlockPos position, BlockState state) {
            helper.getLevel().setBlockAndUpdate(position, state);
            positions.add(position);
        }

        protected MachineHatchBlockEntity hatch(BlockPos position, String hatch) {
            place(position, MachineRegistries.HATCHES.get(hatch).get().defaultBlockState());
            return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(position);
        }

        protected void cleanup() {
            if (search != null) {
                search.close();
            }
            PatternProductionService.invalidate(controller);
            positions.forEach(position -> helper.getLevel().removeBlock(position, false));
            helper.getLevel().setChunkForced(origin.getX() >> 4, origin.getZ() >> 4, false);
        }
    }

    private static final class ProviderScenario extends Scenario {

        private final PatternProviderBlockEntity provider;
        private final CreativeEnergyCellBlockEntity power;
        private final List<AEItemKey> outputs = List
                .of(AEItemKey.of(Items.DIAMOND), AEItemKey.of(Items.EMERALD), AEItemKey.of(Items.REDSTONE));

        private ProviderScenario(GameTestHelper helper) {
            super(helper, false);
            place(origin.south(), MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
            provider = (PatternProviderBlockEntity) helper.getLevel().getBlockEntity(origin.south());
            place(origin.offset(4, 0, 4), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
            power = (CreativeEnergyCellBlockEntity) helper.getLevel().getBlockEntity(origin.offset(4, 0, 4));
            var player = FakePlayerFactory.get(helper.getLevel(), new GameProfile(new UUID(0, 0xA3AE), "waiting_queue"));
            provider.connection().setOwningPlayer(player);
            power.getMainNode().setOwningPlayerId(IPlayerRegistry.getPlayerId(player));
            var inputs = List.of(Items.IRON_INGOT, Items.GOLD_INGOT, Items.DIRT);
            for (int slot = 0; slot < inputs.size(); slot++) {
                provider.patternInventory().setStackInSlot(
                        slot,
                        PatternDetailsHelper.encodeProcessingPattern(
                                List.of(new GenericStack(AEItemKey.of(inputs.get(slot)), 1)),
                                List.of(new GenericStack(outputs.get(slot), 1))));
            }
        }

        @Override
        protected void ready() {
            super.ready();
            helper.assertTrue(
                    node() != null && power.getMainNode().getNode() != null,
                    "Wait for the actual provider and power nodes");
        }

        private IGridNode node() {
            return ((IInWorldGridNodeHost) provider.connection()).getGridNode(Direction.UP);
        }

        private void connect() {
            GridHelper.createConnection(node(), power.getMainNode().getNode());
        }

        private void networkReady() {
            helper.assertTrue(
                    node().getGrid().getEnergyService().isNetworkPowered() && provider.connection().active(),
                    "The real AE provider must have active power and a channel");
            PatternProductionService.observe(controller);
        }

        private void published() {
            for (var output : outputs) {
                helper.assertTrue(
                        node().getGrid().getCraftingService().isCraftable(output),
                        "The shared one-work publication queue must publish all three actual patterns, including two with no stock");
            }
            helper.assertTrue(
                    provider.independentItems().getStackInSlot(0).isEmpty() && provider.independentItems().getStackInSlot(1).isEmpty() && provider.state().containers().stream()
                            .allMatch(view -> view.resources().unowned().isEmpty() && view.resources().receipts().isEmpty()),
                    "Publishing empty processing declarations cannot invent inputs, CPU shares or reservations");
        }
    }

    private static final class KeyedScenario extends Scenario {

        private final PipeEssentiaHatch hatch;
        private final PipeEssentiaHatch supply;
        private RecipeSearch firstWaiter;
        private RecipeSearch secondWaiter;
        private boolean firstDone;
        private boolean secondDone;
        private int waiterSlices;

        private KeyedScenario(GameTestHelper helper) {
            super(helper, true);
            var inputPosition = origin.offset(-2, 0, 1);
            place(inputPosition, MachineRegistries.ESSENTIA_INPUT.get().defaultBlockState());
            place(inputPosition.north(), MachineRegistries.ESSENTIA_OUTPUT.get().defaultBlockState());
            hatch = (PipeEssentiaHatch) helper.getLevel().getBlockEntity(inputPosition);
            supply = (PipeEssentiaHatch) helper.getLevel().getBlockEntity(inputPosition.north());
            hatch.request(TERRA, 7, null);
            helper.assertValueEqual(
                    hatch.insert(
                            EssentiaComponent.resolveAspect(helper.getLevel().registryAccess(), TERRA),
                            7,
                            Direction.UP,
                            false),
                    7,
                    "Stock exactly seven actual terra units before searching");
        }

        private void beginWaiters() {
            pause();
            withCallerPausedBetweenTicks(this::beginWaiterSearches);
        }

        private void beginWaiterSearches() {
            firstWaiter = RecipeSearch.begin(controller, Set.of(id("mmcece/" + prefix + "missing_a").toString()))
                    .orElseThrow();
            secondWaiter = RecipeSearch.begin(controller, Set.of(id("mmcece/" + prefix + "missing_b").toString()))
                    .orElseThrow();
            firstDone = false;
            secondDone = false;
        }

        private boolean advanceWaiter(RecipeSearch search) {
            RecipeSearch.Result result;
            try {
                result = search.advance(64);
            } catch (RecipeSearchInvalidation stale) {
                search.close();
                if (search == firstWaiter) {
                    firstWaiter = null;
                } else {
                    secondWaiter = null;
                }
                invalidated(stale);
                return false;
            }
            waiterSlices++;
            helper.assertTrue(
                    result.workUsed() <= 64 && result.plan().isEmpty(),
                    "A supply waiter has only64work and no payable start authority");
            if (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
                return false;
            }
            helper.assertTrue(
                    result.status() == RecipePlanner.Status.NO_MATCH && search.missingResource().isEmpty(),
                    "Issued supply demand differs from computation PENDING and from a physically missing resource role");
            search.close();
            return true;
        }

        private void publishWaiters() {
            withCallerPausedBetweenTicks(this::advanceWaiters);
        }

        private void advanceWaiters() {
            if (!firstDone) {
                if (firstWaiter == null) {
                    firstWaiter = RecipeSearch.begin(controller, Set.of(id("mmcece/" + prefix + "missing_a").toString()))
                            .orElse(null);
                    helper.assertTrue(firstWaiter != null, "Wait for the first current replenishment search");
                }
                firstDone = advanceWaiter(firstWaiter);
            }
            if (!secondDone) {
                if (secondWaiter == null) {
                    secondWaiter = RecipeSearch.begin(controller, Set.of(id("mmcece/" + prefix + "missing_b").toString()))
                            .orElse(null);
                    helper.assertTrue(secondWaiter != null, "Wait for the second current replenishment search");
                }
                secondDone = advanceWaiter(secondWaiter);
            }
            helper
                    .assertTrue(firstDone && secondDone, "Both small-budget request publishers must finish fairly across ticks");
            waiting();
        }

        private void repeatWaiters() {
            beginWaiters();
        }

        private void waiting() {
            helper.assertTrue(
                    waiterSlices > 2 && controller.runningRecipe().isEmpty() && input.resources().inventory().getStackInSlot(0).getCount() == 2 && hatch.available(AER) == 0 && hatch.available(IGNIS) == 0 && hatch.available(TERRA) == 0 && hatch.outstandingRequest(AER, null) == 7 && hatch.outstandingRequest(IGNIS, null) == 7 && count(Items.REDSTONE) == 1 && count(Items.DIAMOND) == 0 && count(Items.EMERALD) == 0,
                    "Two repeated waiting candidates must own exactly7 demand each, zero stock, no run and no item debit");
        }

        private void supply() {
            supply.acquire(AER, 7).resolve(true);
            supply.acquire(IGNIS, 7).resolve(true);
            helper.getLevel().removeBlock(origin.below(), false);
        }

        private void allFinished() {
            helper.assertTrue(
                    controller.runningRecipe().isEmpty() && input.resources().inventory().getStackInSlot(0).isEmpty() && count(Items.REDSTONE) == 1 && count(Items.DIAMOND) == 1 && count(Items.EMERALD) == 1 && hatch.available(AER) == 0 && hatch.available(IGNIS) == 0 && hatch.available(TERRA) == 0 && hatch.outstandingRequest(AER, null) == 0 && hatch.outstandingRequest(IGNIS, null) == 0 && supply.extract(
                            EssentiaComponent.resolveAspect(helper.getLevel().registryAccess(), AER),
                            100,
                            null,
                            true) == 0 && supply.extract(
                                    EssentiaComponent.resolveAspect(helper.getLevel().registryAccess(), IGNIS),
                                    100,
                                    null,
                                    true) == 0,
                    "Real conduit delivery must debit14units and complete both previously waiting recipes exactly once");
        }

        @Override
        protected void cleanup() {
            if (firstWaiter != null) {
                firstWaiter.close();
            }
            if (secondWaiter != null) {
                secondWaiter.close();
            }
            super.cleanup();
        }
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("mmcece", path);
    }
}
