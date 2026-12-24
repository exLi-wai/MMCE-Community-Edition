package com.lw.modularmachine.api.recipe.search;

import com.lw.modularmachine.api.component.ResourceType;

import net.minecraft.resources.ResourceLocation;

import com.mojang.serialization.Codec;

import java.util.Objects;
import java.util.Set;

/** Typed identity and closed declaration codec for a search extension. */
public record RecipeSearchExtensionId<D>(
                                         ResourceLocation id,
                                         Codec<D> codec,
                                         Set<ResourceType> resources,
                                         RecipeSearchExtensionContract contract) {

    public RecipeSearchExtensionId(ResourceLocation id, Codec<D> codec, Set<ResourceType> resources) {
        this(id, codec, resources, RecipeSearchExtensionContract.conservative(resources));
    }

    public RecipeSearchExtensionId {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(codec, "codec");
        resources = Set.copyOf(resources);
        Objects.requireNonNull(contract, "contract");
        if (!resources.equals(contract.resources())) {
            throw new IllegalArgumentException("Search extension contract resources must match its type");
        }
        if (resources.isEmpty()) {
            throw new IllegalArgumentException("A search extension needs nonempty resource types");
        }
    }
}
