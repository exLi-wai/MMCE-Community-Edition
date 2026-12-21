package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.TriggeredResourceData;
import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.api.recipe.RecipeExecutionOptions;
import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RecipeLifecycleEvents;
import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterCustomization.PreparationBinding;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.ArrayList;

class RecipeScriptCallbacksTest {
  private static final ResourceLocation ADAPTER = ResourceLocation.parse("kubejs:adapter_checker");
  private static final ResourceLocation INLINE = ResourceLocation.parse("kubejs:recipe_checker");
  private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece:recipe");
  private static final ResourceLocation SKIPPED = ResourceLocation.parse("mmcece:skipped");
  private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:machine");
  private static final RecipeItemCallbacks.Checker CHECKER = (context, item) -> true;

  private final Map<ResourceLocation, MachineRecipeDeclaration> selected = new HashMap<>();

  @BeforeEach
  @AfterEach
  void reset() {
    RecipeScriptCallbacks.reset();
  }

  @Test
  void adapterOnlySnapshotIsEligibleForCatalogInstallation() {
    RecipeScriptCallbacks.beginAdapters();
    RecipeScriptCallbacks.adapterChecker(ADAPTER, CHECKER);

    var snapshot = withoutRecipeCapture();
    assertTrue(snapshot.active());
    assertTrue(RecipeScriptCallbacks.isCurrent(snapshot));
    assertSame(CHECKER, snapshot.checkers().get(ADAPTER));
  }

  @Test
  void finishingRecipeCaptureRetainsTheStagedCallbacksAndReleasesCapture() {
    RecipeScriptCallbacks.beginAdapters();
    RecipeScriptCallbacks.adapterChecker(ADAPTER, CHECKER);
    long generation = RecipeScriptCallbacks.begin(selected::get);
    captureSelected(RECIPE, checkerBindings(CHECKER));
    var staged = RecipeScriptCallbacks.snapshot(generation, Set.of(RECIPE));
    RecipeScriptCallbacks.end(generation);

    assertTrue(staged.active());
    assertTrue(RecipeScriptCallbacks.isCurrent(staged));
    assertSame(CHECKER, staged.checkers().get(ADAPTER));
    assertSame(CHECKER, staged.checkers().get(INLINE));
    assertThrows(IllegalStateException.class, () -> RecipeScriptCallbacks.snapshot(generation, Set.of(RECIPE)));
    assertEquals(Set.of(ADAPTER), withoutRecipeCapture().checkers().keySet());
  }

  @Test
  void newAdapterGenerationCanRemoveCallbacksWithoutARecipeEvent() {
    RecipeScriptCallbacks.beginAdapters();
    RecipeScriptCallbacks.adapterChecker(ADAPTER, CHECKER);
    long generation = RecipeScriptCallbacks.begin(selected::get);
    captureSelected(RECIPE, checkerBindings(CHECKER));
    var previous = RecipeScriptCallbacks.snapshot(generation, Set.of(RECIPE));
    RecipeScriptCallbacks.end(generation);
    RecipeScriptCallbacks.beginAdapters();

    var next = withoutRecipeCapture();
    assertTrue(next.active());
    assertTrue(next.checkers().isEmpty());
    assertFalse(RecipeScriptCallbacks.isCurrent(previous));
  }

  @Test
  void resetInvalidatesStagedCallbacksAndClearsAdapters() {
    RecipeScriptCallbacks.beginAdapters();
    RecipeScriptCallbacks.adapterChecker(ADAPTER, CHECKER);
    var previous = withoutRecipeCapture();
    RecipeScriptCallbacks.reset();

    assertFalse(RecipeScriptCallbacks.isCurrent(previous));
    assertFalse(withoutRecipeCapture().active());
    assertTrue(withoutRecipeCapture().checkers().isEmpty());
  }

  @Test
  void snapshotKeepsOnlyInlineCallbacksFromAcceptedScriptDeclarations() {
    var shared = ResourceLocation.parse("kubejs:shared_checker");
    RecipeScriptCallbacks.beginAdapters();
    RecipeScriptCallbacks.adapterChecker(ADAPTER, CHECKER);
    long generation = RecipeScriptCallbacks.begin(selected::get);
    var retained = new RecipePreparationHandlers.Handler(
        shared,
        MACHINE,
        RECIPE,
        RecipePreparationEvents.Type.PRE_CHECK,
        false,
        event -> {
        });
    captureSelected(
        RECIPE,
        new RecipeScriptCallbacks.Bindings(Map.of(shared, CHECKER), Map.of(), Map.of(), List.of(), List.of(retained)));
    captureSelected(
        SKIPPED,
        new RecipeScriptCallbacks.Bindings(
            Map.of(INLINE, CHECKER, shared, (context, item) -> false),
            Map.of(INLINE, (context, item) -> item),
            Map.of(INLINE, (context, item) -> null),
            List.of(lifecycleHandler(SKIPPED)),
            List.of(preparationHandler(SKIPPED))));

    var snapshot = RecipeScriptCallbacks.snapshot(generation, Set.of(RECIPE));

    assertEquals(Set.of(ADAPTER, shared), snapshot.checkers().keySet());
    assertSame(CHECKER, snapshot.checkers().get(shared));
    assertTrue(snapshot.modifiers().isEmpty());
    assertTrue(snapshot.inputModifiers().isEmpty());
    assertTrue(snapshot.lifecycle().isEmpty());
    assertEquals(List.of(retained), snapshot.preparation());
  }

  @Test
  void endingAnOlderCaptureKeepsTheCurrentGenerationOpen() {
    long older = RecipeScriptCallbacks.begin(selected::get);
    long current = RecipeScriptCallbacks.begin(selected::get);
    RecipeScriptCallbacks.end(older);
    captureSelected(RECIPE, checkerBindings(CHECKER));

    assertThrows(IllegalStateException.class, () -> RecipeScriptCallbacks.snapshot(older, Set.of(RECIPE)));
    assertSame(CHECKER, RecipeScriptCallbacks.snapshot(current, Set.of(RECIPE)).checkers().get(INLINE));
    assertTrue(withoutRecipeCapture().checkers().isEmpty());
  }

  @Test
  void keepsSharedCallbacksBeyondTheFormerRegistrationLimit() {
    long generation = RecipeScriptCallbacks.begin(selected::get);
    for (int index = 0; index < 1025; index++) {
      captureSelected(recipe(index), checkerBindings(CHECKER));
    }
    var staged = RecipeScriptCallbacks.snapshot(generation, Set.of(recipe(1024)));
    assertSame(CHECKER, staged.checkers().get(INLINE));

    RecipeScriptCallbacks.end(generation);
    RecipeScriptCallbacks.adapterChecker(ADAPTER, CHECKER);
    assertSame(CHECKER, staged.checkers().get(INLINE));
    assertSame(CHECKER, withoutRecipeCapture().checkers().get(ADAPTER));
  }

  @Test
  void onlyTheWinningSameIdDeclarationContributesCallbacksEvenWhenTheValuesAreEqual() {
    long generation = RecipeScriptCallbacks.begin(selected::get);
    var guarded = declaration();
    var other = declaration();
    var unguarded = declaration();
    var guard = preparationHandler(RECIPE);
    RecipeScriptCallbacks.capture(
        RECIPE,
        guarded,
        new RecipeScriptCallbacks.Bindings(Map.of(), Map.of(), Map.of(), List.of(), List.of(guard)));
    RecipeScriptCallbacks.capture(RECIPE, other, checkerBindings(CHECKER));
    RecipeScriptCallbacks.capture(
        RECIPE,
        unguarded,
        new RecipeScriptCallbacks.Bindings(Map.of(), Map.of(), Map.of(), List.of(), List.of()));

    selected.put(RECIPE, guarded);
    var first = RecipeScriptCallbacks.snapshot(generation, Set.of(RECIPE));
    assertEquals(List.of(guard), first.preparation());
    assertTrue(first.checkers().isEmpty());

    selected.put(RECIPE, other);
    var second = RecipeScriptCallbacks.snapshot(generation, Set.of(RECIPE));
    assertTrue(second.preparation().isEmpty());
    assertSame(CHECKER, second.checkers().get(INLINE));

    selected.put(RECIPE, unguarded);
    var third = RecipeScriptCallbacks.snapshot(generation, Set.of(RECIPE));
    assertTrue(third.preparation().isEmpty());
    assertTrue(third.checkers().isEmpty());
  }

  @Test
  void adapterLifecycleAndPreparationCallbacksCoexistWithLargeInlineSets() {
    RecipeScriptCallbacks.beginAdapters();
    RecipeScriptCallbacks.adapterChecker(ADAPTER, CHECKER);
    RecipeScriptCallbacks.adapterModifier(ADAPTER, (context, item) -> item);
    RecipeScriptCallbacks.adapterInputModifier(ADAPTER, (context, item) -> null);
    long generation = RecipeScriptCallbacks.begin(selected::get);
    captureSelected(
        RECIPE,
        new RecipeScriptCallbacks.Bindings(
            Map.of(),
            Map.of(INLINE, (context, item) -> item),
            Map.of(INLINE, (context, item) -> null),
            List.of(lifecycleHandler(RECIPE)),
            List.of(preparationHandler(RECIPE))));
    for (int index = 0; index < 1025; index++) {
      captureSelected(recipe(index), checkerBindings(CHECKER));
    }
    captureSelected(SKIPPED, checkerBindings(CHECKER));
    var snapshot = RecipeScriptCallbacks.snapshot(generation, Set.of(RECIPE, SKIPPED));
    assertEquals(1, snapshot.lifecycle().size());
    assertEquals(1, snapshot.preparation().size());

    RecipeScriptCallbacks.end(generation);
    long nextGeneration = RecipeScriptCallbacks.begin(selected::get);
    captureSelected(RECIPE, checkerBindings(CHECKER));
    assertEquals(
        Set.of(ADAPTER, INLINE),
        RecipeScriptCallbacks.snapshot(nextGeneration, Set.of(RECIPE)).checkers().keySet());
  }

  @Test
  void winningDeclarationReplacesEarlierCallbacksEvenAfterManyBindings() {
    long generation = RecipeScriptCallbacks.begin(selected::get);
    var original = checkerBindings(CHECKER);
    for (int index = 0; index < 1025; index++) {
      captureSelected(recipe(index), original);
    }
    captureSelected(RECIPE, original);
    var rejected = new RecipeScriptCallbacks.Bindings(
        Map.of(INLINE, (context, item) -> false),
        Map.of(),
        Map.of(),
        List.of(lifecycleHandler(RECIPE)),
        List.of(preparationHandler(RECIPE)));
    captureSelected(RECIPE, rejected);
    captureSelected(SKIPPED, original);

    var staged = RecipeScriptCallbacks.snapshot(generation, Set.of(RECIPE));
    assertSame(rejected.checkers().get(INLINE), staged.checkers().get(INLINE));
    assertEquals(rejected.lifecycle(), staged.lifecycle());
    assertEquals(rejected.preparation(), staged.preparation());
    assertSame(CHECKER, RecipeScriptCallbacks.snapshot(generation, Set.of(SKIPPED)).checkers().get(INLINE));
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
        List.of(),
        RecipeSelectors.NONE,
        RecipeExecutionOptions.NONE,
        RecipeScriptOptions.NONE,
        IngredientArrayData.NONE,
        TriggeredResourceData.NONE,
        List.of(),
        false);
  }

  private void captureSelected(ResourceLocation id, RecipeScriptCallbacks.Bindings bindings) {
    var source = declaration();
    RecipeScriptCallbacks.capture(id, source, bindings);
    selected.put(id, source);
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
        event -> {
        });
  }

  private static RecipePreparationHandlers.Handler preparationHandler(ResourceLocation recipe) {
    return new RecipePreparationHandlers.Handler(
        INLINE,
        MACHINE,
        recipe,
        RecipePreparationEvents.Type.PRE_CHECK,
        false,
        event -> {
        });
  }

  private static ResourceLocation recipe(int index) {
    return ResourceLocation.fromNamespaceAndPath("mmcece", "recipe_" + index);
  }

  private static RecipeScriptCallbacks.Snapshot withoutRecipeCapture() {
    return RecipeScriptCallbacks.snapshot(RecipeScriptSources.NO_CALLBACK_GENERATION, Set.of());
  }

  @Test
  void adapterChecksAreExpandedOnlyForGeneratedRecipesAndPreserveCopyOrder() {
    RecipeScriptCallbacks.beginAdapters();
    RecipePreparationEvents.Handler adapter = event -> event.setParallelism(2);
    RecipeScriptCallbacks.adapterPreparation(ADAPTER, adapter);
    long generation = RecipeScriptCallbacks.begin(selected::get);
    var original = preparationHandler(RECIPE);
    captureSelected(
        RECIPE,
        new RecipeScriptCallbacks.Bindings(Map.of(), Map.of(), Map.of(), List.of(), List.of(original)));
    var source = new RecipePreparationHandlers.Source(MACHINE, RECIPE);
    var first = new RecipePreparationHandlers.Source(ResourceLocation.parse("test:first"), recipe(1));
    var second = new RecipePreparationHandlers.Source(ResourceLocation.parse("test:second"), recipe(2));
    var binding = new PreparationBinding(ADAPTER, RecipePreparationEvents.Type.POST_CHECK, true);
    var snapshot = RecipeScriptCallbacks.snapshot(
        generation,
        Set.of(RECIPE),
        List.of(
            new RecipePreparationHandlers.DerivedRecipe(first, Optional.of(source), List.of(binding)),
            new RecipePreparationHandlers.DerivedRecipe(second, Optional.of(first), List.of())));

    assertEquals(5, snapshot.preparation().size());
    var inherited = snapshot.preparation().get(1);
    assertEquals(first.machine(), inherited.machine());
    assertEquals(first.recipe(), inherited.recipe());
    assertSame(original.callback(), inherited.callback());
    var added = snapshot.preparation().get(2);
    assertSame(adapter, added.callback());
    assertTrue(added.factoryOnly());
    assertEquals(RecipePreparationEvents.Type.POST_CHECK, added.type());
    assertEquals(second.recipe(), snapshot.preparation().getLast().recipe());
    assertSame(adapter, snapshot.preparation().getLast().callback());
    var decision = new RecipePreparationEvents.Event(null, added.type(), 8);
    added.callback().handle(decision);
    assertEquals(2, decision.getParallelism());
  }

  @Test
  void rejectedAdapterCallbackSnapshotRetainsStagedFunctionsAndInvalidatesOldGeneration() {
    RecipeScriptCallbacks.beginAdapters();
    RecipeScriptCallbacks.adapterPreparation(ADAPTER, event -> event.preventProgressing("paused"));
    var target = new RecipePreparationHandlers.Source(MACHINE, RECIPE);
    var binding = new PreparationBinding(ADAPTER, RecipePreparationEvents.Type.PRE_TICK, false);
    var derivation = new RecipePreparationHandlers.DerivedRecipe(target, Optional.empty(), List.of(binding));
    var staged = RecipeScriptCallbacks
        .snapshot(RecipeScriptSources.NO_CALLBACK_GENERATION, Set.of(), List.of(derivation));
    long epoch = RecipePreparationHandlers.epoch();
    var retained = staged.preparation().getFirst();

    RecipeScriptCallbacks.beginAdapters();
    assertThrows(
        IllegalArgumentException.class,
        () -> RecipeScriptCallbacks
            .snapshot(RecipeScriptSources.NO_CALLBACK_GENERATION, Set.of(), List.of(derivation)));
    assertEquals(epoch, RecipePreparationHandlers.epoch());
    var paused = new RecipePreparationEvents.Event(null, retained.type(), 8);
    retained.callback().handle(paused);
    assertTrue(paused.isCanceled());
    assertEquals("paused", paused.getFailureReason());
    assertThrows(IllegalStateException.class, () -> RecipeScriptCallbacks.install(staged));
    assertTrue(withoutRecipeCapture().preparation().isEmpty());
  }

  @Test
  void skippedSourceCannotContributeChecksToMachineCopy() {
    long generation = RecipeScriptCallbacks.begin(selected::get);
    var original = preparationHandler(SKIPPED);
    captureSelected(
        SKIPPED,
        new RecipeScriptCallbacks.Bindings(Map.of(), Map.of(), Map.of(), List.of(), List.of(original)));
    var target = new RecipePreparationHandlers.Source(MACHINE, RECIPE);
    var source = new RecipePreparationHandlers.Source(MACHINE, SKIPPED);
    var result = RecipeScriptCallbacks.snapshot(
        generation,
        Set.of(),
        List.of(new RecipePreparationHandlers.DerivedRecipe(target, Optional.of(source), List.of())));
    assertTrue(result.preparation().isEmpty());
  }

  @Test
  void sharedAdapterCallbackIsBoundOncePerDerivedTarget() {
    RecipeScriptCallbacks.beginAdapters();
    RecipePreparationEvents.Handler callback = event -> event.setParallelism(1);
    RecipeScriptCallbacks.adapterPreparation(ADAPTER, callback);
    var binding = new PreparationBinding(ADAPTER, RecipePreparationEvents.Type.PRE_CHECK, false);
    var targets = new ArrayList<RecipePreparationHandlers.DerivedRecipe>();
    for (int i = 0; i < 1025; i++) {
      var target = new RecipePreparationHandlers.Source(MACHINE, recipe(i));
      targets.add(
          new RecipePreparationHandlers.DerivedRecipe(
              target,
              i == 0 ? Optional.empty() : Optional.of(targets.getFirst().target()),
              List.of(binding)));
    }
    var staged = RecipeScriptCallbacks.snapshot(RecipeScriptSources.NO_CALLBACK_GENERATION, Set.of(), targets);
    assertEquals(1025, staged.preparation().size());
    assertEquals(1025, staged.preparation().stream().map(RecipePreparationHandlers.Handler::recipe).distinct().count());
    assertTrue(staged.preparation().stream().allMatch(handler -> handler.callback() == callback));
  }
}
