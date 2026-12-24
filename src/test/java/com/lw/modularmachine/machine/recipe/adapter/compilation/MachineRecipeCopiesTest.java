package com.lw.modularmachine.machine.recipe.adapter.compilation;

import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterContext;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.adapter.definition.RecipeAdapterScriptSources;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import com.lw.modularmachine.machine.structure.definition.MachineDefinitionParser;

import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.fml.loading.LoadingModList;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class MachineRecipeCopiesTest {

    private static final ResourceLocation A = ResourceLocation.parse("test:a");
    private static final ResourceLocation B = ResourceLocation.parse("test:b");
    private static final ResourceLocation C = ResourceLocation.parse("test:c");

    @BeforeAll
    static void bootstrap() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private static RecipeAdapterImport from(String id, ResourceLocation source) {
        return new RecipeAdapterImport(id, source, List.of(), true, 0, 0, 0);
    }

    @Test
    void dependencyOrderIncludesUpstreamImportsOnceAndKeepsRegisteredAdaptersFirst() {
        var imports = Map.of(
                A,
                List.of(from("first", B), from("second", B)),
                B,
                List.of(from("parent", C)),
                C,
                List.of(from("furnace", ResourceLocation.parse("minecraft:furnace"))));
        assertEquals(List.of(C, B, A), List.copyOf(RecipeAdapterDependencies.order(imports).keySet()));
    }

    @Test
    void cyclicAndMissingEdgesAreRemovedWithoutLosingDownstreamOrAValidFallback() {
        var downstream = ResourceLocation.parse("test:downstream");
        var unknown = ResourceLocation.parse("test:unknown");
        var fallback = from("parent", C);
        var copy = from("downstream", A);
        var order = RecipeAdapterDependencies.order(
                Map.of(
                        A,
                        List.of(from("self", A), from("parent", B), fallback),
                        B,
                        List.of(from("parent", A), from("missing", unknown)),
                        C,
                        List.of(),
                        downstream,
                        List.of(copy)));

        assertEquals(List.of(fallback), order.get(A));
        assertEquals(List.of(), order.get(B));
        assertEquals(List.of(copy), order.get(downstream));
        var sorted = List.copyOf(order.keySet());
        assertTrue(sorted.indexOf(C) < sorted.indexOf(A));
        assertTrue(sorted.indexOf(A) < sorted.indexOf(downstream));
    }

    @Test
    void deepMachineChainsDoNotUseRecursiveJavaCalls() {
        var imports = new LinkedHashMap<ResourceLocation, List<RecipeAdapterImport>>();
        for (int index = 0; index < 3000; index++) {
            var machine = ResourceLocation.parse("test:machine_" + index);
            imports.put(
                    machine,
                    index == 0 ? List.of() : List.of(from("parent", ResourceLocation.parse("test:machine_" + (index - 1)))));
        }
        var order = List.copyOf(RecipeAdapterDependencies.order(imports).keySet());
        assertEquals(3000, order.size());
        assertEquals(ResourceLocation.parse("test:machine_0"), order.getFirst());
        assertEquals(ResourceLocation.parse("test:machine_2999"), order.getLast());
    }

    @Test
    void cyclicFallbackDoesNotDisplaceAnAcyclicFirstCandidate() {
        var first = from("copy", C);
        var other = from("upstream", A);
        var order = RecipeAdapterDependencies
                .order(Map.of(A, List.of(first, from("copy", B)), B, List.of(other), C, List.of()));

        assertEquals(List.of(C, A, B), List.copyOf(order.keySet()));
        assertEquals(first, order.get(A).getFirst());
        assertEquals(2, order.get(A).size());
        assertEquals(List.of(other), order.get(B));
    }

    @Test
    void cyclicFallbackIsSkippedAndResumingDoesNotReplayEarlierCandidates() {
        var furnace = ResourceLocation.parse("minecraft:furnace");
        var independent = from("independent", furnace);
        var rejected = from("copy", furnace);
        var cyclic = from("copy", B);
        var fallback = from("copy", C);
        var downstream = from("child", A);
        var upstream = from("source", furnace);
        var attempts = new ArrayList<RecipeAdapterImport>();

        RecipeAdapterDependencies.expand(
                Map.of(
                        A,
                        List.of(independent, rejected, cyclic, fallback, from("independent", C)),
                        B,
                        List.of(downstream),
                        C,
                        List.of(upstream)),
                (machine, entry) -> {
                    attempts.add(entry);
                    return entry != rejected;
                });

        assertEquals(List.of(independent, rejected, upstream, fallback, downstream), attempts);
    }

    @Test
    void waitsForMachineSourcesUsedByFallbackImports() {
        var target = ResourceLocation.parse("test:a_target");
        var preferredSource = ResourceLocation.parse("test:b_preferred");
        var fallbackSource = ResourceLocation.parse("test:c_fallback");
        var generatedSource = ResourceLocation.parse("test:d_generated_source");
        var root = ResourceLocation.parse("test:z_root");
        var order = RecipeAdapterDependencies.order(
                Map.of(
                        target,
                        List.of(from("copy", preferredSource), from("copy", fallbackSource)),
                        preferredSource,
                        List.of(),
                        fallbackSource,
                        List.of(from("copy", generatedSource)),
                        generatedSource,
                        List.of(from("copy", root)),
                        root,
                        List.of()));

        var sorted = List.copyOf(order.keySet());
        assertTrue(sorted.indexOf(generatedSource) < sorted.indexOf(fallbackSource));
        assertTrue(sorted.indexOf(fallbackSource) < sorted.indexOf(target));
        assertEquals(2, order.get(target).size());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void failedPreferredImportCanCopyRecipeFromMachineGeneratedFallbackSource(boolean unusedReverseFallback) {
        var target = ResourceLocation.parse("test:a_target");
        var preferredSource = ResourceLocation.parse("test:b_preferred");
        var fallbackSource = ResourceLocation.parse("test:c_fallback");
        var generatedSource = ResourceLocation.parse("test:d_generated_source");
        var root = ResourceLocation.parse("test:z_root");
        var rootRecipe = ResourceLocation.parse("test:root_recipe");
        var missingRecipe = ResourceLocation.parse("test:missing_recipe");
        var rootDeclaration = MachineRecipeBuilder.create(rootRecipe, root, 20).itemInput(new ItemStack(Items.DIRT), 1)
                .itemOutput(new ItemStack(Items.STONE), 1).build(RegistryAccess.EMPTY);
        var holder = new RecipeHolder<>(rootRecipe, MachineRecipeCompiler.compile(rootDeclaration));
        var toGenerated = new RecipeAdapterImport("to_generated", root, List.of(rootRecipe), false, 0, 0, 0);
        var generatedRecipe = new RecipeAdapterContext(
                generatedSource,
                toGenerated,
                RegistryAccess.EMPTY,
                List.of(),
                new RecipeAdapterTags(Map.of())).importedId(rootRecipe, "");
        var toFallback = new RecipeAdapterImport("to_fallback", generatedSource, List.of(generatedRecipe), false, 0, 0, 0);
        var fallbackRecipe = new RecipeAdapterContext(
                fallbackSource,
                toFallback,
                RegistryAccess.EMPTY,
                List.of(),
                new RecipeAdapterTags(Map.of())).importedId(generatedRecipe, "");
        var failedFirst = new RecipeAdapterImport("same", preferredSource, List.of(missingRecipe), false, 0, 0, 0);
        var fallback = new RecipeAdapterImport("same", fallbackSource, List.of(fallbackRecipe), false, 0, 0, 0);
        var rootJson = JsonParser.parseString("""
                {"parts":[{"offset":[1,0,0],"block":"energy_input"}]}
                """).getAsJsonObject();
        var adapters = new StateOrientationAdapters.RegistrySnapshot(Map.of());
        var machines = new LinkedHashMap<ResourceLocation, MachineDefinition>();
        for (var id : List.of(target, preferredSource, fallbackSource, generatedSource, root)) {
            machines.put(id, MachineDefinitionParser.parse(id, rootJson, adapters));
        }
        var upstream = unusedReverseFallback ? List.of(toFallback, from(toFallback.id(), target)) : List.of(toFallback);
        var previous = RecipeAdapterScriptSources.snapshot();
        try {
            RecipeAdapterScriptSources.install(
                    previous.scriptGeneration() + 1,
                    Map.of(
                            target,
                            List.of(failedFirst, fallback),
                            fallbackSource,
                            upstream,
                            generatedSource,
                            List.of(toGenerated)));
            var accepted = new ArrayList<RecipeAdapterImport>();
            RecipeAdapterImports.generate(
                    List.of(holder),
                    machines,
                    RegistryAccess.EMPTY,
                    new RecipeAdapterTags(Map.of()),
                    Map.of(rootRecipe, rootDeclaration),
                    (declaration, settings, derived) -> {
                        accepted.add(settings);
                        if (settings == fallback) {
                            assertEquals(fallbackRecipe, derived.source().orElseThrow().recipe());
                            assertEquals(target, declaration.machineId());
                        }
                        return true;
                    });

            assertEquals(List.of(toGenerated, toFallback, fallback), accepted);
        } finally {
            RecipeAdapterScriptSources.install(previous.scriptGeneration() + 2, previous.imports());
        }
    }

    @Test
    void missingExplicitCopySourceDoesNotProduceARecipe() {
        var root = JsonParser.parseString("""
                {"parts":[{"offset":[1,0,0],"block":"energy_input"}]}
                """).getAsJsonObject();
        var target = ResourceLocation.parse("test:target");
        var adapters = new StateOrientationAdapters.RegistrySnapshot(Map.of());
        var machine = MachineDefinitionParser.parse(target, root, adapters);
        var source = ResourceLocation.parse("test:source");
        var origin = MachineDefinitionParser.parse(source, root, adapters);
        var previous = RecipeAdapterScriptSources.snapshot();
        var copy = new RecipeAdapterImport("copy", source, List.of(ResourceLocation.parse("test:missing")), false, 0, 0, 0);
        try {
            RecipeAdapterScriptSources.install(previous.scriptGeneration() + 1, Map.of(target, List.of(copy)));
            RecipeAdapterImports.generate(
                    List.of(),
                    Map.of(target, machine, source, origin),
                    RegistryAccess.EMPTY,
                    new RecipeAdapterTags(Map.of()),
                    Map.of(),
                    (declaration, settings, derived) -> fail("Missing explicit source generated " + derived.target()));
        } finally {
            RecipeAdapterScriptSources.install(previous.scriptGeneration() + 2, previous.imports());
        }
    }
}
