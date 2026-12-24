package com.lw.modularmachine.machine.recipe.search.index.item;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.api.recipe.search.RecipeSearchCondition;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.CompiledRecipeSet;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchConditionCompiler;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputIndex;
import com.lw.modularmachine.machine.recipe.search.index.RequiredInputQuery;
import com.lw.modularmachine.machine.recipe.search.index.ResourceInputQuery;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectLinkedOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectSets;
import it.unimi.dsi.fastutil.objects.Reference2ObjectMaps;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Catalog-owned necessary item conditions. An entire union is one token;
 * separate required rows remain conjunctive. Aliases never authorize payment.
 */
public final class ItemRecipeIndex {

    private final RequiredInputIndex<ItemResourceKey> inputs;
    private final Set<ItemResourceKey> aliases;
    private final Set<ItemResourceKey> matchers;
    private final Map<Item, List<ItemMatcherBinding>> byItem;
    private final Map<ItemResourceKey, ItemMatcherBinding> byExactKey;
    private final BitSet fallbackRanks;
    private final Map<RecipeSearchCondition, List<ItemResourceKey>> observedLeaves;
    private final Map<ItemResourceKey, IntArrayList> ranksByConditionKey;

    public ItemRecipeIndex(CompiledRecipeSet<ItemResourceKey> recipes, List<RecipeSearchBinding> bindings) {
        this(recipes,
                new BoundClauses(
                        bindings.stream()
                                .map(
                                        binding -> RecipeSearchConditionCompiler.project(binding.condition(), ResourceType.ITEM).map(
                                                clauses -> clauses.stream()
                                                        .map(
                                                                clause -> clause.stream().map(RecipeSearchCondition.Item.class::cast)
                                                                        .map(RecipeSearchCondition.Item::requirement).toList())
                                                        .toList()))
                                .toList()),
                List.of());
    }

    public static ItemRecipeIndex withBoundClauses(CompiledRecipeSet<ItemResourceKey> recipes, List<List<List<RecipeSearchBinding.ItemGroup>>> clauses) {
        return withBoundClauses(recipes, clauses, List.of());
    }

    public static ItemRecipeIndex withBoundClauses(CompiledRecipeSet<ItemResourceKey> recipes, List<List<List<RecipeSearchBinding.ItemGroup>>> clauses, List<RecipeSearchCondition> leaves) {
        return new ItemRecipeIndex(recipes, new BoundClauses(clauses.stream().map(Optional::of).toList()), leaves);
    }

    private record BoundClauses(List<Optional<List<List<RecipeSearchBinding.ItemGroup>>>> recipes) {}

    private ItemRecipeIndex(CompiledRecipeSet<ItemResourceKey> recipes, BoundClauses bound, List<RecipeSearchCondition> leaves) {
        var bindings = bound.recipes();
        if (bindings.size() != recipes.size()) {
            throw new IllegalArgumentException("Recipe item bindings must match the catalog rank space");
        }
        var rawConditions = new ArrayList<List<List<ItemResourceKey>>>(recipes.size());
        var rawMatchers = new ObjectLinkedOpenHashSet<ItemResourceKey>();
        var collectedAliases = new ObjectOpenHashSet<ItemResourceKey>();
        fallbackRanks = new BitSet(recipes.size());
        for (int rank = 0; rank < recipes.candidates().size(); rank++) {
            var clauses = bindings.get(rank);
            if (clauses.isEmpty()) {
                fallbackRanks.set(rank);
                rawConditions.add(List.of());
                continue;
            }
            var required = new ArrayList<List<ItemResourceKey>>();
            for (var clause : clauses.orElseThrow()) {
                var alternatives = new ObjectLinkedOpenHashSet<ItemResourceKey>();
                for (var group : clause) {
                    alternatives.add(ItemResourceKey.ofMatcher(group.matcher(), group.selector()));
                    if (group.captureItemAlias()) {
                        var itemId = (ItemInputMatcher.ItemId) group.matcher();
                        collectedAliases.add(ItemResourceKey.itemOnlyAlias(itemId.id(), group.selector()));
                    }
                }
                if (!alternatives.isEmpty()) {
                    required.add(List.copyOf(alternatives));
                    alternatives.stream().filter(ItemResourceKey::logicalMatcher).forEach(rawMatchers::add);
                    alternatives.stream().filter(key -> !key.logicalMatcher() && key.ignoresComponents())
                            .forEach(collectedAliases::add);
                }
            }
            rawConditions.add(List.copyOf(required));
        }

        var leafKeys = new Reference2ObjectOpenHashMap<RecipeSearchCondition, ItemResourceKey>();
        for (var condition : leaves) {
            if (condition instanceof RecipeSearchCondition.Item leaf) {
                var group = leaf.requirement();
                var key = ItemResourceKey.ofMatcher(group.matcher(), group.selector());
                rawMatchers.add(key);
                leafKeys.put(condition, key);
            }
        }
        var reverse = new Object2ObjectOpenHashMap<Item, ObjectLinkedOpenHashSet<ItemMatcherBinding>>();
        var exactReverse = new Object2ObjectOpenHashMap<ItemResourceKey, ItemMatcherBinding>();
        for (var matcherKey : rawMatchers) {
            var matcher = matcherKey.matcher().orElseThrow();
            if (matcher instanceof ItemInputMatcher.Exact exact) {
                // Every physical slot already has this exact component/selector key.
                // Looking it up must not visit every other component variant of the item.
                exactReverse
                        .put(ItemResourceKey.exactMatcherKey(exact, matcherKey.selector()), new ItemMatcherBinding(matcherKey));
            } else {
                addMembers(matcherKey, matcher, reverse);
            }
        }

        var rows = new ArrayList<RequiredInputIndex.RecipeInputGroups<ItemResourceKey>>(recipes.size());
        var conditionRanks = new Object2ObjectOpenHashMap<ItemResourceKey, IntArrayList>();
        for (int rank = 0; rank < rawConditions.size(); rank++) {
            var indexed = rawConditions.get(rank);
            rows.add(new RequiredInputIndex.RecipeInputGroups<>(recipes.candidates().get(rank).id(), indexed));
            for (var condition : indexed) {
                for (var key : condition) {
                    conditionRanks.computeIfAbsent(key, ignored -> new IntArrayList(1)).add(rank);
                }
            }
        }
        inputs = RequiredInputIndex.grouped(rows);
        aliases = ObjectSets.unmodifiable(collectedAliases);
        matchers = ObjectSets.unmodifiable(rawMatchers);
        var observed = new Reference2ObjectOpenHashMap<RecipeSearchCondition, List<ItemResourceKey>>(leafKeys.size());
        leafKeys.forEach((condition, key) -> {
            observed.put(condition, List.of(key));
        });
        observedLeaves = Reference2ObjectMaps.unmodifiable(observed);
        var frozenReverse = new Object2ObjectOpenHashMap<Item, List<ItemMatcherBinding>>(reverse.size());
        reverse.forEach((item, members) -> frozenReverse.put(item, List.copyOf(members)));
        byItem = Object2ObjectMaps.unmodifiable(frozenReverse);
        byExactKey = Object2ObjectMaps.unmodifiable(exactReverse);
        ranksByConditionKey = Object2ObjectMaps.unmodifiable(conditionRanks);
    }

    private static void addMembers(ItemResourceKey condition, ItemInputMatcher matcher, Map<Item, ObjectLinkedOpenHashSet<ItemMatcherBinding>> reverse) {
        switch (matcher) {
            case ItemInputMatcher.Exact exact -> {
                var stack = exact.prototype().item().orElseThrow();
                reverse.computeIfAbsent(stack.getItem(), ignored -> new ObjectLinkedOpenHashSet<>())
                        .add(new ItemMatcherBinding(condition));
            }
            case ItemInputMatcher.ItemId item -> addBroadMember(condition, item.id(), reverse);
            case ItemInputMatcher.Tag tag -> tag.members().forEach(id -> addBroadMember(condition, id, reverse));
            case ItemInputMatcher.AnyOf union -> union.values().forEach(value -> addMembers(condition, value, reverse));
        }
    }

    private static void addBroadMember(ItemResourceKey condition, ResourceLocation id, Map<Item, ObjectLinkedOpenHashSet<ItemMatcherBinding>> reverse) {
        var item = BuiltInRegistries.ITEM.getOptional(id)
                .orElseThrow(() -> new IllegalArgumentException("Unknown matcher item: " + id));
        reverse.computeIfAbsent(item, ignored -> new ObjectLinkedOpenHashSet<>()).add(new ItemMatcherBinding(condition));
    }

    public RequiredInputIndex<ItemResourceKey> inputs() {
        return inputs;
    }

    public Set<ItemResourceKey> aliases() {
        return aliases;
    }

    public Set<ItemResourceKey> matchers() {
        return matchers;
    }

    public BitSet fallbackRanks() {
        return (BitSet) fallbackRanks.clone();
    }

    /**
     * Returns every recipe rank whose item necessary conditions mention one of the
     * newly available captured keys. All conjunctive conditions are indexed, not
     * just the selectivity anchor used by the normal query.
     *
     * <p>
     * Callers must pass the same physical and logical matcher keys that the
     * captured item query uses. Extra ranks are safe: the new candidate query
     * rechecks each complete condition before accepting a recipe.
     * </p>
     */
    public BitSet potentiallyAffectedRanks(Set<ItemResourceKey> newlyAvailableKeys) {
        var affected = new BitSet();
        for (var key : newlyAvailableKeys) {
            var ranks = ranksByConditionKey.get(key);
            if (ranks != null) {
                ranks.forEach((int rank) -> affected.set(rank));
            }
        }
        return affected;
    }

    public List<ItemMatcherBinding> matchers(Item item) {
        return byItem.getOrDefault(item, List.of());
    }

    /**
     * Exact aliases are resolved from the slot's existing immutable physical key.
     */
    public ItemMatcherBinding exactMatcher(ItemResourceKey physical) {
        return byExactKey.get(physical);
    }

    public boolean indexable(String recipeId) {
        int rank = inputs.rankOf(recipeId);
        return rank < 0 || !fallbackRanks.get(rank);
    }

    /**
     * The captured resource map must remain immutable for the returned query
     * lifetime.
     */
    public ResourceInputQuery query(Map<ItemResourceKey, Long> captured) {
        var available = captured.keySet();
        var anchors = RequiredInputQuery.fromImmutableSnapshot(inputs, captured);
        return new ResourceInputQuery() {

            @Override
            public LeafMatcher leafMatcher(RecipeSearchCondition condition) {
                var keys = observedLeaves.get(condition);
                return keys == null ? null : RequiredInputQuery.observeLeaf(available, keys);
            }

            @Override
            public boolean hasAnchors() {
                return anchors.hasAnchors();
            }

            @Override
            public int candidateCount() {
                return anchors.candidateCount();
            }

            @Override
            public BitSet select(Set<String> allowedIds) {
                var selected = anchors.select(allowedIds);
                retainMatches(selected);
                return selected;
            }

            @Override
            public void retainMatches(BitSet selected) {
                for (int rank = selected.nextSetBit(0); rank >= 0; rank = selected.nextSetBit(rank + 1)) {
                    if (!matchesRank(rank)) {
                        selected.clear(rank);
                    }
                }
            }

            @Override
            public boolean matchesRank(int rank) {
                return inputs.matchesRequiredConditions(rank, available);
            }

            @Override
            public CandidateRanks candidateRanks(Set<String> allowedIds, int rankLimit) {
                var cursor = inputs.candidateRanks(available, allowedIds, rankLimit);
                return new CandidateRanks() {

                    @Override
                    public int advance(int budget) {
                        return cursor.advance(budget);
                    }

                    @Override
                    public boolean complete() {
                        return cursor.complete();
                    }

                    @Override
                    public int nextRank() {
                        return cursor.nextRank();
                    }
                };
            }

            @Override
            public RankMatcher matcher(int rank) {
                return new RankMatcher() {

                    private final RequiredInputIndex.RankConditionMatcher<ItemResourceKey> matcher = inputs
                            .conditionMatcher(rank, available);

                    @Override
                    public int advance(int budget) {
                        return matcher.advance(budget);
                    }

                    @Override
                    public boolean complete() {
                        return matcher.complete();
                    }

                    @Override
                    public boolean matches() {
                        if (!complete()) {
                            throw new IllegalStateException("Item conditions are still pending");
                        }
                        return matcher.matches();
                    }
                };
            }
        };
    }
}
