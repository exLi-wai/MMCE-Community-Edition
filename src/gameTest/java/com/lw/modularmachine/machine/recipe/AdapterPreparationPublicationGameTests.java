package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.MachineRecipeDeclaration;
import com.lw.modularmachine.api.recipe.RecipePreparationEvents;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterCustomization.PreparationBinding;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import com.lw.modularmachine.integration.kubejs.recipe.AdapterPreparationScriptFixtures;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.recipe.adapter.compilation.RecipeAdapterImports;
import com.lw.modularmachine.machine.recipe.adapter.definition.RecipeAdapterScriptSources;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionParser;

import net.minecraft.core.HolderLookup;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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

    private AdapterPreparationPublicationGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void copySelectsTheFirstUsableImportAndKeepsUnrelatedImports(GameTestHelper helper) {
        var root = JsonParser.parseString("""
                {"parts":[{"offset":[1,0,0],"block":"energy_input"}]}
                """).getAsJsonObject();
        var orientation = new StateOrientationAdapters.RegistrySnapshot(Map.of());
        var machines = Map.of(
                TARGET,
                MachineDefinitionParser.parse(TARGET, root, orientation),
                SOURCE,
                MachineDefinitionParser.parse(SOURCE, root, orientation),
                INTERMEDIATE,
                MachineDefinitionParser.parse(INTERMEDIATE, root, orientation));
        var bRecipe = ResourceLocation.parse("test:from_b");
        var cRecipe = ResourceLocation.parse("test:from_c");
        var missing = ResourceLocation.parse("test:missing");
        var registry = helper.getLevel().registryAccess();
        var bSource = sourceDeclaration(SOURCE, registry);
        var cSource = sourceDeclaration(INTERMEDIATE, registry);
        var holders = List.<RecipeHolder<?>>of(
                new RecipeHolder<>(bRecipe, MachineRecipeCompiler.compile(bSource)),
                new RecipeHolder<>(cRecipe, MachineRecipeCompiler.compile(cSource)));
        var originals = Map.of(bRecipe, bSource, cRecipe, cSource);

        var bad = new RecipeAdapterImport("fallback", SOURCE, List.of(missing), false, 101, 0, 0);
        var fallback = new RecipeAdapterImport("fallback", INTERMEDIATE, List.of(cRecipe), false, 102, 0, 0);
        var partial = new RecipeAdapterImport("partial", SOURCE, List.of(missing, bRecipe), false, 201, 0, 0);
        var partialFallback = new RecipeAdapterImport("partial", INTERMEDIATE, List.of(cRecipe), false, 202, 0, 0);
        var first = new RecipeAdapterImport("first", SOURCE, List.of(bRecipe), false, 301, 0, 0);
        var second = new RecipeAdapterImport("first", INTERMEDIATE, List.of(cRecipe), false, 302, 0, 0);
        var empty = new RecipeAdapterImport("empty", SOURCE, List.of(), false, 401, 0, 0);
        var afterEmpty = new RecipeAdapterImport("empty", INTERMEDIATE, List.of(cRecipe), false, 402, 0, 0);
        var unrelated = new RecipeAdapterImport("unrelated", INTERMEDIATE, List.of(), true, 0, 0, 0);
        var winner = new RecipeAdapterImport("admission", INTERMEDIATE, List.of(cRecipe), false, 502, 0, 0);
        var rejected = new RecipeAdapterImport("admission", SOURCE, List.of(bRecipe), false, 501, 0, 0);
        var previous = RecipeAdapterScriptSources.snapshot();
        try {
            RecipeAdapterScriptSources.install(
                    previous.scriptGeneration() + 1,
                    Map.of(
                            TARGET,
                            List.of(
                                    bad,
                                    fallback,
                                    partial,
                                    partialFallback,
                                    first,
                                    second,
                                    empty,
                                    afterEmpty,
                                    unrelated,
                                    rejected,
                                    winner),
                            SOURCE,
                            List.of(),
                            INTERMEDIATE,
                            List.of()));
            var accepted = new ArrayList<RecipeAdapterImport>();
            var attempted = new ArrayList<RecipeAdapterImport>();
            RecipeAdapterImports.generate(
                    holders,
                    machines,
                    registry,
                    RecipeAdapterTags.from(registry),
                    originals,
                    (declaration, settings, derived) -> {
                        attempted.add(settings);
                        helper.assertTrue(derived.source().isPresent(), "Copy retains its source");
                        if (settings == rejected) {
                            return false;
                        }
                        accepted.add(settings);
                        return true;
                    });
            helper.assertValueEqual(accepted, List.of(fallback, partial, first, unrelated, winner), "Winning imports");
            helper.assertValueEqual(
                    attempted,
                    List.of(fallback, partial, first, unrelated, rejected, winner),
                    "Attempted imports");
            helper.succeed();
        } finally {
            RecipeAdapterScriptSources.install(previous.scriptGeneration() + 2, previous.imports());
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void generatedChecksPublishTogetherAndFailedCandidateRetainsPreviousFunctions(GameTestHelper helper) {
        var previous = RecipeAdapterScriptSources.snapshot();
        try {
            RecipeScriptCallbacks.beginAdapters();
            var declarations = AdapterPreparationScriptFixtures.capture(helper.getLevel().registryAccess());
            RecipeAdapterScriptSources.install(previous.scriptGeneration() + 1, declarations);
            var machines = new LinkedHashMap<ResourceLocation, MachineDefinition>();
            for (var id : List.of(SOURCE, INTERMEDIATE, TARGET)) {
                machines.put(id, machine(id));
            }
            var source = RecipeTestDefinitions.decode(JsonParser.parseString("""
                    {"machine":"test:source","duration":20,
                     "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                     "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                    """).getAsJsonObject(), helper.getLevel().registryAccess());
            var selection = RecipeScriptCallbacks.select(RecipeScriptSources.NO_CALLBACK_GENERATION);
            var generated = new LinkedHashMap<ResourceLocation, ResourceLocation>();
            RecipeAdapterImports.generate(
                    List.of(new RecipeHolder<>(ORIGINAL, MachineRecipeCompiler.compile(source))),
                    machines,
                    helper.getLevel().registryAccess(),
                    RecipeAdapterTags.from(helper.getLevel().registryAccess()),
                    Map.of(ORIGINAL, source),
                    (declaration, settings, derived) -> {
                        selection.acceptDerived(declaration, settings, derived);
                        generated.put(derived.target().machine(), derived.target().recipe());
                        return true;
                    });
            helper.assertValueEqual(generated.size(), 2, "Both actual machine copies are generated");
            var finalRecipe = generated.get(TARGET);
            var staged = selection.snapshot();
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
                RecipeScriptCallbacks.select(RecipeScriptSources.NO_CALLBACK_GENERATION)
                        .acceptDerived(source, declarations.get(TARGET).getFirst(), missing);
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
                    .install(RecipeScriptCallbacks.select(RecipeScriptSources.NO_CALLBACK_GENERATION).snapshot());
            helper.assertFalse(
                    RecipePreparationHandlers.has(TARGET, finalRecipe, RecipePreparationEvents.Type.PRE_CHECK),
                    "Next generation removes old adapter functions");
            helper.succeed();
        } finally {
            var current = RecipeAdapterScriptSources.snapshot();
            RecipeAdapterScriptSources.install(current.scriptGeneration() + 1, previous.imports());
            RecipeScriptCallbacks.reset();
        }
    }

    private static MachineRecipeDeclaration sourceDeclaration(ResourceLocation machine, HolderLookup.Provider registry) {
        return RecipeTestDefinitions.decode(JsonParser.parseString("""
                {"machine":"%s","duration":20,
                 "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """.formatted(machine)).getAsJsonObject(), registry);
    }

    private static MachineDefinition machine(ResourceLocation id) {
        return MachineDefinitionParser.parse(
                id,
                JsonParser.parseString("{\"parts\":[{\"offset\":[1,0,0],\"block\":\"item_output_bus\"}]}").getAsJsonObject(),
                new StateOrientationAdapters.RegistrySnapshot(Map.of()));
    }
}
