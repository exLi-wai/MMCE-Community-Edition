package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;
import com.lw.modularmachine.api.recipe.search.RecipeSearchExtensionContract;

import net.minecraft.resources.ResourceLocation;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecipeSearchExtensionContractTest {

    @Test
    void boundedMatcherAndResourceConditionsRoundTripThroughCodec() {
        var contract = new RecipeSearchExtensionContract(
                RecipeSearchExtensionContract.MatcherSemantics.AND,
                RecipeSearchExtensionContract.Proof.SOUND,
                Set.of(ResourceType.ITEM),
                List.of(
                        new RecipeSearchExtensionContract.ResourcePresence(ResourceType.ITEM),
                        new RecipeSearchExtensionContract.ItemMatcherLanguage(
                                Set.of(
                                        RecipeSearchExtensionContract.MatcherKind.EXACT,
                                        RecipeSearchExtensionContract.MatcherKind.ITEM,
                                        RecipeSearchExtensionContract.MatcherKind.TAG,
                                        RecipeSearchExtensionContract.MatcherKind.ANY_OF))));

        var encoded = RecipeSearchExtensionContract.CODEC.encodeStart(JsonOps.INSTANCE, contract).getOrThrow();

        assertEquals(contract, RecipeSearchExtensionContract.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());
    }

    @Test
    void rejectsConditionOutsideDeclaredResourceDomains() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new RecipeSearchExtensionContract(
                        RecipeSearchExtensionContract.MatcherSemantics.CUSTOM,
                        RecipeSearchExtensionContract.Proof.CONSERVATIVE,
                        Set.of(ResourceType.ITEM),
                        List.of(new RecipeSearchExtensionContract.ResourcePresence(ResourceType.FLUID))));
    }

    @Test
    void codecRejectsUnknownResourceTypes() {
        var invalid = JsonParser.parseString("""
                {
                  "matcher": "CUSTOM",
                  "proof": "CONSERVATIVE",
                  "resources": ["mmcece:unknown_resource"],
                  "necessary_conditions": []
                }
                """);

        assertTrue(RecipeSearchExtensionContract.CODEC.parse(JsonOps.INSTANCE, invalid).error().isPresent());
    }

    @Test
    void exclusionRequiresSoundProofCompiledQueryAndPerRecipeSupport() {
        var sound = new RecipeSearchExtensionContract(
                RecipeSearchExtensionContract.MatcherSemantics.AND,
                RecipeSearchExtensionContract.Proof.SOUND,
                Set.of(ResourceType.ITEM),
                List.of(
                        new RecipeSearchExtensionContract.ResourcePresence(ResourceType.ITEM),
                        new RecipeSearchExtensionContract.ItemMatcherLanguage(
                                Set.of(RecipeSearchExtensionContract.MatcherKind.ITEM))));
        var conservative = RecipeSearchExtensionContract.conservative(Set.of(ResourceType.ITEM));

        var binding = new RecipeSearchBinding(
                List.of(
                        new RecipeSearchBinding.ItemGroup(
                                "",
                                new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:brick")))));
        assertTrue(sound.supports(binding));
        assertTrue(sound.supports(new RecipeSearchBinding(List.of())));
        assertTrue(sound.canExclude(new RecipeSearchBinding(List.of()), true));
        assertTrue(!conservative.canExclude(new RecipeSearchBinding(List.of()), true));
        assertTrue(sound.canExclude(binding, true));
        assertTrue(!sound.canExclude(binding, false));
        assertTrue(!conservative.canExclude(binding, true));
    }

    @Test
    void soundBindingsMustUseDeclaredClosedMatcherLanguageAndAndSemantics() {
        var itemLanguage = new RecipeSearchExtensionContract(
                RecipeSearchExtensionContract.MatcherSemantics.AND,
                RecipeSearchExtensionContract.Proof.SOUND,
                Set.of(ResourceType.ITEM),
                List.of(
                        new RecipeSearchExtensionContract.ResourcePresence(ResourceType.ITEM),
                        new RecipeSearchExtensionContract.ItemMatcherLanguage(
                                Set.of(
                                        RecipeSearchExtensionContract.MatcherKind.ITEM,
                                        RecipeSearchExtensionContract.MatcherKind.ANY_OF))));
        var binding = new RecipeSearchBinding(
                List.of(
                        new RecipeSearchBinding.ItemGroup(
                                "",
                                new ItemInputMatcher.AnyOf(
                                        List.of(
                                                new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:brick")),
                                                new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:feather")))))));
        var exactBinding = new RecipeSearchBinding(
                List.of(
                        new RecipeSearchBinding.ItemGroup(
                                "",
                                new ItemInputMatcher.Tag(ResourceLocation.parse("minecraft:planks")))));
        var orSemantics = new RecipeSearchExtensionContract(
                RecipeSearchExtensionContract.MatcherSemantics.OR,
                RecipeSearchExtensionContract.Proof.SOUND,
                Set.of(ResourceType.ITEM),
                List.of(
                        new RecipeSearchExtensionContract.ItemMatcherLanguage(
                                Set.of(RecipeSearchExtensionContract.MatcherKind.ANY_OF))));

        assertTrue(itemLanguage.supports(binding));
        assertTrue(!itemLanguage.supports(exactBinding));
        assertTrue(!orSemantics.canExclude(binding, true));
    }

    @Test
    void declaredAndOrGroupsCompileToPerResourceNecessaryConditions() {
        var brick = new RecipeSearchCondition.Item(
                new RecipeSearchBinding.ItemGroup("", new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:brick"))));
        var feather = new RecipeSearchCondition.Item(
                new RecipeSearchBinding.ItemGroup(
                        "",
                        new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:feather"))));
        var iron = new RecipeSearchCondition.Item(
                new RecipeSearchBinding.ItemGroup(
                        "",
                        new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:iron_ingot"))));
        var binding = new RecipeSearchBinding(
                RecipeSearchCondition.all(List.of(RecipeSearchCondition.any(List.of(brick, feather)), iron)));
        var contract = new RecipeSearchExtensionContract(
                RecipeSearchExtensionContract.MatcherSemantics.AND,
                RecipeSearchExtensionContract.Proof.SOUND,
                Set.of(ResourceType.ITEM),
                List.of(
                        new RecipeSearchExtensionContract.ResourcePresence(ResourceType.ITEM),
                        new RecipeSearchExtensionContract.ItemMatcherLanguage(
                                Set.of(RecipeSearchExtensionContract.MatcherKind.ITEM))),
                Set.of(RecipeSearchExtensionContract.MatcherSemantics.AND, RecipeSearchExtensionContract.MatcherSemantics.OR));

        assertTrue(contract.canExclude(binding, true));
        var clauses = RecipeSearchConditionCompiler.project(binding.condition(), ResourceType.ITEM).orElseThrow();
        assertEquals(List.of(2, 1), clauses.stream().map(List::size).toList());
    }

    @Test
    void crossResourceOrDoesNotBecomeAnUnsafePerResourceExclusion() {
        var binding = new RecipeSearchBinding(
                RecipeSearchCondition.any(
                        List.of(
                                new RecipeSearchCondition.Item(
                                        new RecipeSearchBinding.ItemGroup(
                                                "",
                                                new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:brick")))),
                                new RecipeSearchCondition.Fluid(
                                        new RecipeSearchBinding.FluidGroup("", List.of(ResourceLocation.parse("minecraft:water")))))));
        var contract = new RecipeSearchExtensionContract(
                RecipeSearchExtensionContract.MatcherSemantics.OR,
                RecipeSearchExtensionContract.Proof.SOUND,
                Set.of(ResourceType.ITEM, ResourceType.FLUID),
                List.of(
                        new RecipeSearchExtensionContract.ResourcePresence(ResourceType.ITEM),
                        new RecipeSearchExtensionContract.ResourcePresence(ResourceType.FLUID),
                        new RecipeSearchExtensionContract.ItemMatcherLanguage(
                                Set.of(RecipeSearchExtensionContract.MatcherKind.ITEM)),
                        new RecipeSearchExtensionContract.FluidIdentityLanguage()),
                Set.of(RecipeSearchExtensionContract.MatcherSemantics.OR));

        assertTrue(contract.canExclude(binding, true));
        assertTrue(RecipeSearchConditionCompiler.project(binding.condition(), ResourceType.ITEM).orElseThrow().isEmpty());
        assertTrue(RecipeSearchConditionCompiler.project(binding.condition(), ResourceType.FLUID).orElseThrow().isEmpty());
    }

    @Test
    void unsupportedNodesAndCnfExpansionOverflowFailClosed() {
        var unsupported = new RecipeSearchBinding(new RecipeSearchCondition.Unsupported(Set.of(ResourceType.ITEM)));
        var contract = new RecipeSearchExtensionContract(
                RecipeSearchExtensionContract.MatcherSemantics.AND,
                RecipeSearchExtensionContract.Proof.SOUND,
                Set.of(ResourceType.ITEM),
                List.of(
                        new RecipeSearchExtensionContract.ResourcePresence(ResourceType.ITEM),
                        new RecipeSearchExtensionContract.ItemMatcherLanguage(
                                Set.of(RecipeSearchExtensionContract.MatcherKind.ITEM))),
                Set.of(RecipeSearchExtensionContract.MatcherSemantics.AND, RecipeSearchExtensionContract.MatcherSemantics.OR));
        assertTrue(!contract.canExclude(unsupported, true));
        assertTrue(RecipeSearchConditionCompiler.project(unsupported.condition(), ResourceType.ITEM).isEmpty());

        var groups = new ArrayList<RecipeSearchCondition>();
        for (int index = 0; index < 9; index++) {
            var left = new RecipeSearchCondition.Item(
                    new RecipeSearchBinding.ItemGroup(
                            "",
                            new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:brick"))));
            var right = new RecipeSearchCondition.Item(
                    new RecipeSearchBinding.ItemGroup(
                            "",
                            new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:feather"))));
            groups.add(RecipeSearchCondition.all(List.of(left, right)));
        }
        var explosive = new RecipeSearchBinding(RecipeSearchCondition.any(groups));
        assertTrue(contract.canExclude(explosive, true));
        assertTrue(RecipeSearchConditionCompiler.project(explosive.condition(), ResourceType.ITEM).isEmpty());
    }

    @Test
    void chemicalIdentityLanguageRoundTripsAndRequiresItsResourceAndPresenceDeclarations() {
        var binding = new RecipeSearchBinding(
                List.of(),
                List.of(),
                List.of(
                        new RecipeSearchBinding.ChemicalGroup(
                                "feed",
                                List.of(ResourceLocation.parse("mekanism:hydrogen"), ResourceLocation.parse("mekanism:oxygen")))));
        var contract = new RecipeSearchExtensionContract(
                RecipeSearchExtensionContract.MatcherSemantics.AND,
                RecipeSearchExtensionContract.Proof.SOUND,
                Set.of(ResourceType.CHEMICAL),
                List.of(
                        new RecipeSearchExtensionContract.ResourcePresence(ResourceType.CHEMICAL),
                        new RecipeSearchExtensionContract.ChemicalIdentityLanguage()));
        var encoded = RecipeSearchExtensionContract.CODEC.encodeStart(JsonOps.INSTANCE, contract).getOrThrow();
        var restored = RecipeSearchExtensionContract.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();

        assertEquals(contract, restored);
        assertTrue(restored.canExclude(binding, true));
        assertTrue(!restored.canExclude(binding, false));
        for (var conditions : List.of(
                List.<RecipeSearchExtensionContract.RequiredCondition>of(
                        new RecipeSearchExtensionContract.ChemicalIdentityLanguage()),
                List.<RecipeSearchExtensionContract.RequiredCondition>of(
                        new RecipeSearchExtensionContract.ResourcePresence(ResourceType.CHEMICAL)))) {
            var incomplete = new RecipeSearchExtensionContract(
                    RecipeSearchExtensionContract.MatcherSemantics.AND,
                    RecipeSearchExtensionContract.Proof.SOUND,
                    Set.of(ResourceType.CHEMICAL),
                    conditions);
            assertTrue(!incomplete.canExclude(binding, true));
        }
        assertThrows(
                IllegalArgumentException.class,
                () -> new RecipeSearchExtensionContract(
                        RecipeSearchExtensionContract.MatcherSemantics.AND,
                        RecipeSearchExtensionContract.Proof.SOUND,
                        Set.of(ResourceType.ITEM),
                        List.of(new RecipeSearchExtensionContract.ChemicalIdentityLanguage())));
        assertTrue(!RecipeSearchExtensionContract.conservative(Set.of(ResourceType.CHEMICAL)).canExclude(binding, true));
    }

    @Test
    void chemicalBindingRetainsImmutableIdentityAlternatives() {
        var hydrogen = ResourceLocation.parse("mekanism:hydrogen");
        var alternatives = new ArrayList<>(List.of(hydrogen, hydrogen));
        var group = new RecipeSearchBinding.ChemicalGroup("feed", alternatives);
        alternatives.clear();
        var groups = new ArrayList<>(List.of(group));
        var binding = new RecipeSearchBinding(List.of(), List.of(), groups);
        groups.clear();

        assertEquals(List.of(hydrogen), group.alternatives());
        assertEquals(List.of(group), binding.requiredChemicals());
        assertThrows(UnsupportedOperationException.class, () -> group.alternatives().clear());
        assertThrows(UnsupportedOperationException.class, () -> binding.requiredChemicals().clear());
        assertThrows(IllegalArgumentException.class, () -> new RecipeSearchBinding.ChemicalGroup("feed", List.of()));
        assertThrows(IllegalArgumentException.class, () -> new RecipeSearchBinding.ChemicalGroup("*", List.of(hydrogen)));
        assertEquals(
                257,
                new RecipeSearchBinding(List.of(), List.of(), Collections.nCopies(257, group)).requiredChemicals().size());
    }

    @Test
    void energyHatchLanguageRoundTripsWithoutGrantingStockOrCapacityProof() {
        var binding = new RecipeSearchBinding(
                List.of(),
                List.of(),
                List.of(),
                List.of(
                        new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, "feed"),
                        new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.OUTPUT, "product")));
        var contract = new RecipeSearchExtensionContract(
                RecipeSearchExtensionContract.MatcherSemantics.AND,
                RecipeSearchExtensionContract.Proof.SOUND,
                Set.of(ResourceType.ENERGY),
                List.of(new RecipeSearchExtensionContract.EnergyHatchLanguage()));
        var encoded = RecipeSearchExtensionContract.CODEC.encodeStart(JsonOps.INSTANCE, contract).getOrThrow();
        var restored = RecipeSearchExtensionContract.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();

        assertEquals(contract, restored);
        assertTrue(restored.canExclude(binding, true));
        assertTrue(!restored.canExclude(binding, false));
        assertTrue(!RecipeSearchExtensionContract.conservative(Set.of(ResourceType.ENERGY)).canExclude(binding, true));
        assertTrue(
                !new RecipeSearchExtensionContract(
                        RecipeSearchExtensionContract.MatcherSemantics.AND,
                        RecipeSearchExtensionContract.Proof.SOUND,
                        Set.of(ResourceType.ENERGY),
                        List.of(new RecipeSearchExtensionContract.ResourcePresence(ResourceType.ENERGY)))
                        .canExclude(binding, true));
        assertThrows(
                IllegalArgumentException.class,
                () -> new RecipeSearchExtensionContract(
                        RecipeSearchExtensionContract.MatcherSemantics.AND,
                        RecipeSearchExtensionContract.Proof.SOUND,
                        Set.of(ResourceType.ITEM),
                        List.of(new RecipeSearchExtensionContract.EnergyHatchLanguage())));
    }

    @Test
    void energyHatchBindingsAreImmutableAndRejectWildcardSelectors() {
        var hatch = new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, "");
        var hatches = new ArrayList<>(List.of(hatch));
        var binding = new RecipeSearchBinding(List.of(), List.of(), List.of(), hatches);
        hatches.clear();

        assertEquals(List.of(hatch), binding.requiredEnergyHatches());
        assertThrows(UnsupportedOperationException.class, () -> binding.requiredEnergyHatches().clear());
        assertThrows(NullPointerException.class, () -> new RecipeSearchBinding.EnergyPort(null, ""));
        assertThrows(
                IllegalArgumentException.class,
                () -> new RecipeSearchBinding.EnergyPort(RecipeModifier.Io.INPUT, "*"));
        assertEquals(
                257,
                new RecipeSearchBinding(List.of(), List.of(), List.of(), Collections.nCopies(257, hatch)).requiredEnergyHatches()
                        .size());
    }

    @Test
    void fourAndFiveArgNullConditionConstructorsAreEquivalentAndPreserveOrder() {
        var firstItem = new RecipeSearchBinding.ItemGroup(
                "",
                new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:brick")));
        var secondItem = new RecipeSearchBinding.ItemGroup(
                "",
                new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:feather")));
        var fluid = new RecipeSearchBinding.FluidGroup("", List.of(ResourceLocation.parse("minecraft:water")));

        var fourArg = new RecipeSearchBinding(List.of(firstItem, secondItem), List.of(fluid), List.of(), List.of());
        var fiveArgNull = new RecipeSearchBinding(List.of(firstItem, secondItem), List.of(fluid), List.of(), List.of(), null);

        assertEquals(fourArg, fiveArgNull);
        assertEquals(List.of(firstItem, secondItem), fourArg.requiredItems());
        assertEquals(List.of(fluid), fourArg.requiredFluids());
        assertTrue(fourArg.condition() != null);
        assertTrue(fiveArgNull.condition() != null);
    }

    @Test
    void nullConditionProjectionFallsBackConservatively() {
        assertTrue(RecipeSearchConditionCompiler.project(null, ResourceType.ITEM).isEmpty());
    }

    @Test
    void conditionProjectionRespectsMaxDepthBoundary() {
        RecipeSearchCondition depth32 = new RecipeSearchCondition.Item(
                new RecipeSearchBinding.ItemGroup(
                        "",
                        new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:brick"))));
        for (int depth = 1; depth < RecipeSearchBinding.MAX_CONDITION_DEPTH; depth++) {
            depth32 = RecipeSearchCondition.all(List.of(depth32));
        }
        RecipeSearchCondition depth33 = RecipeSearchCondition.all(List.of(depth32));

        assertEquals(1, RecipeSearchConditionCompiler.project(depth32, ResourceType.ITEM).orElseThrow().size());
        assertTrue(RecipeSearchConditionCompiler.project(depth33, ResourceType.ITEM).isEmpty());
    }

    @Test
    void orProjectionPreservesShortCircuitOrderWithUnsupportedBranches() {
        var fluid = new RecipeSearchCondition.Fluid(
                new RecipeSearchBinding.FluidGroup("", List.of(ResourceLocation.parse("minecraft:water"))));
        var unsupported = new RecipeSearchCondition.Unsupported(Set.of(ResourceType.ITEM));

        var shortCircuitFirst = RecipeSearchCondition.any(List.of(fluid, unsupported));
        var unsupportedFirst = RecipeSearchCondition.any(List.of(unsupported, fluid));

        assertTrue(RecipeSearchConditionCompiler.project(shortCircuitFirst, ResourceType.ITEM).orElseThrow().isEmpty());
        assertTrue(RecipeSearchConditionCompiler.project(unsupportedFirst, ResourceType.ITEM).isEmpty());
    }
}
