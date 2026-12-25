package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.pattern.PatternProviderState;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.menu.network.PatternProviderMenu;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.fluids.capability.IFluidHandler.FluidAction;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;

import java.util.List;
import java.util.Map;

import static com.lw.modularmachine.machine.component.HatchMenuFixtures.menuSlots;

/** Real AE processing patterns using explicit unowned shares. */
@GameTestHolder("mmcece_i6_mirror_production")
@PrefixGameTestTemplate(false)
public final class PatternSelectionGameTests {

    private enum SearchScenario {
        REPLENISH,
        ORDINARY_BUS,
        INDEPENDENT,
        MISSING_GOLD,
        OTHER_SELECTOR,
        MISSING_WATER,
        FUND_COMPETITOR,
        DUPLICATE_SHARES,
        EXTRA_KEY_COMPETITOR
    }

    private PatternSelectionGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 600)
    public static void replenishedPatternPaysOnceAcrossTicks(GameTestHelper helper) {
        searchWhileReplenishing(helper, SearchScenario.REPLENISH);
    }

    @GameTest(template = "empty16", timeoutTicks = 600)
    public static void ordinaryBusPaysWhileUnrelatedPatternIsReplenished(GameTestHelper helper) {
        searchWhileReplenishing(helper, SearchScenario.ORDINARY_BUS);
    }

    @GameTest(template = "empty16", timeoutTicks = 600)
    public static void independentStoragePaysWhileUnrelatedPatternIsReplenished(GameTestHelper helper) {
        searchWhileReplenishing(helper, SearchScenario.INDEPENDENT);
    }

    @GameTest(template = "empty16", timeoutTicks = 600)
    public static void missingGoldMakesIndependentWaterIrrelevant(GameTestHelper helper) {
        searchWhileReplenishing(helper, SearchScenario.MISSING_GOLD);
    }

    @GameTest(template = "empty16", timeoutTicks = 600)
    public static void otherSelectorIgnoresIndependentWater(GameTestHelper helper) {
        searchWhileReplenishing(helper, SearchScenario.OTHER_SELECTOR);
    }

    @GameTest(template = "empty16", timeoutTicks = 600)
    public static void matchingIndependentWaterRestoresEarlierRank(GameTestHelper helper) {
        searchWhileReplenishing(helper, SearchScenario.MISSING_WATER);
    }

    private static RecipeCatalog waterCatalog(MachineControllerBlockEntity controller, SearchScenario scenario) {
        var machine = controller.structureMachineId();
        var registries = controller.getLevel().registryAccess();
        var water = ResourceLocation.parse("mmcece_test:water");
        var dirt = ResourceLocation.parse("mmcece_test:dirt");
        var higher = MachineRecipeCompiler.compile(
                MachineRecipeBuilder.create(water, machine, 5).priority(10)
                        .itemInput(new ItemStack(scenario == SearchScenario.MISSING_GOLD ? Items.GOLD_INGOT : Items.DIRT), 1)
                        .fluidInput(new FluidStack(Fluids.WATER, 1200), 1, scenario == SearchScenario.OTHER_SELECTOR ? "other" : "")
                        .itemOutput(new ItemStack(Items.STONE), 1).build(registries));
        var lower = MachineRecipeCompiler.compile(
                MachineRecipeBuilder.create(dirt, machine, 5).itemInput(new ItemStack(Items.DIRT), 1)
                        .itemOutput(new ItemStack(Items.REDSTONE), 1).build(registries));
        return RecipeCatalog.fromDefinitions(
                machine,
                List.of(higher.compile(water, registries), lower.compile(dirt, registries)),
                Map.of(water.toString(), higher, dirt.toString(), lower),
                () -> true,
                null,
                List.of(),
                registries);
    }

    @GameTest(template = "empty16", timeoutTicks = 600)
    public static void newlyFundedHigherPriorityShareInvalidatesSelection(GameTestHelper helper) {
        searchWhileReplenishing(helper, SearchScenario.FUND_COMPETITOR);
    }

    @GameTest(template = "empty16", timeoutTicks = 600)
    public static void identicalFundedSharesAlternateReplenishmentAndPayOnlyWinner(GameTestHelper helper) {
        searchWhileReplenishing(helper, SearchScenario.DUPLICATE_SHARES);
    }

    @GameTest(template = "empty16", timeoutTicks = 600)
    public static void fundedShareWithExtraKeyCannotBorrowReplenishmentExemption(GameTestHelper helper) {
        searchWhileReplenishing(helper, SearchScenario.EXTRA_KEY_COMPETITOR);
    }

    @GameTest(template = "empty16")
    public static void independentBundleClickInvalidatesCapturedItems(GameTestHelper helper) {
        var level = helper.getLevel();
        var pos = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(pos, MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
        var provider = (PatternProviderBlockEntity) level.getBlockEntity(pos);
        var player = helper.makeMockPlayer(GameType.SURVIVAL);
        player.setPos(pos.getCenter());
        var menu = new PatternProviderMenu(1, player.getInventory(), provider);
        var bundle = new ItemStack(Items.BUNDLE);
        provider.independentItems().setStackInSlot(0, bundle);
        var source = new PatternInputSource(provider, provider, "", null, null, null);
        helper.assertTrue(source.current(), "Initial independent source must be usable");
        long items = provider.independentItemRevision();
        long fluid = provider.independentFluidRevision();

        menu.setCarried(new ItemStack(Items.IRON_INGOT));
        menu.clicked(PatternProviderState.SLOT_COUNT, 1, ClickType.PICKUP, player);

        helper.assertTrue(
                menu.getCarried().isEmpty() && provider.independentItems().getStackInSlot(0) == bundle && bundle.getCount() == 1 && bundle.get(DataComponents.BUNDLE_CONTENTS).size() == 1,
                "Right-click must fill the same bundle in place");
        helper.assertTrue(provider.independentItemRevision() > items, "Component edits must publish the item change");
        helper.assertValueEqual(provider.independentFluidRevision(), fluid, "The independent fluid did not change");
        helper.assertFalse(source.current(), "The old empty bundle cannot pass payment verification");
        var saved = provider.saveWithFullMetadata(level.registryAccess());
        var restored = BlockEntity.loadStatic(pos, provider.getBlockState(), saved, level.registryAccess());
        helper.assertTrue(
                restored instanceof PatternProviderBlockEntity copy && ItemStack.matches(bundle, copy.independentItems().getStackInSlot(0)),
                "The independent bundle contents must survive a provider NBT round trip");
        helper.succeed();
    }

    private static void searchWhileReplenishing(GameTestHelper helper, SearchScenario scenario) {
        boolean fundCompetitor = scenario == SearchScenario.FUND_COMPETITOR;
        boolean duplicateShares = scenario == SearchScenario.DUPLICATE_SHARES;
        boolean extraKeys = scenario == SearchScenario.EXTRA_KEY_COMPETITOR;
        boolean water = scenario == SearchScenario.MISSING_GOLD || scenario == SearchScenario.OTHER_SELECTOR || scenario == SearchScenario.MISSING_WATER;
        boolean ordinary = water || scenario == SearchScenario.ORDINARY_BUS || scenario == SearchScenario.INDEPENDENT;
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                MachineControllerBlock
                        .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        level.setBlockAndUpdate(origin.south(), MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(-1, 0, 1),
                MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(1, 0, 1),
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        var controller = (MachineControllerBlockEntity) level.getBlockEntity(origin);
        var provider = (PatternProviderBlockEntity) level.getBlockEntity(origin.south());
        var pause = Blocks.LEVER.defaultBlockState().setValue(LeverBlock.FACE, AttachFace.CEILING)
                .setValue(LeverBlock.FACING, Direction.NORTH).setValue(LeverBlock.POWERED, true);
        level.setBlockAndUpdate(origin.below(), pause);
        controller.bindMachine(ResourceLocation.parse("mmcece:test_provider_waiting_queue"));
        var bus = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 0, 1));
        var inventory = scenario == SearchScenario.ORDINARY_BUS ? menuSlots(bus.resources()) : provider.independentItems();
        if (ordinary) {
            inventory.setStackInSlot(0, new ItemStack(Items.DIRT));
        }
        var ready = ordinary ? installPattern(provider, 0, Items.PAPER, Items.BOOK) : installPattern(
                provider,
                0,
                Items.DIRT,
                Items.REDSTONE);
        Map<PatternResourceKey, Long> higher;
        if (duplicateShares) {
            higher = installPattern(provider, 1, Items.DIRT, Items.REDSTONE);
        } else if (extraKeys) {
            // This funded declaration cannot match the native gold-to-emerald recipe.
            // The clean slot therefore wins regardless of source rotation.
            higher = installPattern(provider, 1, Items.DIRT, Items.EMERALD);
        } else {
            higher = installPattern(provider, 1, Items.IRON_INGOT, Items.DIAMOND);
        }
        var extra = Map.of(
                PatternResourceKey.capture(new NetworkHatchResource.Item(new ItemStack(Items.PAPER)), level.registryAccess()),
                1L);
        var tank = provider.independentFluid();
        tank.setFluid(new FluidStack(Fluids.WATER, 1000));
        receive(helper, provider, 0, ready);
        if (duplicateShares || extraKeys) {
            receive(helper, provider, 1, higher);
        }
        if (extraKeys) {
            receive(helper, provider, 1, extra);
        }

        helper.onEachTick(new Runnable() {

            private RecipeSearch search;
            private long startedAt;
            private int replenishment;
            private final int[] deposits = new int[2];

            @Override
            public void run() {
                if (search == null) {
                    StructureService.advance(level, 1024, 128, 50_000_000L);
                    if (helper.getTick() < 5 || !controller.canCommitStructure()) {
                        return;
                    }
                }
                boolean pending = false;
                try {
                    helper.assertValueEqual(level.getDirectSignalTo(origin), 15, "Native ticker paused between visits");
                    level.removeBlock(origin.below(), false);
                    if (search == null) {
                        startedAt = level.getGameTime();
                        search = water ? RecipeSearch.begin(controller, waterCatalog(controller, scenario))
                                .orElseThrow() : RecipeSearch.begin(controller).orElseThrow();
                    }
                    helper.assertTrue(controller.runningRecipe().isEmpty(), "No automatic start during manual planning");
                    int slot = duplicateShares ? replenishment++ & 1 : 0;
                    receive(helper, provider, slot, slot == 0 ? ready : higher);
                    deposits[slot]++;
                    if (scenario != SearchScenario.MISSING_WATER) {
                        helper.assertValueEqual(tank.drain(1, FluidAction.EXECUTE).getAmount(), 1, "Unrelated withdrawal");
                    }
                    var result = search.advance(4);
                    helper.assertTrue(result.workUsed() <= 4, "Search exceeded its per-tick budget");
                    if (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
                        helper.assertTrue(helper.getTick() < 590, "Continuous deposits starved the single-start recipe");
                        pending = true;
                        return;
                    }
                    helper.assertValueEqual(result.status(), RecipePlanner.Status.SELECTED, "Funded item-only recipe");
                    helper.assertTrue(level.getGameTime() > startedAt, "Search must cross a server tick");
                    checkSelection(result.plan().orElseThrow());
                    helper.succeed();
                } finally {
                    if (!pending && search != null) {
                        search.close();
                    }
                    level.setBlockAndUpdate(origin.below(), pause);
                }
            }

            private void checkSelection(RecipeStartPlan plan) {
                if (duplicateShares) {
                    helper.assertTrue(
                            deposits[0] > 0 && deposits[1] > 0,
                            "Both identical shares must receive cross-tick replenishment before selection");
                }
                var source = plan.source().patternSource();
                if (water) {
                    helper.assertValueEqual(plan.recipe().id(), "mmcece_test:dirt", "Item-only recipe must win initially");
                    helper.assertTrue(plan.validateForStart(), "Initial independent selection");
                    tank.setFluid(new FluidStack(Fluids.WATER, 1200));
                    helper.assertValueEqual(
                            plan.selectionCurrentForPayment(),
                            scenario != SearchScenario.MISSING_WATER,
                            "Independent water should invalidate only a restorable competitor");
                    return;
                }
                if (ordinary) {
                    helper.assertTrue(source == null || source.container() == null, "No matching delivery");
                    receive(helper, provider, 0, ready);
                    var container = provider.state().currentMetadata(0).orElseThrow().address();
                    var balance = provider.state().share(container, null).remaining();
                    helper.assertValueEqual(
                            AtomicRecipeStarter.start(plan, 65_536),
                            AtomicRecipeStarter.Result.STARTED,
                            "The ordinary recipe must not wait for unrelated deliveries to stop");
                    helper.assertTrue(inventory.getStackInSlot(0).isEmpty(), "Only the ordinary dirt should be consumed");
                    helper.assertValueEqual(
                            provider.state().share(container, null).remaining(),
                            balance,
                            "Unrelated stock is intact");
                    return;
                }
                helper.assertTrue(source != null, "Selected the funded share");
                int sourceSlot = source.container().slot();
                helper.assertTrue(sourceSlot == 0 || duplicateShares && sourceSlot == 1, "Selected a funded share");
                var container = source.container();
                receive(helper, provider, sourceSlot, sourceSlot == 0 ? ready : higher);
                helper.assertTrue(plan.validateForStart(), "A further deposit cannot improve the single-start limit");
                if (duplicateShares) {
                    int otherSlot = sourceSlot == 0 ? 1 : 0;
                    receive(helper, provider, otherSlot, otherSlot == 0 ? ready : higher);
                    helper.assertTrue(
                            plan.validateForStart(),
                            "A saturated identical share's replenishment cannot improve the single-start limit");
                }
                tank.drain(1, FluidAction.EXECUTE);
                helper.assertTrue(plan.validateForStart(), "Independent fluid is irrelevant to all competing recipes");
                if (fundCompetitor) {
                    receive(helper, provider, 1, higher);
                    helper.assertFalse(plan.validateForStart(), "A newly funded higher-priority share requires reselection");
                    return;
                }
                if (extraKeys) {
                    helper.assertValueEqual(sourceSlot, 0, "The winner must have only declared pattern keys");
                    var otherContainer = provider.state().currentMetadata(1).orElseThrow().address();
                    helper.assertTrue(
                            provider.state().share(otherContainer, null).remaining().keySet().containsAll(extra.keySet()),
                            "The competing share must already contain the non-pattern key before replenishment");
                    receive(helper, provider, 1, extra);
                    helper.assertFalse(
                            plan.validateForStart(),
                            "Existing non-pattern keys cannot borrow a saturated share's replenishment exemption");
                    return;
                }
                var key = ready.keySet().iterator().next();
                long before = provider.state().share(container, null).remaining().get(key);
                int otherSlot = source.container().slot() == 0 ? 1 : 0;
                var otherContainer = provider.state().currentMetadata(otherSlot).orElseThrow().address();
                long otherBefore = duplicateShares ? provider.state().share(otherContainer, null).remaining().get(key) : -1;
                helper.assertValueEqual(
                        AtomicRecipeStarter.start(plan, 65_536),
                        AtomicRecipeStarter.Result.STARTED,
                        "The original plan must start without a retry");
                var paid = provider.state().share(container, null);
                helper.assertValueEqual(paid.remaining().get(key), before - 1, "One item paid from the latest balance");
                if (duplicateShares) {
                    helper.assertValueEqual(
                            provider.state().share(otherContainer, null).remaining().get(key),
                            otherBefore,
                            "Payment must leave the other identical share untouched");
                }
                helper.assertTrue(
                        paid.context().runs().contains(controller.runningRecipe().orElseThrow().runId()),
                        "The paid run must hold its original share");
            }
        });
    }

    private static Map<PatternResourceKey, Long> installPattern(PatternProviderBlockEntity provider, int slot, Item input, Item output) {
        var pattern = PatternDetailsHelper.encodeProcessingPattern(
                List.of(new GenericStack(AEItemKey.of(input), 1)),
                List.of(new GenericStack(AEItemKey.of(output), 1)));
        provider.patternInventory().setStackInSlot(slot, pattern);

        return provider.connection().pattern(pattern).orElseThrow().inputs();
    }

    private static void receive(GameTestHelper helper, PatternProviderBlockEntity provider, int slot, Map<PatternResourceKey, Long> resources) {
        var container = provider.state().currentMetadata(slot).orElseThrow().address();
        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper.assertTrue(lease.receive(container, null, resources), "Explicit unowned stock is accepted atomically");
            lease.resolve(true);
        }
        provider.publishResourceChange(false, false);
    }
}
