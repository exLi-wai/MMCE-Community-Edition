package com.lw.modularmachine.machine.recipe.resource;

import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceLocation;

import com.mojang.serialization.DynamicOps;

import java.util.Collection;
import java.util.Objects;
import java.util.Set;

/**
 * Internal registry-aware builder declarations, confined to one descriptor's
 * native fields.
 */
public final class RecipeResourceBuilderDeclarations {

    private RecipeResourceBuilderDeclarations() {}

    public static <D> RecipeResources.Entry<D> capture(RecipeResourceType<D> type, D data) {
        RecipeResourceDefinitions.requireRegistered(Objects.requireNonNull(type, "type"));
        var entry = new RecipeResources.Entry<>(type, data);
        if (type.isEmpty(entry.data())) {
            throw new IllegalArgumentException("Resource declaration must contain an input or output: " + type.id());
        }

        return entry;
    }

    public static <T> RecipeResources.Entry<?> decode(ResourceLocation id, T declaration, DynamicOps<T> ops, HolderLookup.Provider registries) {
        var type = RecipeResourceDefinitions.find(Objects.requireNonNull(id, "id"))
                .orElseThrow(() -> new IllegalArgumentException("Unknown recipe resource definition: " + id));
        return decodeType(type, Objects.requireNonNull(declaration, "declaration"), ops, registries);
    }

    private static <D, T> RecipeResources.Entry<D> decodeType(RecipeResourceType<D> type, T declaration, DynamicOps<T> ops, HolderLookup.Provider registries) {
        var fields = ops.getMap(declaration).getOrThrow(IllegalArgumentException::new);
        requireFields(
                type,
                fields.entries().map(field -> ops.getStringValue(field.getFirst()).getOrThrow(IllegalArgumentException::new))
                        .toList());
        var parsed = capture(type, type.nativeCodec().decode(ops, fields).getOrThrow(IllegalArgumentException::new));
        return snapshot(parsed, registries);
    }

    /**
     * A custom descriptor owns its field validation and detached data
     * representation.
     */
    public static <D> RecipeResources.Entry<D> snapshot(RecipeResources.Entry<D> entry, HolderLookup.Provider registries) {
        return roundTrip(entry, registries).entry();
    }

    public static <D> CompoundTag encode(RecipeResources.Entry<D> entry, HolderLookup.Provider registries) {
        return roundTrip(entry, registries).fields();
    }

    private record Validated<D>(RecipeResources.Entry<D> entry, CompoundTag fields) {}

    private static <D> Validated<D> roundTrip(RecipeResources.Entry<D> entry, HolderLookup.Provider registries) {
        var type = entry.type();
        capture(type, entry.data());
        var ops = Objects.requireNonNull(registries, "registries").createSerializationContext(NbtOps.INSTANCE);
        var declaration = (CompoundTag) type.nativeCodec().codec().encodeStart(ops, entry.data())
                .getOrThrow(IllegalArgumentException::new);
        requireFields(type, declaration.getAllKeys());
        var restored = capture(
                type,
                type.nativeCodec().codec().parse(ops, declaration.copy()).getOrThrow(IllegalArgumentException::new));
        var normalized = (CompoundTag) type.nativeCodec().codec().encodeStart(ops, restored.data())
                .getOrThrow(IllegalArgumentException::new);
        requireFields(type, normalized.getAllKeys());
        if (!declaration.equals(normalized)) {
            throw new IllegalArgumentException("Lossy resource declaration codec: " + type.id());
        }

        return new Validated<>(restored, normalized);
    }

    private static void requireFields(RecipeResourceType<?> type, Collection<String> declaration) {
        Set<String> owned = RecipeResourceDefinitions.fields(type);
        if (declaration.isEmpty()) {
            throw new IllegalArgumentException("Resource declaration cannot be empty: " + type.id());
        }
        for (var field : declaration) {
            if (!owned.contains(field)) {
                throw new IllegalArgumentException("Field is not owned by recipe resource " + type.id() + ": " + field);
            }
        }
    }
}
