package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterCustomization.PreparationBinding;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;

import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecipeScriptCallbacksTest {

    private static final ResourceLocation ADAPTER = ResourceLocation.parse("kubejs:adapter_checker");
    private static final ResourceLocation INLINE = ResourceLocation.parse("kubejs:recipe_checker");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:recipe");
    private static final ResourceLocation SKIPPED = ResourceLocation.parse("mmcece:skipped");
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:machine");
    private static final RecipeItemCallbacks.Checker CHECKER = (context, item) -> true;

    private static final RecipeAdapterImport IMPORT = new RecipeAdapterImport("probe", ADAPTER, List.of(), true, 1, 0, 0);

    @BeforeEach
    @AfterEach
    void reset() {
        RecipeScriptCallbacks.reset();
    }

    @Test
    void closingCaptureKeepsThePreparedSnapshotAndDoesNotPublishUnselectedFunctions() {
        long generation = RecipeScriptCallbacks.begin();
        var selection = RecipeScriptCallbacks.select(generation);
        selection.accept(RECIPE, declaration(), checkerBindings(CHECKER));
        var staged = selection.snapshot();
        RecipeScriptCallbacks.end(generation);

        assertTrue(staged.active());
        assertTrue(RecipeScriptCallbacks.isCurrent(staged));
        assertSame(CHECKER, staged.checkers().get(INLINE));
        assertThrows(IllegalStateException.class, selection::snapshot);
        assertTrue(withoutRecipeCapture().checkers().isEmpty());
    }

    @Test
    void newGenerationWithNoAcceptedRecipesCanRemoveOldFunctions() {
        var selection = RecipeScriptCallbacks.select(RecipeScriptCallbacks.begin());
        selection.accept(RECIPE, declaration(), checkerBindings(CHECKER));
        var previous = selection.snapshot();
        RecipeScriptCallbacks.beginAdapters();

        var next = withoutRecipeCapture();
        assertTrue(next.active());
        assertTrue(next.checkers().isEmpty());
        assertFalse(RecipeScriptCallbacks.isCurrent(previous));
        assertThrows(IllegalStateException.class, () -> RecipeScriptCallbacks.install(previous));
        // Installing is a server-thread operation. This unit test verifies the
        // staged empty snapshot and stale-generation fence without a live server.
        assertThrows(IllegalStateException.class, () -> RecipeScriptCallbacks.install(next));
    }

    @Test
    void resetInvalidatesStagedCallbacksAndClearsAdapterBindings() {
        RecipeScriptCallbacks.beginAdapters();
        captureAdapter(event -> event.setParallelism(2));
        var selection = adapterOnly();
        var target = new RecipePreparationHandlers.Source(MACHINE, RECIPE);
        var derived = new RecipePreparationHandlers.DerivedRecipe(target, Optional.empty(), List.of(adapterBinding()));
        selection.acceptDerived(declaration(), IMPORT, derived);
        var staged = selection.snapshot();
        RecipeScriptCallbacks.reset();

        assertFalse(RecipeScriptCallbacks.isCurrent(staged));
        assertFalse(withoutRecipeCapture().active());
        assertTrue(withoutRecipeCapture().preparation().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> adapterOnly().acceptDerived(declaration(), IMPORT, derived));
    }

    @Test
    void endingOlderCaptureKeepsCurrentGenerationOpen() {
        long older = RecipeScriptCallbacks.begin();
        long current = RecipeScriptCallbacks.begin();
        RecipeScriptCallbacks.end(older);

        assertThrows(IllegalStateException.class, () -> RecipeScriptCallbacks.select(older));
        assertTrue(RecipeScriptCallbacks.select(current).snapshot().active());
    }

    @Test
    void onlyTheWinningSubmissionContributesFunctionsForEqualDeclarations() {
        long generation = RecipeScriptCallbacks.begin();
        var first = new RecipeScriptSources.Candidate(RECIPE, declaration(), checkerBindings(CHECKER));
        var losing = new RecipeScriptSources.Candidate(
                RECIPE,
                declaration(),
                new RecipeScriptCallbacks.Bindings(
                        Map.of(INLINE, (context, item) -> false),
                        Map.of(INLINE, (context, item) -> item),
                        Map.of(INLINE, (context, item) -> null),
                        List.of(lifecycleHandler(RECIPE)),
                        List.of(preparationHandler(RECIPE))));
        var unguarded = new RecipeScriptSources.Candidate(RECIPE, declaration(), RecipeScriptCallbacks.Bindings.EMPTY);
        assertEquals(first.source(), losing.source());
        var selection = RecipeScriptCallbacks.select(generation);
        selection.accept(first.id(), first.source(), first.bindings());
        var staged = selection.snapshot();
        assertSame(CHECKER, staged.checkers().get(INLINE));
        assertTrue(staged.modifiers().isEmpty());
        assertTrue(staged.inputModifiers().isEmpty());
        assertTrue(staged.lifecycle().isEmpty());
        assertTrue(staged.preparation().isEmpty());

        var next = RecipeScriptCallbacks.select(generation);
        next.accept(unguarded.id(), unguarded.source(), unguarded.bindings());
        assertTrue(next.snapshot().checkers().isEmpty());
    }

    @Test
    void sharedItemCallbacksRemainAfterAConflictingCandidateAndBeyondTheFormerLimit() {
        var selection = RecipeScriptCallbacks.select(RecipeScriptCallbacks.begin());
        var bindings = checkerBindings(CHECKER);
        for (int index = 0; index < 1025; index++) {
            selection.accept(recipe(index), declaration(), bindings);
        }
        var conflicting = new RecipeScriptCallbacks.Bindings(
                Map.of(INLINE, (context, item) -> false),
                Map.of(),
                Map.of(),
                List.of(lifecycleHandler(RECIPE)),
                List.of(preparationHandler(RECIPE)));
        assertThrows(IllegalArgumentException.class, () -> selection.accept(RECIPE, declaration(), conflicting));
        selection.accept(SKIPPED, declaration(), bindings);

        var staged = selection.snapshot();
        assertSame(CHECKER, staged.checkers().get(INLINE));
        assertTrue(staged.preparation().isEmpty());
        assertTrue(staged.lifecycle().isEmpty());
    }

    @Test
    void adapterPreparationInheritsInSourceOrderAndDeduplicatesSharedBindings() {
        RecipeScriptCallbacks.beginAdapters();
        RecipePreparationEvents.Handler callback = event -> event.setParallelism(2);
        captureAdapter(callback);
        var selection = RecipeScriptCallbacks.select(RecipeScriptCallbacks.begin());
        var guard = preparationHandler(RECIPE);
        selection.accept(
                RECIPE,
                declaration(),
                new RecipeScriptCallbacks.Bindings(
                        Map.of(),
                        Map.of(),
                        Map.of(),
                        List.of(lifecycleHandler(RECIPE)),
                        List.of(guard)));
        var source = new RecipePreparationHandlers.Source(MACHINE, RECIPE);
        var first = new RecipePreparationHandlers.Source(ResourceLocation.parse("test:first"), recipe(1));
        var second = new RecipePreparationHandlers.Source(ResourceLocation.parse("test:second"), recipe(2));
        selection.acceptDerived(
                declaration(),
                IMPORT,
                new RecipePreparationHandlers.DerivedRecipe(first, Optional.of(source), List.of(adapterBinding())));
        selection.acceptDerived(
                declaration(),
                IMPORT,
                new RecipePreparationHandlers.DerivedRecipe(second, Optional.of(first), List.of(adapterBinding())));

        var snapshot = selection.snapshot();
        assertEquals(1, snapshot.lifecycle().size());
        assertEquals(5, snapshot.preparation().size());
        assertEquals(guard, snapshot.preparation().getFirst());
        assertSame(guard.callback(), snapshot.preparation().get(1).callback());
        assertEquals(first.recipe(), snapshot.preparation().get(2).recipe());
        assertSame(callback, snapshot.preparation().get(2).callback());
        assertTrue(snapshot.preparation().get(2).factoryOnly());
        assertEquals(second.recipe(), snapshot.preparation().getLast().recipe());
        assertSame(callback, snapshot.preparation().getLast().callback());
        var decision = new RecipePreparationEvents.Event(null, RecipePreparationEvents.Type.POST_CHECK, 8);
        snapshot.preparation().getLast().callback().handle(decision);
        assertEquals(2, decision.getParallelism());
    }

    @Test
    void missingAdapterBindingRejectsOnlyTheCandidateAndCannotInstallAStaleSnapshot() {
        RecipeScriptCallbacks.beginAdapters();
        RecipePreparationEvents.Handler callback = event -> event.preventProgressing("paused");
        captureAdapter(callback);
        var selection = adapterOnly();
        var target = new RecipePreparationHandlers.Source(MACHINE, RECIPE);
        var derived = new RecipePreparationHandlers.DerivedRecipe(target, Optional.empty(), List.of(adapterBinding()));
        assertTrue(selection.snapshot().preparation().isEmpty());
        selection.acceptDerived(declaration(), IMPORT, derived);
        var staged = selection.snapshot();
        assertSame(callback, staged.preparation().getFirst().callback());

        RecipeScriptCallbacks.beginAdapters();
        var next = adapterOnly();
        long epoch = RecipePreparationHandlers.epoch();
        assertThrows(IllegalArgumentException.class, () -> next.acceptDerived(declaration(), IMPORT, derived));
        assertEquals(epoch, RecipePreparationHandlers.epoch());
        assertTrue(next.snapshot().preparation().isEmpty());
        assertThrows(IllegalStateException.class, () -> RecipeScriptCallbacks.install(staged));
    }

    @Test
    void adapterOnlyCaptureKeepsOneSharedBindingPerAcceptedTarget() {
        RecipeScriptCallbacks.beginAdapters();
        RecipePreparationEvents.Handler callback = event -> event.setParallelism(1);
        captureAdapter(callback);
        var selection = adapterOnly();
        var parent = new RecipePreparationHandlers.Source(MACHINE, recipe(0));
        for (int i = 0; i < 1025; i++) {
            selection.acceptDerived(
                    declaration(),
                    IMPORT,
                    new RecipePreparationHandlers.DerivedRecipe(
                            new RecipePreparationHandlers.Source(MACHINE, recipe(i)),
                            i == 0 ? Optional.empty() : Optional.of(parent),
                            List.of(adapterBinding())));
        }
        var snapshot = selection.snapshot();
        assertTrue(snapshot.active());
        assertEquals(1025, snapshot.preparation().size());
        assertEquals(
                1025,
                snapshot.preparation().stream().map(RecipePreparationHandlers.Handler::recipe).distinct().count());
        assertTrue(snapshot.preparation().stream().allMatch(handler -> handler.callback() == callback));
    }

    private static RecipeScriptCallbacks.Selection adapterOnly() {
        return RecipeScriptCallbacks.select(RecipeScriptSources.NO_CALLBACK_GENERATION);
    }

    private static void captureAdapter(RecipePreparationEvents.Handler callback) {
        RecipeScriptCallbacks.captureAdapter(
                IMPORT,
                new RecipeScriptCallbacks.AdapterBindings(RecipeScriptCallbacks.Bindings.EMPTY, Map.of(ADAPTER, callback)));
    }

    private static PreparationBinding adapterBinding() {
        return new PreparationBinding(ADAPTER, RecipePreparationEvents.Type.POST_CHECK, true);
    }

    private static MachineRecipeDeclaration declaration() {
        return new MachineRecipeDeclaration(
                MACHINE,
                0,
                1,
                new RecipeResources(List.of()),
                Optional.empty(),
                Optional.empty(),
                0,
                RecipeSelectors.NONE,
                RecipeExecutionOptions.NONE,
                new RecipeScriptOptions(
                        List.of(),
                        List.of(
                                new RecipeScriptOptions.ItemCallbacks(
                                        RecipeModifier.Io.INPUT,
                                        0,
                                        Optional.of(INLINE),
                                        List.of(INLINE)))),
                IngredientArrayData.NONE,
                TriggeredResourceData.NONE,
                List.of(),
                false);
    }

    private static RecipeScriptCallbacks.Bindings checkerBindings(RecipeItemCallbacks.Checker checker) {
        return new RecipeScriptCallbacks.Bindings(Map.of(INLINE, checker), Map.of(), Map.of(), List.of(), List.of());
    }

    private static RecipeDeclaredObservers.Handler lifecycleHandler(ResourceLocation recipe) {
        return new RecipeDeclaredObservers.Handler(
                INLINE,
                MACHINE,
                recipe,
                RecipeLifecycleEvents.Type.STARTED,
                false,
                event -> {});
    }

    private static RecipePreparationHandlers.Handler preparationHandler(ResourceLocation recipe) {
        return new RecipePreparationHandlers.Handler(
                INLINE,
                MACHINE,
                recipe,
                RecipePreparationEvents.Type.PRE_CHECK,
                false,
                event -> {});
    }

    private static ResourceLocation recipe(int index) {
        return ResourceLocation.fromNamespaceAndPath("mmcece", "recipe_" + index);
    }

    private static RecipeScriptCallbacks.Snapshot withoutRecipeCapture() {
        return adapterOnly().snapshot();
    }
}
