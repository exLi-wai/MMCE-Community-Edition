package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAllocationMode;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeScriptOptions;
import com.lw.modularmachine.machine.network.NetworkHatchResource;
import com.lw.modularmachine.machine.network.pattern.PatternResourceKey;
import com.lw.modularmachine.machine.recipe.allocation.PatternItemCapacityAllocation;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/** Detached, resumable declaration vector proof. Symbolic domains never become payment keys. */
final class PatternIngredientInputs {

    private final List<ItemAmount> ordinary;
    private final List<IngredientArrayData.Group> groups;
    private final List<RecipeScriptOptions.ItemCallbacks> callbacks;

    PatternIngredientInputs(List<ItemAmount> ordinary, List<IngredientArrayData.Group> groups, List<RecipeScriptOptions.ItemCallbacks> callbacks) {
        this.ordinary = ordinary;
        this.groups = groups;
        this.callbacks = callbacks;
    }

    PatternCompatibilityProof begin(Map<PatternResourceKey, Long> pattern, Map<PatternResourceKey, Long> fixed, String selector, HolderLookup.Provider registries) {
        return new Proof(pattern, fixed, selector, registries);
    }

    private record PatternItem(PatternResourceKey key, ItemStack stack, long deficit) {}

    private record MixedRow(BitSet keys, long amount, boolean unlisted) {}

    private record Option(int key, long amount, MixedRow mixed) {}

    private enum Stage {
        PATTERN,
        ITEM_ORDER,
        CALLBACKS,
        ROWS,
        GROUPS,
        MATCH,
        DOMAIN,
        SEARCH,
        LEAF_KEYS,
        LEAF_ROWS,
        SOLVE,
        FINISHED
    }

    private final class Proof implements PatternCompatibilityProof {

        private final Map<PatternResourceKey, Long> pattern;
        private final Map<PatternResourceKey, Long> fixed;
        private final String selector;
        private final HolderLookup.Provider registries;
        private final Iterator<Map.Entry<PatternResourceKey, Long>> patternEntries;
        private final TreeMap<String, PatternItem> sortedItems = new TreeMap<>();
        private final ArrayList<PatternItem> items = new ArrayList<>();
        private final BitSet checked = new BitSet();
        private final ArrayList<List<Option>> tasks = new ArrayList<>();
        private Iterator<PatternItem> itemOrder;
        private Status status = Status.PENDING;
        private Stage stage = Stage.PATTERN;
        private int index;
        private int groupIndex;
        private int choiceIndex;
        private IngredientArrayData.Group group;
        private ArrayList<Option> options;
        private boolean groupBranch;
        private ItemInputMatcher matcher;
        private ItemAllocationMode allocation;
        private long amount;
        private BitSet matches;
        private int keyIndex;
        private int memberIndex;
        private int tagIndex;
        private int[] next;
        private Option[] chosen;
        private long[] selected;
        private int depth;
        private long[] supplies;
        private long[] requiredSupplies;
        private long[] demands;
        private PatternItemCapacityAllocation flow;
        private boolean closed;

        private Proof(Map<PatternResourceKey, Long> pattern, Map<PatternResourceKey, Long> fixed, String selector, HolderLookup.Provider registries) {
            this.pattern = pattern;
            this.fixed = fixed;
            this.selector = selector;
            this.registries = registries;
            patternEntries = pattern.entrySet().iterator();
        }

        @Override
        public Status status() {
            return status;
        }

        @Override
        public int advance(int budget) {
            if (closed) {
                throw new IllegalStateException("Pattern declaration proof is closed");
            }
            if (budget < 0) {
                throw new IllegalArgumentException("Negative declaration vector budget");
            }
            int used = 0;
            while (status == Status.PENDING && used < budget) {
                if (stage == Stage.SOLVE) {
                    int work = flow.advance(budget - used);
                    used += work;
                    if (flow.complete()) {
                        if (flow.feasible()) {
                            finish(Status.MATCH);
                        } else {
                            backtrack();
                        }
                    } else if (work == 0) {
                        break;
                    }
                    continue;
                }
                used++;
                switch (stage) {
                    case PATTERN -> capturePattern();
                    case ITEM_ORDER -> orderItem();
                    case CALLBACKS -> captureCallback();
                    case ROWS -> captureRow();
                    case GROUPS -> captureGroup();
                    case MATCH -> matchMember();
                    case DOMAIN -> checkDomain();
                    case SEARCH -> choose();
                    case LEAF_KEYS -> leafKey();
                    case LEAF_ROWS -> leafRow();
                    default -> throw new IllegalStateException("Unexpected declaration vector stage");
                }
            }

            return used;
        }

        private void capturePattern() {
            if (!patternEntries.hasNext()) {
                itemOrder = sortedItems.values().iterator();
                stage = Stage.ITEM_ORDER;
                return;
            }
            var entry = patternEntries.next();
            long base = fixed.getOrDefault(entry.getKey(), 0L);
            if (entry.getKey().resource(registries) instanceof NetworkHatchResource.Item item) {
                if (base > entry.getValue()) {
                    finish(Status.NO_MATCH);
                    return;
                }
                sortedItems.put(entry.getKey().save().toString(), new PatternItem(entry.getKey(), item.stack(), entry.getValue() - base));
            } else if (!Objects.equals(fixed.get(entry.getKey()), entry.getValue())) {
                finish(Status.NO_MATCH);
            }
        }

        private void orderItem() {
            if (itemOrder.hasNext()) {
                items.add(itemOrder.next());
            } else {
                sortedItems.clear();
                stage = Stage.CALLBACKS;
            }
        }

        private void captureCallback() {
            if (index == callbacks.size()) {
                index = 0;
                stage = Stage.ROWS;
                return;
            }
            var binding = callbacks.get(index++);
            if (binding.io() == RecipeModifier.Io.INPUT && (binding.checker().isPresent() || !binding.modifiers().isEmpty())) {
                checked.set(binding.row());
            }
        }

        private void captureRow() {
            if (index == ordinary.size()) {
                stage = Stage.GROUPS;
                return;
            }
            int rowIndex = index++;
            var row = ordinary.get(rowIndex);
            if (row.matcher().isEmpty() || !selector.equals(row.selector())) {
                return;
            }
            if (row.chance() != 1 || row.minimumAmount() != row.amount()) {
                finish(Status.UNSUPPORTED);
                return;
            }
            options = new ArrayList<>();
            groupBranch = false;
            beginMatcher(row.matcher().orElseThrow(), row.amount(), row.allocation(), checked.get(rowIndex));
        }

        private void captureGroup() {
            if (group == null) {
                if (groupIndex == groups.size()) {
                    next = new int[tasks.size() + 1];
                    chosen = new Option[tasks.size()];
                    selected = new long[items.size()];
                    stage = Stage.SEARCH;
                    return;
                }
                group = groups.get(groupIndex++);
                choiceIndex = 0;
                options = new ArrayList<>();
                if (group.optional() || group.chance() != 1 || !group.resource().equals("item") || !group.recipeModifiers().isEmpty()) {
                    finish(Status.UNSUPPORTED);
                }
                return;
            }
            if (choiceIndex == group.alternatives().size()) {
                if (selector.equals(group.selector())) {
                    tasks.add(options);
                }
                group = null;
                options = null;
                return;
            }
            var choice = group.alternatives().get(choiceIndex++);
            if (choice.chance() != 1 || choice.minAmount() != choice.maxAmount() || choice.checker().isPresent() || !choice.modifiers().isEmpty()) {
                finish(Status.UNSUPPORTED);
                return;
            }
            if (selector.equals(group.selector())) {
                groupBranch = true;
                beginMatcher(choice.itemMatcher(), choice.amount(), choice.allocation(), false);
            }
        }

        private void beginMatcher(ItemInputMatcher matcher, long amount, ItemAllocationMode allocation, boolean checked) {
            this.matcher = matcher;
            this.amount = amount;
            try {
                this.allocation = allocation.effective(checked);
            } catch (IllegalArgumentException unsupported) {
                finish(Status.UNSUPPORTED);
                return;
            }
            matches = new BitSet(items.size());
            keyIndex = 0;
            memberIndex = 0;
            tagIndex = 0;
            stage = Stage.MATCH;
        }

        private int memberCount() {
            return matcher instanceof ItemInputMatcher.AnyOf union ? union.values().size() : 1;
        }

        private ItemInputMatcher member(int index) {
            return matcher instanceof ItemInputMatcher.AnyOf union ? union.values().get(index) : matcher;
        }

        private void matchMember() {
            if (keyIndex == items.size()) {
                memberIndex = 0;
                stage = Stage.DOMAIN;
                return;
            }
            boolean accepted = member(memberIndex++).matches(items.get(keyIndex).stack());
            if (accepted) {
                matches.set(keyIndex);
                if (allocation == ItemAllocationMode.SINGLE_KEY) {
                    options.add(new Option(keyIndex, amount, null));
                }
            }
            if (accepted || memberIndex == memberCount()) {
                keyIndex++;
                memberIndex = 0;
            }
        }

        private void checkDomain() {
            if (memberIndex == memberCount()) {
                completeMatcher(false);
                return;
            }
            var member = member(memberIndex);
            boolean unlisted;
            if (member instanceof ItemInputMatcher.Exact exact) {
                var key = PatternResourceKey.capture(new NetworkHatchResource.Item(exact.prototype().item().orElseThrow()), registries);
                unlisted = !pattern.containsKey(key);
            } else if (member instanceof ItemInputMatcher.ItemId item) {
                unlisted = BuiltInRegistries.ITEM.getOptional(item.id()).filter(value -> value != Items.AIR).isPresent();
            } else if (member instanceof ItemInputMatcher.Tag tag) {
                if (tagIndex == tag.members().size()) {
                    tagIndex = 0;
                    memberIndex++;
                    return;
                }
                // A captured member ID can be air or absent. Only a real, nonempty
                // item gives this matcher an unlisted exact component variant.
                unlisted = BuiltInRegistries.ITEM.getOptional(tag.members().get(tagIndex++))
                        .filter(value -> value != Items.AIR).isPresent();
                if (unlisted) {
                    completeMatcher(true);
                }
                return;
            } else {
                finish(Status.UNSUPPORTED);
                return;
            }
            memberIndex++;
            // Item and Tag accept arbitrary exact component variants. This proves an
            // infinite remaining class without synthesizing one of its payment keys.
            if (unlisted) {
                completeMatcher(true);
            }
        }

        private void completeMatcher(boolean unlisted) {
            if (allocation == ItemAllocationMode.MIXED) {
                options.add(new Option(-1, 0, new MixedRow(matches, amount, unlisted)));
            } else if (unlisted) {
                options.add(new Option(-1, amount, null));
            }
            if (!groupBranch) {
                tasks.add(options);
                options = null;
            }
            matcher = null;
            matches = null;
            stage = groupBranch ? Stage.GROUPS : Stage.ROWS;
        }

        private void choose() {
            if (depth == tasks.size()) {
                supplies = new long[items.size() + chosen.length];
                requiredSupplies = new long[supplies.length];
                demands = new long[chosen.length];
                index = 0;
                stage = Stage.LEAF_KEYS;
                return;
            }
            if (next[depth] == tasks.get(depth).size()) {
                next[depth] = 0;
                backtrack();
                return;
            }
            var option = tasks.get(depth).get(next[depth]++);
            if (option.key() >= 0) {
                if (option.amount() > items.get(option.key()).deficit() - selected[option.key()]) {
                    return;
                }
                selected[option.key()] += option.amount();
            }
            chosen[depth++] = option;
            next[depth] = 0;
        }

        private void backtrack() {
            if (flow != null) {
                flow.close();
            }
            flow = null;
            supplies = null;
            requiredSupplies = null;
            demands = null;
            if (depth == 0) {
                finish(Status.NO_MATCH);
                return;
            }
            var option = chosen[--depth];
            if (option.key() >= 0) {
                selected[option.key()] -= option.amount();
            }
            chosen[depth] = null;
            stage = Stage.SEARCH;
        }

        private void leafKey() {
            if (index == items.size()) {
                index = 0;
                stage = Stage.LEAF_ROWS;
                return;
            }
            long deficit = items.get(index).deficit() - selected[index];
            supplies[index] = deficit;
            requiredSupplies[index++] = deficit;
        }

        private void leafRow() {
            if (index == chosen.length) {
                flow = new PatternItemCapacityAllocation(supplies, demands, requiredSupplies, (row, supply) -> {
                    var mixed = chosen[row].mixed();
                    return mixed != null && (supply < items.size() ? mixed.keys().get(supply) : supply == items.size() + row);
                }, null, false);
                stage = Stage.SOLVE;
                return;
            }
            var mixed = chosen[index].mixed();
            if (mixed != null) {
                demands[index] = mixed.amount();
                supplies[items.size() + index] = mixed.unlisted() ? mixed.amount() : 0;
            }
            index++;
        }

        private void finish(Status result) {
            status = result;
            stage = Stage.FINISHED;
            if (flow != null) {
                flow.close();
                flow = null;
            }
            supplies = null;
            requiredSupplies = null;
            demands = null;
        }

        @Override
        public void close() {
            closed = true;
            if (flow != null) {
                flow.close();
                flow = null;
            }
        }
    }
}
