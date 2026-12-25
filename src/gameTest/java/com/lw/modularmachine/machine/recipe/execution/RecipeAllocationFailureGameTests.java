package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.appearance.ControllerAppearanceState;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.controller.ControllerRecipeSearch;
import com.lw.modularmachine.machine.factory.FactorySearchCoordinator;
import com.lw.modularmachine.machine.factory.thread.FactoryScheduler;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadState;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.RecipeCatalogRequest;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchInvalidation;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.machine.upgrade.UpgradeRecipeCheckHandlers;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntSupplier;

import static com.lw.modularmachine.machine.component.HatchMenuFixtures.menuSlots;

/**
 * Capacity bounds prove simple shortages; exhausted proofs remain explicit
 * errors.
 */
@GameTestHolder("mmcece_chemical_search_binding")
@PrefixGameTestTemplate(false)
public final class RecipeAllocationFailureGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_recipe_resources");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:allocation_failure");
    private static final String THREAD = "allocation_failure";

    private RecipeAllocationFailureGameTests() {}

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void inputAdmissionResumesTinyBudgetsAndDoesNotFreezeASmallRequest(GameTestHelper helper) {
        withFixture(helper, false, fixture -> {
            var plan = inputPlan(fixture);
            var zero = plan.prepareInputLimit(8, 0);
            helper.assertTrue(
                    !zero.complete() && zero.maximum() == 0 && zero.workUsed() == 0,
                    "Unproved input capacity became a conclusion without owner work");
            var one = plan.prepareInputLimit(8, 1);
            helper.assertTrue(
                    !one.complete() && one.maximum() == 0 && one.workUsed() <= 1,
                    "One input admission work reported a premature shortage or exceeded its budget");
            helper.assertTrue(inputLimit(helper, plan, 1) == 1, "One-run input request did not finish");
            helper.assertTrue(
                    inputLimit(helper, plan, 8) == 8,
                    "A completed small request permanently capped a larger input admission");
            var smaller = plan.prepareInputLimit(3, 0);
            helper.assertTrue(
                    smaller.complete() && smaller.maximum() == 3 && smaller.workUsed() == 0,
                    "A proved lower count needed another nested admission budget");
            helper.assertTrue(
                    fixture.input().resources().inventory().getStackInSlot(0).getCount() == 8,
                    "Read-only input admission consumed physical coal");
            helper.succeed();
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void ordinaryParallelAdmissionResumesOnLaterGameTicks(GameTestHelper helper) {
        withFixture(helper, false, fixture -> {
            var fixed = fixedInputFixture(helper, fixture);
            var plan = inputPlan(fixed);
            int first = plan.prepareParallel(fixed.definition(), 8, 1);
            helper.assertTrue(
                    first < 0 && plan.parallelBudgetRemaining() == 0,
                    "Ordinary parallel admission did not yield after its first work unit");
            long started = helper.getLevel().getGameTime();
            resumeAdmissionOnLaterTicks(helper, fixed, started, 0, () -> {
                int result = plan.prepareParallel(fixed.definition(), 8, 16);
                helper.assertTrue(
                        plan.parallelBudgetRemaining() >= 0 && plan.parallelBudgetRemaining() <= 16,
                        "Ordinary parallel admission reopened its owner work budget");
                return result;
            }, 8);
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void factoryInputAdmissionResumesOnLaterGameTicks(GameTestHelper helper) {
        withFixture(helper, true, fixture -> {
            var fixed = fixedInputFixture(helper, fixture);
            var plan = inputPlan(fixed);
            helper.assertTrue(
                    !plan.prepareInputLimit(8, 1).complete(),
                    "Factory input admission did not yield after its first work unit");
            long started = helper.getLevel().getGameTime();
            resumeAdmissionOnLaterTicks(helper, fixed, started, 0, () -> {
                var result = plan.prepareInputLimit(8, 16);
                helper.assertTrue(
                        result.workUsed() <= 16 && (result.complete() || result.maximum() == 0),
                        "Factory input admission exceeded its work or reported a pending shortage");
                return result.complete() ? result.maximum() : -1;
            }, 4);
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void stampedInputChangeInvalidatesPendingAdmission(GameTestHelper helper) {
        withFixture(helper, false, fixture -> {
            var plan = inputPlan(fixture);
            helper.assertTrue(!plan.prepareInputLimit(8, 1).complete(), "Fixture did not leave input admission pending");
            fixture.input().resources().inventory().setStackInSlot(0, new ItemStack(Items.COAL, 7));
            expectStaleInputAdmission(helper, plan);
            helper.assertTrue(
                    fixture.input().resources().inventory().getStackInSlot(0).getCount() == 7,
                    "Invalidating input admission changed the replacement stock");
            helper.succeed();
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_input_epoch", timeoutTicks = 100)
    public static void callbackEpochChangeCannotResumeAnOldPreparedInputDefinition(GameTestHelper helper) {
        withFixture(helper, false, fixture -> {
            var handler = ResourceLocation.parse("mmcece_test:allocation_input_epoch");
            RecipeItemCallbackService
                    .registerInputModifier(handler, (context, stack) -> new RecipeItemCallbacks.ItemRequirement(stack, 1));
            try {
                var candidate = fixture.catalog().recipes().candidates().getFirst();
                var plan = inputPlan(fixture)
                        .withPreparedInputs(fixture.definition(), candidate, RecipeItemCallbackService.epoch());
                helper.assertTrue(!plan.prepareInputLimit(8, 1).complete(), "Prepared input admission did not remain pending");
                RecipeItemCallbackService.invalidateInputModifier(handler);
                expectStaleInputAdmission(helper, plan);
                helper.assertTrue(
                        fixture.input().resources().inventory().getStackInSlot(0).getCount() == 8,
                        "Invalid callback admission consumed inputs");
            } finally {
                RecipeItemCallbackService.removeInputModifier(handler);
            }
            helper.succeed();
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void ordinaryAdmissionKeepsFixedInput(GameTestHelper helper) {
        withFixture(helper, false, fixture -> {
            var fixed = fixedInputFixture(helper, fixture);
            helper.assertTrue(inputLimit(helper, inputPlan(fixed), 8) == 8, "Ordinary aggregate multiplied its fixed input");
            helper.assertTrue(
                    fixture.input().resources().inventory().getStackInSlot(0).getCount() == 8,
                    "Ordinary input capacity probe paid resources");
            helper.succeed();
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void factoryAdmissionKeepsIndependentInput(GameTestHelper helper) {
        withFixture(helper, true, fixture -> {
            var fixed = fixedInputFixture(helper, fixture);
            var plan = inputPlan(fixed);
            helper.assertTrue(inputLimit(helper, plan, 8) == 4, "Factory independent runs shared fixed inputs");
            var smaller = plan.prepareInputLimit(3, 0);
            helper.assertTrue(
                    smaller.complete() && smaller.maximum() == 3 && smaller.workUsed() == 0,
                    "A proved physical maximum could not answer a smaller request without work");
            helper.assertTrue(
                    fixture.input().resources().inventory().getStackInSlot(0).getCount() == 8,
                    "Factory input capacity probe paid resources");
            helper.succeed();
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void ordinaryInputShortageWithoutSpecialPaymentsHasAFiniteCapacity(GameTestHelper helper) {
        withFixture(helper, false, fixture -> {
            var source = coalRecipeSource();
            source.add("inputs", JsonParser.parseString("""
                    [{"stack":{"id":"minecraft:coal"},"amount":2}]
                    """));
            var definition = RecipeTestDefinitions.compile(source, helper.getLevel().registryAccess());
            var candidate = definition.compile(RECIPE, helper.getLevel().registryAccess());
            var catalog = RecipeCatalog.fromDefinitions(
                    MACHINE,
                    List.of(candidate),
                    Map.of(RECIPE.toString(), definition),
                    () -> true,
                    null,
                    List.of());
            var plan = inputPlan(new Fixture(fixture.ticket(), fixture.input(), definition, catalog));
            helper.assertTrue(
                    inputLimit(helper, plan, 8) == 4,
                    "Ordinary-only shortage did not finish with the four physically payable runs");
            helper.assertTrue(
                    fixture.input().resources().inventory().getStackInSlot(0).getCount() == 8,
                    "Ordinary-only capacity proof consumed physical inputs");
            helper.assertTrue(
                    ((MachineControllerBlockEntity) fixture.ticket().owner()).runningRecipe().isEmpty(),
                    "Ordinary-only capacity proof installed a paid run");
            helper.succeed();
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void totalToolShortageIsProvedWithoutReachingTheSearchLimit(GameTestHelper helper) {
        withToolFixture(helper, false, false, fixture -> {
            var cursor = selectedCursor(fixture);
            int work = 0;
            for (int visit = 0; !cursor.complete() && visit < 512; visit++) {
                int used = cursor.advance(1);
                helper.assertTrue(used <= 1, "Tool capacity proof exceeded its owner work budget");
                work += used;
            }
            helper.assertTrue(
                    cursor.complete() && work < 512 && cursor.allocation().isEmpty(),
                    "Eleven single-use tool rows with ten tools were not proved insufficient");
            var search = fixture.search();
            var result = search.advance(4096);
            helper.assertTrue(
                    result.status() == RecipePlanner.Status.NO_MATCH && !search.allocationInconclusive(),
                    "A proven tool shortage did not finish the candidate search as NO_MATCH");
            assertToolsUnchanged(helper, fixture);
            helper.succeed();
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void arbitraryBatchToolShortageUsesTheSameCapacityProof(GameTestHelper helper) {
        withToolFixture(helper, true, false, fixture -> {
            var candidate = fixture.catalog().recipes().candidates().getFirst();
            var cursor = RecipeItemPayments
                    .beginBatchAllocation(fixture.ticket(), candidate, fixture.definition(), 2, false, null);
            int work = 0;
            for (int visit = 0; !cursor.complete() && visit < 512; visit++) {
                int used = cursor.advance(1);
                helper.assertTrue(used <= 1, "Batch tool capacity proof exceeded its owner work budget");
                work += used;
            }
            helper.assertTrue(
                    cursor.complete() && work < 512 && cursor.allocation().isEmpty(),
                    "Dynamic independent batch did not prove its actual tool shortage within the small work bound");
            assertToolsUnchanged(helper, fixture);
            helper.succeed();
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void terminalToolCursorAndRetainedSearchKeepTheSameTypedError(GameTestHelper helper) {
        withToolFixture(helper, false, fixture -> {
            var cursor = selectedCursor(fixture);
            var failure = failCursor(helper, cursor);
            helper.assertTrue(
                    failure.kind() == RecipeItemPayments.InconclusiveAllocationException.Kind.TOOL,
                    "Bounded tool proof lost its typed error kind");
            helper.assertTrue(failure.retainable(), "Static tool failure was not retainable");
            helper.assertTrue(failCursor(helper, cursor) == failure, "Terminal tool cursor created another proof error");
            try {
                inputPlan(fixture).prepareInputLimit(1, 1_000_200);
                helper.fail("Input admission converted a bounded tool proof into a capacity result");
            } catch (RecipeItemPayments.InconclusiveAllocationException admissionFailure) {
                helper.assertTrue(
                        admissionFailure.kind() == RecipeItemPayments.InconclusiveAllocationException.Kind.TOOL,
                        "Input admission lost its typed tool proof error");
            }
            var search = fixture.search();
            helper.assertTrue(
                    search.retainAllocationFailure(failure) && search.allocationInconclusive(),
                    "Search did not retain the terminal tool proof");
            var zero = search.advance(0);
            helper.assertTrue(
                    zero.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && zero.workUsed() == 0 && zero.plan().isEmpty(),
                    "Zero recheck budget became a match or no-match conclusion");
            var one = search.advance(1);
            helper.assertTrue(
                    one.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && one.workUsed() == 1 && one.plan().isEmpty(),
                    "One recheck work exposed an unfinished proof as a search result");
            expectSameError(helper, search, failure);

            hatch(helper, fixture.ticket(), HatchKind.ENERGY_INPUT).resources().energy().receiveEnergy(123, false);
            helper.assertTrue(search.dependenciesCurrent(), "FE stock invalidated a retained fixed-demand error");
            expectSameError(helper, search, failure);
            hatch(helper, fixture.ticket(), HatchKind.ITEM_OUTPUT).resources().inventory()
                    .setStackInSlot(0, new ItemStack(Items.STICK));
            expectChangedInputs(helper, search);
            int retainedTools = 0;
            for (int slot = 0; slot < fixture.input().resources().inventory().getSlots(); slot++) {
                var stack = fixture.input().resources().inventory().getStackInSlot(slot);
                if (stack.is(Items.WOODEN_PICKAXE)) {
                    retainedTools += stack.getCount();
                }
            }
            helper.assertTrue(
                    retainedTools == 10 && ((MachineControllerBlockEntity) fixture.ticket().owner()).runningRecipe().isEmpty(),
                    "Retained proof recheck consumed inputs or installed a run");
            helper.succeed();
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void changedItemQuantityInvalidatesTheRetainedFailureProof(GameTestHelper helper) {
        withToolFixture(helper, false, fixture -> {
            var search = retain(helper, fixture);
            fixture.input().resources().inventory().setStackInSlot(0, new ItemStack(Items.COAL, 9));
            expectChangedInputs(helper, search);
            helper.assertTrue(
                    fixture.input().resources().inventory().getStackInSlot(0).getCount() == 9,
                    "Invalidating a retained proof consumed the new input quantity");
            helper.assertTrue(
                    RecipeSearch.begin(fixture.ticket().owner(), fixture.catalog(), Set.of(RECIPE.toString())).isPresent(),
                    "Changed item input could not create a fresh search");
            helper.succeed();
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void unstampedComponentChangeInvalidatesTheRetainedFailureProof(GameTestHelper helper) {
        withToolFixture(helper, false, fixture -> {
            var search = retain(helper, fixture);
            long revision = fixture.input().resources().resourceRevision();
            menuSlots(fixture.input().resources()).getStackInSlot(0)
                    .set(DataComponents.CUSTOM_NAME, Component.literal("changed tool"));
            helper.assertTrue(
                    fixture.input().resources().resourceRevision() == revision,
                    "Fixture did not exercise a component edit without a resource notification");
            expectChangedInputs(helper, search);
            helper.assertTrue(
                    Component.literal("changed tool")
                            .equals(fixture.input().resources().inventory().getStackInSlot(0).get(DataComponents.CUSTOM_NAME)),
                    "Retained failure recheck rewrote live item components");
            helper.succeed();
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void inputModifierFailureDoesNotAcquireAStaticRetentionProof(GameTestHelper helper) {
        withToolFixture(helper, false, fixture -> {
            var source = boundedStaticToolRecipeSource(true);
            source.add("item_callbacks", JsonParser.parseString("""
                    [{"io":"input","row":0,"modifiers":["test:dynamic_input"]}]
                    """));
            var definition = RecipeTestDefinitions.compile(source, helper.getLevel().registryAccess());
            var failure = failCursor(
                    helper,
                    RecipeItemPayments.beginSelectedAllocation(
                            fixture.ticket(),
                            definition.compile(RECIPE, helper.getLevel().registryAccess()),
                            definition,
                            null));
            helper.assertTrue(!failure.retainable(), "Dynamic INPUT modifier received a static item proof");
            var search = fixture.search();
            helper.assertTrue(
                    !search.retainAllocationFailure(failure) && !search.allocationInconclusive(),
                    "Search retained an input-modifier proof without its dynamic context");
            assertToolsUnchanged(helper, fixture);
            helper.succeed();
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void dynamicBatchQuantityDoesNotAcquireAFixedDemandProof(GameTestHelper helper) {
        withToolFixture(helper, false, fixture -> {
            var candidate = fixture.definition().compile(RECIPE, helper.getLevel().registryAccess());
            var cursor = RecipeItemPayments
                    .beginBatchAllocation(fixture.ticket(), candidate, fixture.definition(), 1, false, null);
            var failure = failCursor(helper, cursor);
            helper.assertTrue(
                    !failure.retainable() && !fixture.search().retainAllocationFailure(failure),
                    "A dynamic batch request retained a fixed-demand proof despite its output/admission dependencies");
            helper.assertTrue(failCursor(helper, cursor) == failure, "Terminal batch cursor reran the failed proof");
            var direct = failCursor(
                    helper,
                    RecipeItemPayments.beginAllocation(fixture.ticket(), fixture.definition(), 1, false));
            helper.assertTrue(
                    !direct.retainable(),
                    "An arbitrary-count allocation cursor was marked as a fixed selected-search proof");
            helper.succeed();
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void ordinaryRetryOwnerKeepsOneErrorUntilItsItemInputsChange(GameTestHelper helper) {
        withToolFixture(helper, false, fixture -> {
            var retained = retain(helper, fixture);
            int[] begins = { 0 };
            var coordinator = new ControllerRecipeSearch(new ControllerRecipeSearch.Host() {

                @Override
                public RecipeCatalog catalog(RecipeCatalogRequest request) {
                    return fixture.catalog();
                }

                @Override
                public RecipeSearch beginSearch(RecipeCatalog catalog) {
                    begins[0]++;
                    if (begins[0] == 1) {
                        return retained;
                    }
                    return RecipeSearch.begin(fixture.ticket().owner(), catalog, Set.of(RECIPE.toString())).orElseThrow();
                }

                @Override
                public void started() {
                    helper.fail("Inconclusive allocation bypassed the ordinary retry owner and started a run");
                }

                @Override
                public BlockPos position() {
                    return fixture.ticket().owner().structurePosition();
                }
            }, new ControllerMetrics());
            long now = helper.getLevel().getGameTime();
            boolean errorObserved = false;
            for (int visit = 0; visit < 8; visit++) {
                hatch(helper, fixture.ticket(), HatchKind.ENERGY_INPUT).resources().energy().receiveEnergy(1, false);
                coordinator.wakeIdleRetry(now + visit * 100);
                coordinator.advance(now + visit * 100, visit);
                helper.assertTrue(
                        begins[0] == 1 && coordinator.idleStatus() == RecipeRunStatus.IDLE,
                        "Ordinary retries recreated an unchanged failed search or reported a resource shortage");
                if (errorObserved) {
                    helper.assertTrue(
                            coordinator.idleAppearance() == ControllerAppearanceState.ERROR,
                            "Ordinary retries hid a retained allocation error while its recheck was pending");
                }
                errorObserved |= coordinator.idleAppearance() == ControllerAppearanceState.ERROR;
            }
            helper.assertTrue(errorObserved, "Ordinary failed proof never reached its explicit error state");
            fixture.input().resources().inventory().setStackInSlot(0, new ItemStack(Items.STONE));
            coordinator.advance(now + 1000, 10);
            coordinator.advance(now + 1100, 11);
            helper.assertTrue(begins[0] == 2, "Changed ordinary item inputs did not permit a new search");
            helper.assertTrue(
                    ((MachineControllerBlockEntity) fixture.ticket().owner()).runningRecipe().isEmpty(),
                    "Ordinary failure retry installed a paid run");
            helper.succeed();
        });
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "allocation_failure", timeoutTicks = 100)
    public static void factoryRetryOwnerKeepsOneErrorAcrossWakeNotifications(GameTestHelper helper) {
        withToolFixture(helper, true, fixture -> {
            var factory = (FactoryControllerBlockEntity) fixture.ticket().owner();
            var retained = retain(helper, fixture);
            factory.threadConfiguration().replaceRuntime(
                    new FactoryScheduler(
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
                                            UpgradeSnapshot.identity(0)))));
            int[] begins = { 0 };
            long[] now = { helper.getLevel().getGameTime() };
            var coordinator = new FactorySearchCoordinator(
                    factory.threadConfiguration(),
                    new FactorySearchCoordinator.Host() {

                        @Override
                        public boolean available() {
                            return true;
                        }

                        @Override
                        public long gameTime() {
                            return now[0];
                        }

                        @Override
                        public boolean hasRuns(String threadId) {
                            return false;
                        }

                        @Override
                        public boolean startAllowed(String threadId) {
                            return true;
                        }

                        @Override
                        public RecipeSearch beginSearch(String threadId, RecipeCatalog catalog, Set<String> allowed, RecipeSearch.LockedRestart restart, RecipeSearch.IndexContinuation continuation, RecipeCatalogRequest request) {
                            begins[0]++;
                            if (begins[0] == 1) {
                                return retained;
                            }
                            return RecipeSearch.begin(factory, catalog, Set.of(RECIPE.toString())).orElseThrow();
                        }

                        @Override
                        public int parallelLimit(String threadId) {
                            return 1;
                        }

                        @Override
                        public int maximumUpgradeRuns() {
                            return 1;
                        }

                        @Override
                        public MachineRecipe definitionForStart(RecipeStartPlan plan) {
                            helper.fail("Factory retained failure unexpectedly selected a plan");
                            return null;
                        }

                        @Override
                        public FactoryRecipeStarter.Result startSingle(String threadId, RecipeStartPlan plan, int workBudget) {
                            throw new AssertionError("Factory retained failure reached single startup");
                        }

                        @Override
                        public FactoryParallelStarter.Result startParallel(String threadId, RecipeStartPlan plan, int count, int workBudget) {
                            throw new AssertionError("Factory retained failure reached parallel startup");
                        }
                    });
            var metrics = new ControllerMetrics();
            for (int visit = 0; visit < 8; visit++) {
                now[0] += 100;
                hatch(helper, fixture.ticket(), HatchKind.ENERGY_INPUT).resources().energy().receiveEnergy(1, false);
                coordinator.wakeRetries();
                coordinator.advance(fixture.catalog(), metrics, visit);
                helper.assertTrue(
                        begins[0] == 1 && factory.threadConfiguration().scheduler().channel(THREAD)
                                .reason() == FactoryThreadState.Reason.CHECK_ERROR,
                        "Factory notifications recreated an unchanged failed proof or hid CHECK_ERROR");
            }
            fixture.input().resources().inventory().setStackInSlot(0, new ItemStack(Items.STONE));
            now[0] += 100;
            coordinator.advance(fixture.catalog(), metrics, 10);
            now[0] += 100;
            coordinator.advance(fixture.catalog(), metrics, 11);
            helper.assertTrue(begins[0] == 2, "Changed factory item inputs did not permit a new search");
            helper.succeed();
        });
    }

    private record Fixture(
                           RecipeExecutionTicket ticket,
                           MachineHatchBlockEntity input,
                           MachineRecipe definition,
                           RecipeCatalog catalog) {

        RecipeSearch search() {
            return RecipeSearch.begin(ticket.owner(), catalog, Set.of(RECIPE.toString())).orElseThrow();
        }
    }

    private static RecipeStartPlan inputPlan(Fixture fixture) {
        return RecipeStartPlan.prepared(
                fixture.ticket(),
                fixture.catalog(),
                fixture.catalog().recipes().candidates().getFirst(),
                List.of(),
                List.of(),
                1,
                null);
    }

    private static int inputLimit(GameTestHelper helper, RecipeStartPlan plan, int request) {
        var progress = plan.prepareInputLimit(request, 0);
        helper.assertTrue(progress.workUsed() == 0, "Zero budget consumed input admission work");
        for (int visit = 0; !progress.complete() && visit < 8192; visit++) {
            helper.assertTrue(progress.maximum() == 0, "Pending input admission exposed a partial maximum");
            progress = plan.prepareInputLimit(request, 1);
            helper.assertTrue(progress.workUsed() <= 1, "Input admission exceeded its remaining owner budget");
        }
        helper.assertTrue(progress.complete(), "Input admission did not complete its bounded one-work slices");

        return progress.maximum();
    }

    private static void resumeAdmissionOnLaterTicks(GameTestHelper helper, Fixture fixture, long started, int visits, IntSupplier advance, int expected) {
        helper.runAfterDelay(1, () -> {
            helper.assertTrue(helper.getLevel().getGameTime() > started, "Admission did not cross a real game tick");
            int result = advance.getAsInt();
            helper.assertTrue(
                    fixture.input().resources().inventory().getStackInSlot(0).getCount() == 8,
                    "Resuming read-only admission consumed physical inputs");
            if (fixture.ticket().owner() instanceof MachineControllerBlockEntity ordinary) {
                helper.assertTrue(ordinary.runningRecipe().isEmpty(), "Pending ordinary admission installed a run");
            } else {
                helper.assertTrue(
                        ((FactoryControllerBlockEntity) fixture.ticket().owner()).runState().view().isEmpty(),
                        "Pending factory admission installed a run");
            }
            if (result < 0) {
                helper.assertTrue(visits < 64, "Admission did not finish within its bounded tick visits");
                resumeAdmissionOnLaterTicks(helper, fixture, started, visits + 1, advance, expected);
                return;
            }
            helper.assertTrue(result == expected, "Resumed admission changed its physical maximum: " + result);
            helper.succeed();
        });
    }

    private static void expectStaleInputAdmission(GameTestHelper helper, RecipeStartPlan plan) {
        try {
            plan.prepareInputLimit(8, 32);
            helper.fail("An invalid input plan resumed its old capacity proof");
        } catch (UpgradeRecipeCheckHandlers.StaleException expected) {
            // The caller must capture a new plan; a stale proof is not a shortage.
        }
    }

    private static Fixture fixedInputFixture(GameTestHelper helper, Fixture fixture) {
        var source = coalRecipeSource();
        source.add("inputs", JsonParser.parseString("""
                [{"stack":{"id":"minecraft:coal"},"amount":2,"parallel_unaffected":true}]
                """));
        var definition = RecipeTestDefinitions.compile(source, helper.getLevel().registryAccess());
        var candidate = definition.compile(RECIPE, helper.getLevel().registryAccess());
        var catalog = RecipeCatalog.fromDefinitions(
                MACHINE,
                List.of(candidate),
                Map.of(RECIPE.toString(), definition),
                () -> true,
                null,
                List.of());

        return new Fixture(fixture.ticket(), fixture.input(), definition, catalog);
    }

    private static void withFixture(GameTestHelper helper, boolean factory, Consumer<Fixture> test) {
        var original = RecipeResourceRegressionGameTests.build(helper, factory);
        var input = hatch(helper, original, HatchKind.ITEM_INPUT);
        input.resources().inventory().setStackInSlot(0, new ItemStack(Items.COAL, 8));
        helper.runAfterDelay(2, () -> {
            settle(helper, original.owner());
            var ticket = RecipeExecutionTicket.captureForSearch(original.owner()).orElseThrow();
            var source = coalRecipeSource();
            var definition = RecipeTestDefinitions.compile(source, helper.getLevel().registryAccess());
            var candidate = definition.compile(RECIPE, helper.getLevel().registryAccess());
            var catalog = RecipeCatalog.fromDefinitions(
                    MACHINE,
                    List.of(candidate),
                    Map.of(RECIPE.toString(), definition),
                    () -> true,
                    null,
                    List.of());
            test.accept(new Fixture(ticket, input, definition, catalog));
        });
    }

    private static void withToolFixture(GameTestHelper helper, boolean factory, Consumer<Fixture> test) {
        withToolFixture(helper, factory, true, test);
    }

    private static void withToolFixture(GameTestHelper helper, boolean factory, boolean subsetConflict, Consumer<Fixture> test) {
        var original = RecipeResourceRegressionGameTests.build(helper, factory);
        var inputPosition = original.owner().structurePosition().offset(-1, 0, 1);
        helper.getLevel()
                .setBlockAndUpdate(inputPosition, MachineRegistries.HATCHES.get("item_input_bus_huge").get().defaultBlockState());
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(inputPosition);
        helper.assertTrue(
                input.resources().inventory().getSlots() >= 12,
                "Tool allocation fixture needs a twelve-slot input bus");
        for (int slot = 0; slot < 10; slot++) {
            input.resources().inventory().setStackInSlot(slot, new ItemStack(Items.WOODEN_PICKAXE));
        }
        if (subsetConflict) {
            input.resources().inventory().setStackInSlot(10, new ItemStack(Items.WOODEN_SWORD));
            input.resources().inventory().setStackInSlot(11, new ItemStack(Items.WOODEN_SWORD));
        }
        helper.runAfterDelay(2, () -> {
            settle(helper, original.owner());
            var ticket = RecipeExecutionTicket.captureForSearch(original.owner()).orElseThrow();
            var source = boundedStaticToolRecipeSource(subsetConflict);
            var definition = RecipeTestDefinitions.compile(source, helper.getLevel().registryAccess());
            var candidate = definition.compile(RECIPE, helper.getLevel().registryAccess());
            var catalog = RecipeCatalog.fromDefinitions(
                    MACHINE,
                    List.of(candidate),
                    Map.of(RECIPE.toString(), definition),
                    () -> true,
                    null,
                    List.of());
            test.accept(new Fixture(ticket, input, definition, catalog));
        });
    }

    private static RecipeSearch retain(GameTestHelper helper, Fixture fixture) {
        var search = fixture.search();
        var failure = failSearch(helper, search);
        helper.assertTrue(
                failure.retainable() && search.allocationInconclusive(),
                "Search did not retain its static tool allocation failure");
        return search;
    }

    private static JsonObject coalRecipeSource() {
        var source = JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":20,
                 "inputs":[{"stack":{"id":"minecraft:coal"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """).getAsJsonObject();
        return source;
    }

    private static JsonObject boundedStaticToolRecipeSource(boolean subsetConflict) {
        var source = JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":20,
                 "inputs":[],"outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}],
                 "item_payments":{"tools":[]}}
                """).getAsJsonObject();
        var inputs = source.getAsJsonArray("inputs");
        var tools = source.getAsJsonObject("item_payments").getAsJsonArray("tools");
        for (int row = 0; row < 11; row++) {
            inputs.add(JsonParser.parseString("""
                    {"stack":{"id":"minecraft:wooden_pickaxe"},"amount":1}
                    """));
            tools.add(JsonParser.parseString("""
                    {"row":%d,"durability":1000}
                    """.formatted(row)));
        }
        if (subsetConflict) {
            // The sword's cheap operation makes the root minimum-durability bound
            // optimistic for pickaxes as well. Both total and matching-subset bounds
            // are feasible, but eleven 1000-durability pickaxe rows still share only
            // ten actual one-use tools. Necessary feasibility is not an exact witness;
            // the bounded enumeration must continue to its explicit proof limit.
            inputs.add(JsonParser.parseString("""
                    {"stack":{"id":"minecraft:wooden_sword"},"amount":1}
                    """));
            tools.add(JsonParser.parseString("""
                    {"row":11,"durability":1}
                    """));
        }
        return source;
    }

    private static void assertToolsUnchanged(GameTestHelper helper, Fixture fixture) {
        for (int slot = 0; slot < 10; slot++) {
            var stack = fixture.input().resources().inventory().getStackInSlot(slot);
            helper.assertTrue(
                    stack.is(Items.WOODEN_PICKAXE) && stack.getCount() == 1 && stack.getDamageValue() == 0,
                    "Read-only tool shortage proof changed an input stack");
        }
        boolean running = fixture.ticket().owner() instanceof MachineControllerBlockEntity ordinary ? ordinary
                .runningRecipe()
                .isPresent() : !((FactoryControllerBlockEntity) fixture.ticket().owner()).runState().view().isEmpty();
        helper.assertTrue(!running, "Read-only tool shortage proof installed a paid run");
    }

    private static RecipeItemPayments.AllocationCursor selectedCursor(Fixture fixture) {
        return RecipeItemPayments.beginSelectedAllocation(
                fixture.ticket(),
                fixture.catalog().recipes().candidates().getFirst(),
                fixture.definition(),
                null);
    }

    private static RecipeItemPayments.InconclusiveAllocationException failCursor(GameTestHelper helper, RecipeItemPayments.AllocationCursor cursor) {
        try {
            cursor.advance(1_000_100);
        } catch (RecipeItemPayments.InconclusiveAllocationException failure) {
            return failure;
        }
        helper.fail("Bounded tool proof did not reach its explicit limit");
        throw new AssertionError("Missing bounded allocation failure");
    }

    private static RecipeItemPayments.InconclusiveAllocationException failSearch(GameTestHelper helper, RecipeSearch search) {
        // The proof's own million-step ceiling excludes search capture, candidate
        // screening and preparation. Resume the same actual search if that setup
        // exhausts the first enclosing visit before the typed proof limit.
        for (int visit = 0; visit < 4; visit++) {
            try {
                var result = search.advance(1_000_100);
                helper.assertTrue(
                        result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && result.workUsed() > 0,
                        "The bounded tool search must continue to its typed failure, not " + result.status() + "; work=" + result
                                .workUsed() + ", total=" + search.totalWork());
            } catch (RecipeItemPayments.InconclusiveAllocationException failure) {
                return failure;
            }
        }
        helper.fail("Actual candidate search did not surface its bounded tool proof error");
        throw new AssertionError("Missing bounded search failure");
    }

    private static void expectSameError(GameTestHelper helper, RecipeSearch search, RecipeItemPayments.InconclusiveAllocationException expected) {
        for (int visit = 0; visit < 256; visit++) {
            try {
                var result = search.advance(1);
                helper.assertTrue(
                        result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && result.workUsed() <= 1 && result.plan().isEmpty(),
                        "Retained failure became NO_MATCH or SELECTED before its proof completed");
            } catch (RecipeItemPayments.InconclusiveAllocationException actual) {
                helper.assertTrue(actual == expected, "Unchanged retained failure reran or replaced the terminal proof");
                return;
            }
        }
        helper.fail("Unchanged item proof did not complete its bounded recheck");
    }

    private static void expectChangedInputs(GameTestHelper helper, RecipeSearch search) {
        for (int visit = 0; visit < 256; visit++) {
            try {
                var result = search.advance(1);
                helper.assertTrue(
                        result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && result.plan().isEmpty(),
                        "Changed input proof produced a match or no-match before invalidation");
            } catch (RecipeSearchInvalidation invalid) {
                helper.assertTrue(
                        invalid.firstFence() != null && invalid.firstFence().fence() == RecipeExecutionTicket.Fence.HATCH_CONTENTS,
                        "Changed retained item proof lost its PORT_CONTENTS diagnostic: " + invalid);
                return;
            }
        }
        helper.fail("Changed retained input proof never invalidated");
    }

    private static void settle(GameTestHelper helper, StructureService.StructureSubject owner) {
        for (int visit = 0; visit < 200; visit++) {
            var registration = owner.structureRegistration();
            if (registration != null && registration.canCommit(helper.getLevel())) {
                return;
            }
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
        }
        helper.fail("Allocation-failure fixture structure did not settle");
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, RecipeExecutionTicket ticket, HatchKind kind) {
        var position = ticket.hatches().stream().filter(hatch -> hatch.kind() == kind).findFirst().orElseThrow().position();
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(position);
    }
}
