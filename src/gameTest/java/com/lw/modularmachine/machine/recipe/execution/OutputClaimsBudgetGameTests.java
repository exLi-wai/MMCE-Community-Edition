package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.factory.run.FactoryRunSet;
import com.lw.modularmachine.machine.factory.run.FactoryRunSetCodec;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.structure.StructureService;

import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Real Finish callers retain paid identities and delay notifications through
 * declaration capture.
 */
@GameTestHolder("mmcece_output_claims_budgeted")
@PrefixGameTestTemplate(false)
public final class OutputClaimsBudgetGameTests {

    private static final String BATCH = "output_claims_budgeted";
    private static final String THREAD = "output_claims";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_recipe_resources");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:test_output_claims_unregistered");
    private static final Set<ResourceLocation> LISTENERS = new HashSet<>();
    private static int ordinaryBudget = -1;
    private static int factoryBudget = -1;

    private OutputClaimsBudgetGameTests() {}

    @AfterBatch(batch = BATCH)
    public static void cleanup(ServerLevel level) {
        LISTENERS.forEach(RecipeLifecycleEvents::remove);
        LISTENERS.clear();
        if (ordinaryBudget >= 0) {
            MachineConfig.RECIPE_OUTPUT_WORK.set(ordinaryBudget);
            MachineConfig.FACTORY_OUTPUT_WORK.set(factoryBudget);
            ordinaryBudget = factoryBudget = -1;
        }
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 700)
    public static void ordinary_finish_waits_for_binding_claims_and_notifies_after_one_commit(GameTestHelper helper) {
        start(helper, false, 1);
    }

    @GameTest(template = "empty16", batch = BATCH, timeoutTicks = 700)
    public static void factory_finish_keeps_both_runs_until_shared_claims_commit_once(GameTestHelper helper) {
        start(helper, true, 2);
    }

    private static void start(GameTestHelper helper, boolean factory, int count) {
        try {
            if (ordinaryBudget < 0) {
                ordinaryBudget = MachineConfig.RECIPE_OUTPUT_WORK.get();
                factoryBudget = MachineConfig.FACTORY_OUTPUT_WORK.get();
            }
            MachineConfig.RECIPE_OUTPUT_WORK.set(1);
            MachineConfig.FACTORY_OUTPUT_WORK.set(1);
            var ticket = RecipeResourceRegressionGameTests.build(helper, factory);
            var owner = ticket.owner();
            var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(owner.structurePosition().offset(-1, 0, 1));
            input.resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
            var output = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(owner.structurePosition().offset(1, 0, 1));
            var recipe = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(JsonParser.parseString("""
                    {"machine":"mmcece:test_recipe_resources","duration":1,
                     "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                     "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                    """).getAsJsonObject(), helper.getLevel().registryAccess()));
            var runs = new ArrayList<FrozenRecipeRun>();
            long now = helper.getLevel().getGameTime();
            for (int index = 0; index < count; index++) {
                var run = FrozenRecipeFactory.freeze(
                        RECIPE,
                        recipe,
                        ticket.definitionEpoch(),
                        helper.getLevel().registryAccess(),
                        ticket.hatches(),
                        now - 2,
                        UpgradeSnapshot.identity(0),
                        InputGroup.SHARED,
                        1,
                        Map.of());
                runs.add(run.advanced(now - 1).finished());
            }
            var notifications = new int[2];
            var listener = ResourceLocation.fromNamespaceAndPath("mmcece", "test/output_claims/" + UUID.randomUUID());
            LISTENERS.add(listener);
            RecipeLifecycleEvents.register(listener, Set.of(RecipeLifecycleEvents.Type.FINISHED), context -> {
                if (context.controllerPosition().equals(owner.structurePosition())) {
                    notifications[0]++;
                    notifications[1] += context.before().size();
                }
            });
            install(helper, owner, runs);
            var fixture = new Fixture(owner, output, runs.stream().map(FrozenRecipeRun::runId).toList(), notifications);
            helper.assertTrue(currentRuns(owner).size() == count, "The real loader rejected a paid output identity");
            poll(helper, fixture, 0, 0);
        } catch (RuntimeException | AssertionError failure) {
            helper.fail("Output declaration fixture: " + failure);
        }
    }

    private static void poll(GameTestHelper helper, Fixture fixture, int visits, int waits) {
        helper.runAfterDelay(1, () -> {
            try {
                var runs = currentRuns(fixture.owner());
                if (runs.isEmpty()) {
                    helper.assertTrue(waits > 1, "The actual Finish caller did not expose budgeted output planning");
                    assertResult(helper, fixture, fixture.runs().size(), 1);
                    verifyNoReplay(helper, fixture, 0);
                    return;
                }
                helper.assertTrue(
                        runs.stream().map(FrozenRecipeRun::runId).toList().equals(fixture.runs()) && runs.stream().allMatch(FrozenRecipeRun::pendingOutput),
                        "Budgeted declaration capture replaced, advanced or partially removed a paid run");
                assertResult(helper, fixture, 0, 0);
                boolean planning = fixture.owner() instanceof FactoryControllerBlockEntity factory ? factory.scheduler()
                        .channel(THREAD)
                        .reason() == FactoryThreadState.Reason.OUTPUT_PLANNING :
                        ((MachineControllerBlockEntity) fixture.owner())
                                .recipeRunStatus() == RecipeRunStatus.OUTPUT_PLANNING;
                helper.assertTrue(visits < 600, "The one-work Finish capture failed to resume");
                poll(helper, fixture, visits + 1, waits + (planning ? 1 : 0));
            } catch (RuntimeException | AssertionError failure) {
                helper.fail("Output declaration continuation: " + failure);
            }
        });
    }

    private static void verifyNoReplay(GameTestHelper helper, Fixture fixture, int visits) {
        helper.runAfterDelay(1, () -> {
            try {
                helper.assertTrue(currentRuns(fixture.owner()).isEmpty(), "A completed output identity reappeared");
                assertResult(helper, fixture, fixture.runs().size(), 1);
                if (visits < 3) {
                    verifyNoReplay(helper, fixture, visits + 1);
                } else {
                    helper.succeed();
                }
            } catch (RuntimeException | AssertionError failure) {
                helper.fail("Output declaration replay: " + failure);
            }
        });
    }

    private static void assertResult(GameTestHelper helper, Fixture fixture, int expected, int notifications) {
        int found = 0;
        for (int slot = 0; slot < fixture.output().resources().inventory().getSlots(); slot++) {
            var stack = fixture.output().resources().inventory().getStackInSlot(slot);
            helper.assertTrue(stack.isEmpty() || stack.is(Items.STONE), "Finish selected a different item key");
            found += stack.getCount();
        }
        helper.assertTrue(
                found == expected && fixture.notifications()[0] == notifications && fixture.notifications()[1] == (notifications == 0 ? 0 : fixture.runs().size()),
                "Outputs and resolve-after notifications did not share one complete commit");
    }

    private static List<FrozenRecipeRun> currentRuns(StructureService.StructureSubject owner) {
        return owner instanceof FactoryControllerBlockEntity factory ? factory.runSet(THREAD)
                .runs() : ((MachineControllerBlockEntity) owner).runningRecipe().stream().toList();
    }

    private static void install(GameTestHelper helper, StructureService.StructureSubject owner, List<FrozenRecipeRun> runs) {
        var saved = new CompoundTag();
        if (owner instanceof FactoryControllerBlockEntity factory) {
            factory.threadConfiguration().replaceThreads(
                    List.of(
                            new FactoryThreadState(
                                    THREAD,
                                    MACHINE,
                                    RECIPE,
                                    true,
                                    0,
                                    runs.size(),
                                    0,
                                    FactoryThreadState.State.IDLE,
                                    FactoryThreadState.Reason.NONE,
                                    0,
                                    new UpgradeSnapshot(0, runs.size(), 1, 1, 1, 1, 1, 1))));
            var entry = new CompoundTag();
            entry.putString("thread", THREAD);
            entry.put("set", FactoryRunSetCodec.write(FactoryRunSet.ofRuns(runs)));
            var entries = new ListTag();
            entries.add(entry);
            saved.put("runs", entries);
            factory.runState().load(saved, helper.getLevel().registryAccess());
        } else {
            saved.put("run", runs.getFirst().save());
            ((MachineControllerBlockEntity) owner).runState().load(saved, helper.getLevel().registryAccess());
        }
    }

    private record Fixture(
                           StructureService.StructureSubject owner,
                           MachineHatchBlockEntity output,
                           List<UUID> runs,
                           int[] notifications) {}
}
