package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.integration.ae2.Ae2PatternJobs;
import com.lw.modularmachine.machine.network.pattern.PatternJobs;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import appeng.api.crafting.PatternDetailsHelper;
import appeng.api.stacks.AEItemKey;
import appeng.api.stacks.GenericStack;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Budgeted CPU verification and version-only payment revalidation.
 */
@GameTestHolder("mmcece_cpu_payment_budget")
@PrefixGameTestTemplate(false)
public final class PatternCpuAvailabilityGameTests {

    private PatternCpuAvailabilityGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 1200)
    public static void restoredHigherPriorityCpuInvalidatesVerifiedSelection(GameTestHelper helper)
                                                                                                    throws ReflectiveOperationException {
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

        var ready = installPattern(provider, 0, Items.DIRT, Items.REDSTONE);
        var higher = installPattern(provider, 1, Items.IRON_INGOT, Items.DIAMOND);
        var readyJob = UUID.randomUUID();
        var jobId = UUID.randomUUID();
        var location = new PatternJobs.Location(level.dimension().location(), origin.offset(5, 0, 0));
        var jobs = PatternJobs.get(level);
        // Restore the real tracker before adding test-only receipts. Otherwise it
        // discovers the synthetic location as a missing CPU on its first tick.
        Ae2PatternJobs.ensure(level);
        jobs.accepted(readyJob, location);
        receive(helper, provider, 0, readyJob, ready);
        var offlineJobs = new HashSet<UUID>();
        for (int index = 0; index < 300; index++) {
            var id = index == 299 ? jobId : UUID.randomUUID();
            offlineJobs.add(id);
            jobs.accepted(id, location);
            receive(helper, provider, 1, id, higher);
        }

        Field authorityField = PatternJobs.class.getDeclaredField("authority");
        authorityField.setAccessible(true);
        var previousAuthority = (PatternJobs.Authority) authorityField.get(null);
        var authorityCalls = new AtomicInteger();
        var selectedCalls = new AtomicInteger();
        PatternJobs.Authority counting = (server, job) -> {
            if (readyJob.equals(job.id())) {
                authorityCalls.incrementAndGet();
                selectedCalls.incrementAndGet();
                return true;
            }
            if (offlineJobs.contains(job.id())) {
                authorityCalls.incrementAndGet();
                return false;
            }
            return previousAuthority != null && previousAuthority.canStart(server, job);
        };

        helper.onEachTick(new Runnable() {

            private RecipeSearch search;

            @Override
            public void run() {
                StructureService.advance(level, 1024, 128, 50_000_000L);
                if (helper.getTick() < 5 || !controller.canCommitStructure()) {
                    return;
                }
                boolean pending = false;
                try {
                    setAuthority(counting);
                    level.removeBlock(origin.below(), false);
                    if (search == null) {
                        search = RecipeSearch.begin(controller).orElseThrow();
                    }
                    int beforeAdvance = authorityCalls.get();
                    var result = search.advance(4);
                    helper.assertTrue(result.workUsed() <= 4, "Planning exceeded its per-tick work budget");
                    helper.assertTrue(
                            authorityCalls.get() - beforeAdvance <= 4,
                            "CPU authority queries exceeded the planning work budget");
                    if (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED) {
                        helper.assertTrue(helper.getTick() < 1190, "Unavailable CPU orders must not starve the lower recipe");
                        pending = true;
                        return;
                    }
                    helper.assertValueEqual(
                            result.status(),
                            RecipePlanner.Status.SELECTED,
                            "The lower recipe wins while its competing CPUs are unavailable");
                    var plan = result.plan().orElseThrow();
                    var diagnostic = plan.source().patternDiagnostic().orElseThrow();
                    helper.assertValueEqual(
                            diagnostic.checkedJobs(),
                            301,
                            "Discover the winning order and all offline competitors");
                    helper.assertTrue(diagnostic.watchLimit(), "The test must exceed the owner CPU subscription limit");
                    helper.assertValueEqual(plan.source().patternSource().job(), readyJob, "The winner must own a CPU receipt");
                    helper.assertValueEqual(
                            selectedCalls.get(),
                            2,
                            "Check the selected CPU once at discovery and once at verification");
                    int beforePayment = authorityCalls.get();
                    helper.assertTrue(plan.validateForStart(), "The lower selection is current before CPU recovery");
                    helper.assertTrue(plan.selectionCurrentForPayment(), "The completed CPU verification permits payment");
                    helper.assertValueEqual(
                            authorityCalls.get(),
                            beforePayment,
                            "The payment fence must not query any CPU authority");

                    var unrelated = UUID.randomUUID();
                    jobs.accepted(unrelated, new PatternJobs.Location(level.dimension().location(), origin.offset(7, 0, 0)));
                    PatternJobs.observeAvailability(level.getServer(), unrelated, false);
                    PatternJobs.observeAvailability(level.getServer(), unrelated, true);
                    helper.assertTrue(
                            plan.selectionCurrentForPayment(),
                            "Another order's availability change must not invalidate the verified selection");
                    jobs.finish(unrelated, true);
                    helper.assertTrue(
                            plan.selectionCurrentForPayment(),
                            "Another order's completion must not invalidate the verified selection");
                    helper.assertValueEqual(
                            authorityCalls.get(),
                            beforePayment,
                            "Unrelated order changes must not force CPU queries during payment revalidation");

                    var readyContainer = provider.state().currentMetadata(0).orElseThrow().address();
                    var higherContainer = provider.state().currentMetadata(1).orElseThrow().address();
                    var readyBefore = Map.copyOf(provider.state().share(readyContainer, readyJob).remaining());
                    var higherBefore = Map.copyOf(provider.state().share(higherContainer, jobId).remaining());
                    // Discovery subscribes in receipt order. The last of 300 orders is
                    // beyond the 256 subscriptions, so only the authority's version
                    // history can preserve this recovery across an immediate outage.
                    PatternJobs.observeAvailability(level.getServer(), jobId, false);
                    PatternJobs.observeAvailability(level.getServer(), jobId, true);
                    PatternJobs.observeAvailability(level.getServer(), jobId, false);
                    helper.assertValueEqual(
                            AtomicRecipeStarter.start(plan, 65_536),
                            AtomicRecipeStarter.Result.STALE,
                            "Final payment must reject an unwatched CPU recovery even after it becomes unavailable again");
                    helper.assertValueEqual(
                            authorityCalls.get(),
                            beforePayment,
                            "Rejecting superseded payment must use versions without querying CPU authorities");
                    helper.assertTrue(controller.runningRecipe().isEmpty(), "A superseded selection must not install a run");
                    helper.assertValueEqual(
                            provider.state().share(readyContainer, readyJob).remaining(),
                            readyBefore,
                            "Rejecting payment must preserve the lower recipe's complete share");
                    helper.assertValueEqual(
                            provider.state().share(higherContainer, jobId).remaining(),
                            higherBefore,
                            "Rejecting payment must preserve the recovered CPU order's complete share");
                    search.close();
                    search = RecipeSearch.begin(controller).orElseThrow();
                    var fresh = search.advance(65_536).plan().orElseThrow();
                    helper.assertValueEqual(
                            fresh.source().patternSource().job(),
                            readyJob,
                            "Reselection must preserve the live job");
                    int beforeStart = authorityCalls.get();
                    helper.assertValueEqual(
                            AtomicRecipeStarter.start(fresh, 65_536),
                            AtomicRecipeStarter.Result.STARTED,
                            "The newly verified order can pay and bind a run");
                    helper.assertValueEqual(authorityCalls.get(), beforeStart, "Successful payment must not query CPU authority");
                    helper.assertTrue(
                            provider.state().share(readyContainer, readyJob).context().runs()
                                    .contains(controller.runningRecipe().orElseThrow().runId()),
                            "Only the winning receipt must hold the run");
                    helper.succeed();
                } finally {
                    setAuthority(previousAuthority);
                    if (!pending && search != null) {
                        search.close();
                    }
                    level.setBlockAndUpdate(origin.below(), pause);
                }
            }

            private void setAuthority(PatternJobs.Authority authority) {
                try {
                    authorityField.set(null, authority);
                } catch (IllegalAccessException failure) {
                    throw new AssertionError("Cannot switch the CPU authority for this test visit", failure);
                }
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

    private static void receive(GameTestHelper helper, PatternProviderBlockEntity provider, int slot, UUID job, Map<PatternResourceKey, Long> resources) {
        var container = provider.state().currentMetadata(slot).orElseThrow().address();
        try (var lease = provider.state().acquire(provider.instanceId(), provider.state().revision())) {
            helper.assertTrue(lease.receive(container, job, resources), "The pattern share accepts the CPU delivery");
            lease.resolve(true);
        }
        provider.publishResourceChange(false, false);
    }
}
