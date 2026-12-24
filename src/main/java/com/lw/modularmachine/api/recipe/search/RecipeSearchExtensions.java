package com.lw.modularmachine.api.recipe.search;

import com.lw.modularmachine.machine.recipe.search.RecipeSearchExtensionRegistrar;

import java.util.Objects;

/** Startup registration for immutable recipe-search necessary-condition providers. */
public final class RecipeSearchExtensions {

    private RecipeSearchExtensions() {}

    /**
     * Registers a typed provider before the first machine recipe catalog is
     * compiled. Registration freezes on that first compile and remains immutable
     * across subsequent datapack generations. Duplicate IDs and late calls fail.
     *
     * <p>
     * The provider's conditions are only candidate exclusions; authoritative
     * resource preparation still runs for every retained recipe.
     * </p>
     */
    public static <D> void register(RecipeSearchExtensionId<D> type, D declaration, RecipeSearchBindingProvider<D> provider) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(declaration, "declaration");
        Objects.requireNonNull(provider, "provider");
        RecipeSearchExtensionRegistrar.register(type, declaration, provider);
    }
}
