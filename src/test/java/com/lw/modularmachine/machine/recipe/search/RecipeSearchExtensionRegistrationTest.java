package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBindingProvider;
import com.lw.modularmachine.api.recipe.search.RecipeSearchExtensionContract;
import com.lw.modularmachine.api.recipe.search.RecipeSearchExtensionId;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;

import net.minecraft.resources.ResourceLocation;

import com.mojang.serialization.Codec;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecipeSearchExtensionRegistrationTest {

    @Test
    void registrationBookRejectsDuplicateIds() {
        var book = new RecipeSearchExtensionRegistry.RegistrationBook();
        var id = type("example", ResourceType.ITEM);
        var factory = (RecipeSearchExtensionRegistry.Factory<String>) (type, declaration, recipes, definitions) -> null;

        book.register(id, "first", factory);
        assertThrows(IllegalArgumentException.class, () -> book.register(id, "second", factory));

        for (int index = 1; index <= 256; index++) {
            book.register(type("example_" + index, ResourceType.ITEM), "extra", factory);
        }
        assertEquals(257, book.freeze().size());
    }

    @Test
    void firstCatalogFreezeIsReusedAcrossGenerationsAndRejectsLateRegistration() {
        var book = new RecipeSearchExtensionRegistry.RegistrationBook();
        var id = type("example", ResourceType.ITEM);
        book.register(id, "frozen", (type, declaration, recipes, definitions) -> null);

        var firstGeneration = book.freeze();
        var nextGeneration = book.freeze();

        assertSame(firstGeneration, nextGeneration);
        assertEquals(1, nextGeneration.size());
        assertThrows(UnsupportedOperationException.class, () -> nextGeneration.clear());
        assertThrows(
                IllegalStateException.class,
                () -> book
                        .register(type("late", ResourceType.ITEM), "late", (type, declaration, recipes, definitions) -> null));
        assertTrue(
                ((RecipeSearchExtensionRegistry.Registration<?>) firstGeneration.getFirst()).type().id()
                        .equals(ResourceLocation.parse("test:example")));
    }

    @Test
    void publicProviderCompilesOnlyItsDeclaredRecipeAndKeepsFrozenDeclaration() {
        var book = new RecipeSearchExtensionRegistry.RegistrationBook();
        var type = new RecipeSearchExtensionId<>(
                ResourceLocation.parse("test:public_provider"),
                Codec.STRING.listOf(),
                Set.of(ResourceType.ITEM),
                new RecipeSearchExtensionContract(
                        RecipeSearchExtensionContract.MatcherSemantics.AND,
                        RecipeSearchExtensionContract.Proof.SOUND,
                        Set.of(ResourceType.ITEM),
                        List.of(
                                new RecipeSearchExtensionContract.ResourcePresence(ResourceType.ITEM),
                                new RecipeSearchExtensionContract.ItemMatcherLanguage(
                                        Set.of(RecipeSearchExtensionContract.MatcherKind.ITEM)))));
        var declaration = new ArrayList<>(List.of("test:target"));
        RecipeSearchBindingProvider<List<String>> provider = (recipeId, decoded) -> decoded
                .contains(recipeId.toString()) ?
                        Optional.of(
                                new RecipeSearchBinding(
                                        List.of(
                                                new RecipeSearchBinding.ItemGroup(
                                                        "feed",
                                                        new ItemInputMatcher.ItemId(ResourceLocation.parse("minecraft:brick")))))) :
                        Optional.empty();
        book.register(type, declaration, RecipeSearchExtensionRegistry.publicFactory(provider));
        declaration.clear();
        var recipes = new CompiledRecipeSet<ItemResourceKey>(
                List.of(
                        new RecipeCandidate<>("test:target", 0, List.of(), List.of()),
                        new RecipeCandidate<>("test:other", 0, List.of(), List.of())));
        var extension = book.freeze().getFirst().compile(recipes, Map.of());

        assertTrue(extension.applies("test:target", null));
        assertTrue(!extension.applies("test:other", null));
        assertTrue(!extension.external());
        assertTrue(!extension.transformsInputs("test:target", null));
        var target = recipes.candidates().stream().filter(recipe -> recipe.id().equals("test:target")).findFirst()
                .orElseThrow();
        assertTrue(extension.contract().canExclude(extension.bind("test:target", target, null), true));
        assertEquals("feed", extension.bind("test:target", target, null).requiredItems().getFirst().selector());
    }

    @Test
    void compiledProviderRolesAreDetachedAndImmutable() {
        var role = new RecipeResourceRequirements.RequiredHatch(HatchKind.ITEM_INPUT, "feed");
        var roles = new HashSet<>(Set.of(role));
        var byRecipe = new HashMap<String, Set<RecipeResourceRequirements.RequiredHatch>>();
        byRecipe.put("test:target", roles);
        var compilation = new RecipeSearchExtensionRegistry.Compilation(
                List.of(),
                List.of(),
                new BitSet(),
                new BitSet(),
                byRecipe,
                false);

        roles.clear();
        byRecipe.clear();

        assertEquals(Map.of("test:target", Set.of(role)), compilation.providerHatches());
        assertThrows(UnsupportedOperationException.class, () -> compilation.providerHatches().clear());
        assertThrows(UnsupportedOperationException.class, () -> compilation.providerHatches().get("test:target").clear());
    }

    private static RecipeSearchExtensionId<String> type(String path, ResourceType resource) {
        return new RecipeSearchExtensionId<>(
                ResourceLocation.fromNamespaceAndPath("test", path),
                Codec.STRING,
                Set.of(resource),
                contract(resource));
    }

    private static RecipeSearchExtensionContract contract(ResourceType resource) {
        return RecipeSearchExtensionContract.conservative(Set.of(resource));
    }
}
