package com.lw.modularmachine.api.recipe.search;

import net.minecraft.resources.ResourceLocation;

import java.util.Optional;

/**
 * Produces immutable necessary-input conditions for one recipe ID during
 * catalog compilation. The provider must not inspect a world, controller,
 * inventory, ticket, or payment lease. It is called again for each catalog
 * generation and effective controller context; do not retain or mutate the
 * decoded declaration. An empty result leaves that recipe unaffected.
 *
 * <p>
 * Any tag condition must carry the authoritative members for that catalog
 * generation. Unresolved tag IDs and live registry lookups are not a staged
 * membership proof. The declared condition must be necessary for the recipe;
 * it cannot add an alternative payment rule or authorize access to a hatch.
 * </p>
 */
@FunctionalInterface
public interface RecipeSearchBindingProvider<D> {

    Optional<RecipeSearchBinding> bind(ResourceLocation recipeId, D declaration);
}
