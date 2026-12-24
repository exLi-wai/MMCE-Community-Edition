package com.lw.modularmachine.api.recipe;

import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Closed item matching language. Tags contain the authoritative membership of
 * their catalog generation; matching never reads live registry tags.
 */
public sealed interface ItemInputMatcher permits ItemInputMatcher.Exact, ItemInputMatcher.ItemId, ItemInputMatcher.Tag, ItemInputMatcher.AnyOf {

    Codec<ItemInputMatcher> CODEC = Codec.STRING.dispatch("kind", ItemInputMatcher::kind, ItemInputMatcher::codec);

    String kind();

    boolean matches(ItemStack stack);

    List<ItemStack> candidates();

    default ItemInputMatcher resolveTags(RecipeAdapterTags tags) {
        return this;
    }

    default ItemInputMatcher capture(HolderLookup.Provider registries) {
        return capture(registries.createSerializationContext(NbtOps.INSTANCE));
    }

    default ItemInputMatcher capture(DynamicOps<net.minecraft.nbt.Tag> ops) {
        return this;
    }

    private static MapCodec<? extends ItemInputMatcher> codec(String kind) {
        return switch (kind) {
            case "exact" -> Exact.CODEC;
            case "item" -> ItemId.CODEC;
            case "tag" -> Tag.CODEC;
            case "any_of" -> AnyOf.CODEC;
            default -> throw new IllegalArgumentException("Unknown item matcher kind: " + kind);
        };
    }

    record Exact(RecipeStackPrototype prototype) implements ItemInputMatcher {

        private static final MapCodec<Exact> CODEC = RecordCodecBuilder.mapCodec(
                instance -> instance
                        .group(
                                Codec.lazyInitialized(() -> ItemStack.SINGLE_ITEM_CODEC).fieldOf("stack")
                                        .forGetter(value -> value.prototype().item().orElseThrow()),
                                RecipeStackPrototype.COMPONENT_OPS.forGetter(ignored -> NbtOps.INSTANCE))
                        .apply(
                                instance,
                                (stack, ops) -> new Exact(RecipeStackPrototype.of(Optional.of(stack), Optional.empty()).capture(ops))));

        public Exact(ItemStack stack) {
            this(RecipeStackPrototype.of(Optional.of(stack.copyWithCount(1)), Optional.empty()));
        }

        public Exact {
            Objects.requireNonNull(prototype, "prototype");
            if (!prototype.hasItem()) {
                throw new IllegalArgumentException("Exact item matcher needs an item");
            }
        }

        @Override
        public String kind() {
            return "exact";
        }

        @Override
        public boolean matches(ItemStack stack) {
            return ItemStack.isSameItemSameComponents(prototype.item().orElseThrow(), stack);
        }

        @Override
        public List<ItemStack> candidates() {
            return List.of(prototype.item().orElseThrow());
        }

        @Override
        public ItemInputMatcher capture(HolderLookup.Provider registries) {
            return capture(registries.createSerializationContext(NbtOps.INSTANCE));
        }

        @Override
        public ItemInputMatcher capture(DynamicOps<net.minecraft.nbt.Tag> ops) {
            var captured = prototype.capture(ops);
            return captured == prototype ? this : new Exact(captured);
        }
    }

    record ItemId(ResourceLocation id) implements ItemInputMatcher {

        private static final MapCodec<ItemId> CODEC = ResourceLocation.CODEC.xmap(ItemId::new, ItemId::id).fieldOf("id");

        public ItemId {
            Objects.requireNonNull(id, "id");
        }

        @Override
        public String kind() {
            return "item";
        }

        @Override
        public boolean matches(ItemStack stack) {
            return !stack.isEmpty() && id.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()));
        }

        @Override
        public List<ItemStack> candidates() {
            return List.of(
                    new ItemStack(
                            BuiltInRegistries.ITEM.getOptional(id)
                                    .orElseThrow(() -> new IllegalArgumentException("Unknown item matcher: " + id))));
        }
    }

    record Tag(ResourceLocation id, List<ResourceLocation> members) implements ItemInputMatcher {

        private static final MapCodec<Tag> CODEC = RecordCodecBuilder.mapCodec(
                instance -> instance
                        .group(
                                ResourceLocation.CODEC.fieldOf("id").forGetter(Tag::id),
                                ResourceLocation.CODEC.listOf().optionalFieldOf("members", List.of()).forGetter(Tag::members))
                        .apply(instance, Tag::new));

        public Tag(ResourceLocation id) {
            this(id, List.of());
        }

        public Tag {
            Objects.requireNonNull(id, "id");
            members = members.stream().distinct().sorted().toList();
        }

        @Override
        public String kind() {
            return "tag";
        }

        @Override
        public boolean matches(ItemStack stack) {
            return !stack.isEmpty() && Collections.binarySearch(members, BuiltInRegistries.ITEM.getKey(stack.getItem())) >= 0;
        }

        @Override
        public List<ItemStack> candidates() {
            return members.stream().map(id -> new ItemId(id).candidates().getFirst()).toList();
        }

        @Override
        public ItemInputMatcher resolveTags(RecipeAdapterTags tags) {
            return new Tag(id, tags.items(id).stream().map(BuiltInRegistries.ITEM::getKey).toList());
        }
    }

    record AnyOf(List<ItemInputMatcher> values) implements ItemInputMatcher {

        private static final MapCodec<AnyOf> CODEC = Codec.lazyInitialized(() -> ItemInputMatcher.CODEC).listOf()
                .xmap(AnyOf::new, AnyOf::values).fieldOf("values");

        public AnyOf {
            var normalized = new LinkedHashSet<ItemInputMatcher>();
            for (var value : values) {
                if (value instanceof AnyOf union) {
                    normalized.addAll(union.values());
                } else {
                    normalized.add(Objects.requireNonNull(value));
                }
            }
            values = List.copyOf(normalized);
            if (values.isEmpty()) {
                throw new IllegalArgumentException("Item union needs nonempty members");
            }
        }

        @Override
        public String kind() {
            return "any_of";
        }

        @Override
        public boolean matches(ItemStack stack) {
            return values.stream().anyMatch(value -> value.matches(stack));
        }

        @Override
        public List<ItemStack> candidates() {
            var result = new ArrayList<ItemStack>();
            for (var value : values) {
                result.addAll(value.candidates());
            }
            return List.copyOf(result);
        }

        @Override
        public ItemInputMatcher resolveTags(RecipeAdapterTags tags) {
            return new AnyOf(values.stream().map(value -> value.resolveTags(tags)).toList());
        }

        @Override
        public ItemInputMatcher capture(HolderLookup.Provider registries) {
            return capture(registries.createSerializationContext(NbtOps.INSTANCE));
        }

        @Override
        public ItemInputMatcher capture(DynamicOps<net.minecraft.nbt.Tag> ops) {
            var captured = values.stream().map(value -> value.capture(ops)).toList();
            for (int index = 0; index < values.size(); index++) {
                if (captured.get(index) != values.get(index)) {
                    return new AnyOf(captured);
                }
            }
            return this;
        }
    }
}
