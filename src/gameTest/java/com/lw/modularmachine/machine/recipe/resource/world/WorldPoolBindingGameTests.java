package com.lw.modularmachine.machine.recipe.resource.world;

import com.lw.modularmachine.api.recipe.WorldPoolRecipeData;
import com.lw.modularmachine.api.recipe.WorldPoolRecipeData.Claim;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceParticipant;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.recipe.resource.PreparedRecipeResource;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.EntityBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Actual WorldPool planner/binding with a local reversible pool adapter. */
@GameTestHolder("mmcece_search_liveness")
@PrefixGameTestTemplate(false)
public final class WorldPoolBindingGameTests {

    // The pool scans exact block positions, not the typed item-bus fallback.
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_world_pool_binding");

    private WorldPoolBindingGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void startupReusesItsChosenPoolAcrossTickAndFeChanges(GameTestHelper helper) {
        var initial = RecipeResourceRegressionGameTests.build(helper, false, MACHINE);
        clearStartupItems(initial);
        helper.runAfterDelay(2, () -> {
            settle(helper, initial.owner());
            var origin = RecipeExecutionTicket.capture(initial.owner()).orElseThrow()
                    .forRecipeHatches(Set.of(new RequiredHatch(HatchKind.ENERGY_INPUT, "")));
            assertHatchPresent(helper, origin, false);
            var energyPosition = initial.hatches().stream().filter(hatch -> hatch.kind() == HatchKind.ENERGY_INPUT).findFirst()
                    .orElseThrow().position();
            var energy = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(energyPosition);
            var store = new Store(100);
            var execution = execution(store);
            var planning = start(execution, origin, 6);
            helper.assertTrue(
                    planning.advance(1).status() == RecipeResourcePlanning.Status.PENDING,
                    "The world allocation did not retain unfinished work");
            helper.assertTrue(
                    store.acquisitions == 0 && store.amount == 100,
                    "Read-only world planning acquired or consumed resources");
            helper.assertTrue(energy.resources().energy().receiveEnergy(1, false) == 1, "The FE fixture did not change");
            helper.runAfterDelay(1, () -> {
                settle(helper, initial.owner());
                finish(helper, planning, 1);
                helper.assertTrue(!origin.dependenciesCurrent(), "The original strict FE proof unexpectedly remained current");
                var fresh = origin.refreshForPreparation().orElseThrow();
                var participant = planning.prepared(fresh);
                helper.assertTrue(
                        participant != null && participant.current() && store.opens == 1,
                        "Fresh binding discarded the ready allocation or selected a second pool");
                helper.assertTrue(store.amount == 100 && store.acquisitions == 0, "Fresh binding performed a resource write");
                planning.close();
                planning.close();
                helper.assertTrue(
                        planning.prepared(fresh) == null && participant.current(),
                        "Closing world planning retained binding authority or revoked its detached participant");
                participant.acquire();
                participant.resolve(false);
                helper.assertTrue(
                        store.amount == 100 && store.commits == 0 && !participant.current(),
                        "A rejected world transaction retained its debit or remained reusable");
                assertCannotAcquire(helper, participant);

                var retry = start(execution, fresh, 6);
                finish(helper, retry, 1);
                var committed = retry.prepared(fresh);
                helper.assertTrue(committed != null, "A fresh attempt could not use the restored pool");
                committed.acquire();
                committed.resolve(true);
                committed.publish();
                helper.assertTrue(
                        store.amount == 94 && store.acquisitions == 2 && store.commits == 1 && store.publications == 1,
                        "The world input was not committed exactly once");
                assertCannotAcquire(helper, committed);
                helper.succeed();
            });
        });
    }

    @GameTest(template = "empty16")
    public static void replacedPoolIsRejectedWithoutOpeningAnAlternative(GameTestHelper helper) {
        var initial = RecipeResourceRegressionGameTests.build(helper, false, MACHINE);
        clearStartupItems(initial);
        var source = initial.forRecipeHatches(Set.of());
        assertHatchPresent(helper, source, false);
        var store = new Store(100);
        var execution = execution(store);
        var planning = start(execution, source, 5);
        finish(helper, planning, 1);
        helper.assertTrue(store.opens == 1, "The fixture did not select one physical pool");
        store.identity = new Object();
        var fresh = source.refreshForPreparation().orElseThrow();
        helper.assertTrue(
                source.canBindPreparation(fresh),
                "Replacing only external pool identity changed the native ticket");
        helper.assertTrue(
                planning.prepared(fresh) == null && store.opens == 1 && store.acquisitions == 0 && store.amount == 100,
                "Binding silently opened a replacement for the selected pool or consumed its stock");
        var replacement = start(execution, fresh, 5);
        finish(helper, replacement, 1);
        helper.assertTrue(
                replacement.prepared(fresh) != null && store.opens == 2,
                "A new attempt could not explicitly capture the replacement pool");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void finishRetainsItsWitnessAndRejectsAReplacedRangeHatch(GameTestHelper helper) {
        var initial = RecipeResourceRegressionGameTests.build(helper, false, MACHINE);
        clearStartupItems(initial);
        var source = RecipeExecutionTicket.captureOutputs(initial.owner()).orElseThrow().forRecipeHatches(Set.of());
        assertHatchPresent(helper, source, true);
        var store = new Store(40);
        var execution = execution(store);
        var planning = execution.output(source, List.of(new Claim("raw", 7, false, 0, 200)));
        finish(helper, planning, 1);
        var fresh = source.currentForCommit().orElseThrow();
        var participant = planning.prepared(fresh);
        helper.assertTrue(
                participant != null && participant.current() && store.opens == 1,
                "The ready output did not bind its selected pool");
        planning.close();
        helper.assertTrue(
                planning.prepared(fresh) == null && !planning.searchCurrent(fresh) && participant.current(),
                "World output close did not release its plan independently of the bound participant");
        participant.acquire();
        participant.resolve(false);
        helper.assertTrue(
                store.amount == 40 && store.commits == 0,
                "Output rollback did not preserve the original pool balance");

        var retry = execution.output(fresh, List.of(new Claim("raw", 7, false, 0, 200)));
        finish(helper, retry, 1);
        var stale = retry.prepared(fresh);
        helper.assertTrue(stale != null && stale.current(), "The second output fixture did not bind");
        var output = initial.hatches().stream().filter(hatch -> hatch.kind() == HatchKind.ITEM_OUTPUT).findFirst().orElseThrow();
        var level = helper.getLevel();
        var position = output.position();
        var state = level.getBlockState(position);
        var replacement = ((EntityBlock) state.getBlock()).newBlockEntity(position, state);
        helper.assertTrue(
                replacement != null && replacement != level.getBlockEntity(position),
                "The range hatch fixture did not replace its BE");
        level.removeBlockEntity(position);
        level.setBlockEntity(replacement);
        helper.assertTrue(!stale.current(), "A bound output retained authority through range-hatch replacement");
        assertCannotAcquire(helper, stale);
        stale.resolve(false);
        helper.assertTrue(
                store.amount == 40 && store.acquisitions == 1 && store.commits == 0,
                "A stale output changed the world pool");
        helper.succeed();
    }

    private static WorldPoolExecution execution(Store store) {
        return new WorldPoolExecution(
                RecipeResourceDefinitions.WILL,
                new WorldPoolExecution.Blocks(
                        (output, multichunk) -> MachineRegistries.HATCHES
                                .get(output ? "item_output_bus_normal" : "item_input_bus_normal").get()),
                () -> store.access());
    }

    private static RecipeResourceExecution.Preparation start(WorldPoolExecution execution, RecipeExecutionTicket ticket, long amount) {
        return execution.start(
                ticket,
                List.of(new WorldPoolRecipeData(Optional.of(new Claim("raw", amount, false, 0, 0)), Optional.empty())));
    }

    private static void finish(GameTestHelper helper, RecipeResourcePlanning planning, int budget) {
        int visits = 0;
        int work = 0;
        for (; visits < 100 && planning.status() == RecipeResourcePlanning.Status.PENDING; visits++) {
            var progress = planning.advance(budget);
            helper.assertTrue(progress.workUsed() <= budget, "World allocation exceeded the supplied work budget");
            work += progress.workUsed();
        }
        helper.assertTrue(
                planning.status() == RecipeResourcePlanning.Status.READY,
                "World allocation did not become ready; status=" + planning.status() + ", visits=" + visits + ", work=" + work);
    }

    private static void assertHatchPresent(GameTestHelper helper, RecipeExecutionTicket ticket, boolean output) {
        var block = MachineRegistries.HATCHES.get(output ? "item_output_bus_normal" : "item_input_bus_normal").get();
        var positions = ticket.componentPositions(block);
        helper.assertTrue(
                positions.size() == 1 && ticket.indexedComponentCandidates(block).hasNext(),
                "The captured machine definition must expose exactly one selected range hatch; found=" + positions
                        .size() + ", block=" + block + ", machine=" + ticket.owner().structureMachineId());
    }

    private static void clearStartupItems(RecipeExecutionTicket ticket) {
        ticket.hatches().stream().filter(hatch -> hatch.kind() == HatchKind.ITEM_INPUT).forEach(
                hatch -> ((MachineHatchBlockEntity) ticket.level().getBlockEntity(hatch.position())).resources().inventory()
                        .setStackInSlot(0, ItemStack.EMPTY));
    }

    private static void settle(GameTestHelper helper, StructureService.StructureSubject owner) {
        for (int visit = 0; visit < 200; visit++) {
            var registration = owner.structureRegistration();
            if (registration != null && registration.canCommit(helper.getLevel())) {
                return;
            }
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
        }
        helper.assertTrue(false, "The test machine did not regain structure authority");
    }

    private static void assertCannotAcquire(GameTestHelper helper, PreparedRecipeResource participant) {
        boolean rejected = false;
        try {
            participant.acquire();
        } catch (IllegalStateException expected) {
            rejected = true;
        }
        helper.assertTrue(rejected, "A stale or consumed world participant acquired resources again");
    }

    private static final class Store {

        private Object identity = new Object();
        private long amount, revision;
        private int opens, acquisitions, commits, publications;

        private Store(long amount) {
            this.amount = amount;
        }

        private WorldPoolExecution.Access access() {
            return (level, chunk, hatch, kind) -> {
                opens++;
                var capturedIdentity = identity;
                long capturedAmount = amount;
                long capturedRevision = revision;
                return new WorldPoolExecution.Pool() {

                    @Override
                    public long amount() {
                        return capturedAmount;
                    }

                    @Override
                    public long capacity() {
                        return 200;
                    }

                    @Override
                    public boolean current() {
                        return identity == capturedIdentity && revision == capturedRevision && amount == capturedAmount;
                    }

                    @Override
                    public RecipeResourceParticipant acquire(long before, long after) {
                        if (!current() || before != capturedAmount || after < 0 || after > capacity()) {
                            throw new IllegalStateException("Changed test world pool");
                        }
                        amount = after;
                        revision++;
                        acquisitions++;
                        return commit -> {
                            if (commit) {
                                commits++;
                            } else {
                                amount = before;
                                revision++;
                            }
                        };
                    }

                    @Override
                    public void publish() {
                        publications++;
                    }
                };
            };
        }
    }
}
