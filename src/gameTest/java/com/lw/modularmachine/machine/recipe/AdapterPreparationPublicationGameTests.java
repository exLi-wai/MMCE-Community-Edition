package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.google.gson.JsonParser;
import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterCustomization.PreparationBinding;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import com.lw.modularmachine.integration.kubejs.recipe.AdapterPreparationScriptFixtures;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.recipe.adapter.compilation.RecipeAdapterImports;
import com.lw.modularmachine.machine.recipe.adapter.definition.RecipeAdapterScriptSources;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionParser;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Isolated real registration → generation → callback publication and dispatch.
 */
@GameTestHolder("mmcece_adapter_preparation_publication")
@PrefixGameTestTemplate(false)
public final class AdapterPreparationPublicationGameTests {
  private static final ResourceLocation SOURCE = ResourceLocation.parse("test:source");
  private static final ResourceLocation INTERMEDIATE = ResourceLocation.parse("test:intermediate");
  private static final ResourceLocation TARGET = ResourceLocation.parse("mmcece:test_recipe_resources");
  private static final ResourceLocation ORIGINAL = ResourceLocation.parse("test:original");

  private AdapterPreparationPublicationGameTests() {
  }

  @GameTest(template = "empty16", timeoutTicks = 80)
  public static void generatedChecksPublishTogetherAndFailedCandidateRetainsPreviousFunctions(GameTestHelper helper) {
    var previous = RecipeAdapterScriptSources.snapshot();
    try {
      RecipeScriptCallbacks.beginAdapters();
      var declarations = AdapterPreparationScriptFixtures.capture(helper.getLevel().registryAccess());
      RecipeAdapterScriptSources.install(previous.scriptGeneration() + 1, declarations, true);
      var machines = new LinkedHashMap<ResourceLocation, MachineDefinition>();
      for (var id : List.of(SOURCE, INTERMEDIATE, TARGET)) {
        machines.put(id, machine(id));
      }
      var source = MachineRecipeJson.decode(JsonParser.parseString("""
          {"machine":"test:source","duration":20,
           "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
           "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
          """).getAsJsonObject(), helper.getLevel().registryAccess());
      var generated = RecipeAdapterImports.generate(
          List.of(new RecipeHolder<>(ORIGINAL, MachineRecipeCompiler.compile(source))),
          machines,
          helper.getLevel().registryAccess(),
          RecipeAdapterTags.from(helper.getLevel().registryAccess()),
          Map.of(ORIGINAL, source),
          Set.of(),
          Map.of());
      helper.assertValueEqual(generated.recipes().size(), 2, "Both actual machine copies are generated");
      var finalRecipe = generated.recipes().entrySet().stream()
          .filter(entry -> entry.getValue().machineId().equals(TARGET)).findFirst().orElseThrow().getKey();
      var staged = RecipeScriptCallbacks
          .snapshot(RecipeScriptSources.NO_CALLBACK_GENERATION, Set.of(), generated.preparation());
      helper.assertValueEqual(staged.preparation().size(), 6, "Intermediate two callbacks and final four callbacks");
      RecipeScriptCallbacks.install(staged);
      long epoch = RecipePreparationHandlers.epoch();

      var ordinary = RecipeResourceRegressionGameTests.build(helper, false).owner();
      var pre = RecipePreparationHandlers
          .begin(ordinary, finalRecipe, "", RecipePreparationEvents.Type.PRE_CHECK, 8, null);
      pre.advance(1);
      helper.assertTrue(
          pre.complete() && !pre.rejected() && pre.parallelism() == 4,
          "Inherited adapter pre-check lowers actual ordinary admission");
      var post = RecipePreparationHandlers
          .begin(ordinary, finalRecipe, "", RecipePreparationEvents.Type.POST_CHECK, pre.parallelism(), null);
      post.advance(1);
      helper.assertTrue(
          post.complete() && !post.rejected() && post.parallelism() == 2,
          "Final adapter post-check lowers the inherited limit");
      var paused = RecipePreparationHandlers
          .begin(ordinary, finalRecipe, "", RecipePreparationEvents.Type.PRE_TICK, 2, null);
      paused.advance(1);
      helper.assertTrue(
          paused.rejected() && paused.parallelism() == 2,
          "Pre-tick pauses without changing paid parallelism");
      var one = RecipePreparationHandlers
          .begin(ordinary, finalRecipe, "", RecipePreparationEvents.Type.PRE_TICK, 1, null);
      one.advance(8);
      helper
          .assertTrue(one.complete() && !one.rejected(), "Factory-only pre-tick does not run on ordinary controllers");

      var missing = new RecipePreparationHandlers.DerivedRecipe(
          new RecipePreparationHandlers.Source(TARGET, finalRecipe),
          Optional.empty(),
          List.of(
              new PreparationBinding(
                  ResourceLocation.parse("kubejs:missing_callback"),
                  RecipePreparationEvents.Type.PRE_TICK,
                  false)));
      boolean rejected = false;
      try {
        RecipeScriptCallbacks.snapshot(RecipeScriptSources.NO_CALLBACK_GENERATION, Set.of(), List.of(missing));
      } catch (IllegalArgumentException expected) {
        rejected = true;
      }
      helper.assertTrue(
          rejected && RecipePreparationHandlers.epoch() == epoch,
          "Failed candidate cannot install a partial callback generation");
      var retained = RecipePreparationHandlers
          .begin(ordinary, finalRecipe, "", RecipePreparationEvents.Type.PRE_CHECK, 8, null);
      retained.advance(8);
      helper.assertValueEqual(retained.parallelism(), 4, "Previous installed callback survives failed candidate");

      var factory = RecipeResourceRegressionGameTests.build(helper, true).owner();
      var factoryTick = RecipePreparationHandlers
          .begin(factory, finalRecipe, "main", RecipePreparationEvents.Type.PRE_TICK, 1, null);
      factoryTick.advance(1);
      helper.assertTrue(!factoryTick.complete(), "Factory pre-tick respects callback work continuation");
      factoryTick.advance(1);
      helper.assertTrue(
          factoryTick.complete() && factoryTick.rejected(),
          "Factory-only adapter pre-tick is installed on actual factory owner");
      RecipeScriptCallbacks.beginAdapters();
      RecipeScriptCallbacks
          .install(RecipeScriptCallbacks.snapshot(RecipeScriptSources.NO_CALLBACK_GENERATION, Set.of()));
      helper.assertFalse(
          RecipePreparationHandlers.has(TARGET, finalRecipe, RecipePreparationEvents.Type.PRE_CHECK),
          "Next generation removes old adapter functions");
      helper.succeed();
    } finally {
      var current = RecipeAdapterScriptSources.snapshot();
      RecipeAdapterScriptSources.install(current.scriptGeneration() + 1, previous.imports(), previous.valid());
      RecipeScriptCallbacks.reset();
    }
  }

  private static MachineDefinition machine(ResourceLocation id) {
    return MachineDefinitionParser.parse(
        id,
        JsonParser.parseString("{\"parts\":[{\"offset\":[1,0,0],\"block\":\"item_output_bus\"}]}").getAsJsonObject(),
        new StateOrientationAdapters.RegistrySnapshot(Map.of()));
  }
}
