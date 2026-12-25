package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.ae2.PatternMirrorBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.pattern.PatternProviderReference;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;
import com.mojang.authlib.GameProfile;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Real mirror permissions, published recipes and unowned provider stock; no CPU
 * authority is fabricated.
 */
@GameTestHolder("mmcece_i6_mirror_production")
@PrefixGameTestTemplate(false)
public final class PatternMirrorProductionGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_pattern_mirror_production");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:mmcece/test_pattern_mirror_production");
    // Pattern gateways are unmarked components; named selectors require typed
    // hatches.
    private static final String SELECTOR = "";
    private static final int DURATION = 40;

    @GameTest(template = "empty16", timeoutTicks = 360)
    public static void mirrorAliasesRejectOldAdmissionAndPaidRunKeepsItsOriginalProvider(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                MachineControllerBlock
                        .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        level.setBlockAndUpdate(origin.offset(-2, 0, 1), MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
        level.setBlockAndUpdate(origin.offset(-1, 0, 1), MachineRegistries.ME_PATTERN_MIRROR.get().defaultBlockState());
        level.setBlockAndUpdate(origin.offset(1, 0, 1), MachineRegistries.ME_PATTERN_MIRROR.get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(0, 0, 2),
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(origin.offset(5, 0, 1), MachineRegistries.ME_PATTERN_PROVIDER.get().defaultBlockState());
        var controller = (MachineControllerBlockEntity) level.getBlockEntity(origin);
        var providerA = (PatternProviderBlockEntity) level.getBlockEntity(origin.offset(-2, 0, 1));
        var providerB = (PatternProviderBlockEntity) level.getBlockEntity(origin.offset(5, 0, 1));
        var first = (PatternMirrorBlockEntity) level.getBlockEntity(origin.offset(-1, 0, 1));
        var second = (PatternMirrorBlockEntity) level.getBlockEntity(origin.offset(1, 0, 1));
        var output = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(0, 0, 2));
        bind(helper, first, providerA);
        bind(helper, second, providerA);
        controller.bindMachine(MACHINE);
        helper.runAfterDelay(3, () -> {
            var searches = new ArrayList<RecipeSearch>();
            try {
                confirm(helper, controller);
                var pattern = PatternDetailsHelper.encodeProcessingPattern(
                        List.of(
                                new GenericStack(AEItemKey.of(Items.IRON_INGOT), 2),
                                new GenericStack(AEItemKey.of(Items.GOLD_INGOT), 2),
                                new GenericStack(AEFluidKey.of(Fluids.WATER), DURATION)),
                        List.of(new GenericStack(AEItemKey.of(Items.DIAMOND), 1)));
                providerA.patternInventory().setStackInSlot(0, pattern.copy());
                providerB.patternInventory().setStackInSlot(0, pattern.copy());
                var declaration = providerA.connection().pattern(pattern)
                        .orElseThrow(() -> new IllegalStateException("The real AE processing pattern did not decode"));
                var water = PatternResourceKey
                        .capture(new NetworkHatchResource.Fluid(new FluidStack(Fluids.WATER, 1)), level.registryAccess());
                receive(helper, providerA, declaration.inputs());
                // This is explicit unowned stock, with no fabricated CPU/job acceptance.
                receive(helper, providerB, Map.of(water, (long) DURATION));
                var sources = PatternProductionService.sources(controller).stream()
                        .filter(source -> source.provider() == providerA && SELECTOR.equals(source.selector())).toList();
                helper.assertValueEqual(
                        sources.stream().filter(source -> source.container() != null).count(),
                        1L,
                        "Two same-selector mirrors expose one real provider container");
                helper.assertValueEqual(
                        sources.stream().filter(source -> source.container() == null).count(),
                        1L,
                        "Two aliases also expose only one independent-storage view");
                helper.assertTrue(
                        sources.stream().filter(source -> source.container() != null).findFirst().orElseThrow().resources()
                                .equals(declaration.inputs()),
                        "Alias capture preserves exactly one physical delivery rather than adding its views");
                var selected = select(helper, controller, searches);
                helper.assertTrue(
                        selected.source().patternSource().provider() == providerA && selected.source().patternSource().container() != null && SELECTOR.equals(selected.source().patternSource().selector()),
                        "Published native search selected the actual mirrored unowned pattern scope");
                var oldSource = selected.source().patternSource();
                long oldBinding = first.bindingRevision();
                bind(helper, first, providerB);
                bind(helper, second, providerB);
                bind(helper, first, providerA);
                bind(helper, second, providerA);
                confirm(helper, controller);
                helper.assertTrue(
                        first.bindingRevision() > oldBinding && !oldSource.current(),
                        "A to B to A cannot revive the old gateway proof");
                helper.assertValueEqual(
                        AtomicRecipeStarter.start(selected, 64),
                        AtomicRecipeStarter.Result.STALE,
                        "Old admission is rejected before any resource or run writes");
                helper.assertTrue(
                        providerA.state().current(0).orElseThrow().resources().unowned().equals(declaration.inputs()),
                        "Rejected admission preserves the complete single delivery");
                helper.assertTrue(
                        controller.runningRecipe().isEmpty() && ((CompoundTag) controller.patternRunSources().save()).getList("sources", 10).isEmpty(),
                        "Rejected admission cannot install a paid run or its frozen-source sidecar");
                helper.assertTrue(
                        providerB.state().current(0).orElseThrow().resources().unowned().equals(Map.of(water, (long) DURATION)),
                        "Rejected admission cannot write the intermediate rebound provider");
                var fresh = select(helper, controller, searches);
                var started = AtomicRecipeStarter.Result.BUSY;
                for (int visit = 0; started == AtomicRecipeStarter.Result.BUSY && visit < 1024; visit++) {
                    started = AtomicRecipeStarter.start(fresh, 64);
                }
                helper.assertValueEqual(
                        started,
                        AtomicRecipeStarter.Result.STARTED,
                        "The common native start transaction commits once");
                var paid = controller.runningRecipe().orElseThrow();
                var paidId = paid.runId();
                var afterStart = providerA.state().current(0).orElseThrow().resources();
                helper.assertTrue(
                        afterStart.unowned().equals(Map.of(water, (long) DURATION)) && afterStart.unownedRuns().equals(Set.of(paidId)),
                        "The vector is paid exactly once and its future fluid fee remains held by this run");
                helper.assertValueEqual(
                        AtomicRecipeStarter.start(fresh, 64),
                        AtomicRecipeStarter.Result.ALREADY_RUNNING,
                        "A reused admission cannot debit the receipt twice");
                bind(helper, first, providerB);
                bind(helper, second, providerB);
                confirm(helper, controller);
                var frozen = PatternRunSources.source(controller, paid);
                helper.assertTrue(
                        frozen.provider() == providerA && frozen.run().equals(paidId) && frozen.current(),
                        "A paid run uses its original provider after both mirrors are rebound");
                helper.startSequence().thenWaitUntil(() -> {
                    var remaining = providerA.state().current(0).orElseThrow().resources();
                    helper.assertTrue(
                            remaining.unowned().getOrDefault(water, 0L) < DURATION,
                            "The normal controller ticker has not paid its first fluid tick yet");
                    helper.assertTrue(
                            providerB.state().current(0).orElseThrow().resources().unowned().equals(Map.of(water, (long) DURATION)),
                            "Rebound target cannot pay the frozen run's fluid fee");
                }).thenWaitUntil(
                        () -> helper
                                .assertTrue(controller.runningRecipe().isEmpty(), "The mirrored native paid run has not finished"))
                        .thenExecute(() -> {
                            int diamonds = 0;
                            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                                var stack = output.resources().inventory().getStackInSlot(slot);
                                if (stack.is(Items.DIAMOND)) {
                                    diamonds += stack.getCount();
                                }
                            }
                            helper.assertValueEqual(diamonds, 1, "Full native output commits exactly once");
                            var released = providerA.state().current(0).orElseThrow().resources();
                            helper.assertTrue(
                                    released.unowned().isEmpty() && released.unownedRuns().isEmpty(),
                                    "Only the original delivery funds all ticks and completion releases its hold");
                            helper.assertTrue(
                                    ((CompoundTag) controller.patternRunSources().save()).getList("sources", 10).isEmpty(),
                                    "Successful completion removes the frozen source sidecar");
                            helper.assertTrue(
                                    providerB.state().current(0).orElseThrow().resources().unowned()
                                            .equals(Map.of(water, (long) DURATION)),
                                    "The rebound provider remains unchanged through completion");
                        }).thenSucceed();
            } finally {
                searches.forEach(RecipeSearch::close);
            }
        });
    }

    private static RecipeStartPlan select(GameTestHelper helper, MachineControllerBlockEntity controller, List<RecipeSearch> searches) {
        var catalog = MachineRecipeService.catalogFor(controller).orElseThrow();
        var search = RecipeSearch.begin(controller, catalog, Set.of(RECIPE.toString())).orElseThrow();
        searches.add(search);
        var result = search.advance(0);
        for (int visit = 0; result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visit < 65_536; visit++) {
            result = search.advance(1);
            helper.assertTrue(result.workUsed() <= 1, "Mirror source search shares its one-work slice");
        }
        helper.assertValueEqual(
                result.status(),
                RecipePlanner.Status.SELECTED,
                "The published matcher recipe must be found through its real mirror source");
        return result.plan().orElseThrow();
    }

    private static void receive(GameTestHelper helper, PatternProviderBlockEntity provider, Map<PatternResourceKey, Long> resources) {
        var container = provider.state().current(0).orElseThrow().address();
        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper.assertTrue(lease.receive(container, null, resources), "Explicit unowned stock is accepted atomically");
            lease.resolve(true);
        }
        provider.publishResourceChange();
    }

    private static void bind(GameTestHelper helper, PatternMirrorBlockEntity mirror, PatternProviderBlockEntity provider) {
        var player = FakePlayerFactory.get(helper.getLevel(), new GameProfile(new UUID(0, 0xAE641L), "mirror_production"));
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(mirror.getBlockPos().getCenter());
        var reference = new PatternProviderReference(
                helper.getLevel().dimension().location(),
                provider.getBlockPos(),
                provider.providerId());
        helper.assertTrue(
                mirror.bind(player, mirror.bindingRevision(), reference),
                "A live nearby survival player can bind the real mirror through its normal permission checks");
    }

    private static void confirm(GameTestHelper helper, MachineControllerBlockEntity controller) {
        for (int attempt = 0; attempt < 200 && !controller.canCommitProduction(); attempt++) {
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
        }
        helper.assertTrue(controller.canCommitProduction(), "The complete mirror machine must be structurally confirmed");
    }

    private PatternMirrorProductionGameTests() {}
}
