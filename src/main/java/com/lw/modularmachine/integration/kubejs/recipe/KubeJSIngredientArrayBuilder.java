package com.lw.modularmachine.integration.kubejs.recipe;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAllocationMode;
import com.lw.modularmachine.api.recipe.RecipeItemCallbacks;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeStackPrototype;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.integration.kubejs.KubeJSNumbers;
import com.lw.modularmachine.machine.recipe.ingredient.RecipeItemIngredients;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.neoforged.neoforge.common.crafting.CompoundIngredient;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import dev.latvian.mods.rhino.util.HideFromJS;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/** Internal script facade for homogeneous input alternatives. */
public final class KubeJSIngredientArrayBuilder {

    private static final AtomicLong IDS = new AtomicLong();

    private enum SnapshotUse {
        INPUT,
        OUTPUT
    }

    private KubeJSIngredientArrayBuilder() {}

    public static IngredientArrayPrimer newBuilder() {
        return new IngredientArrayPrimer();
    }

    static void makeLastGroupCatalyst(List<IngredientArrayData.Group> groups, List<String> hints, List<RecipeModifier> rules) {
        var group = groups.getLast();
        groups.set(
                groups.size() - 1,
                new IngredientArrayData.Group(
                        group.alternatives(),
                        group.chance(),
                        !group.resource().equals("chemical"),
                        group.selector(),
                        true,
                        hints,
                        rules));
    }

    static void setLastGroupAllocation(List<IngredientArrayData.Group> groups, ItemAllocationMode mode, Function<String, RuntimeException> reject) {
        var group = groups.getLast();
        if (!group.resource().equals("item")) {
            throw reject.apply("Allocation policy requires an item input");
        }
        var alternatives = group.alternatives().stream().map(choice -> choice.withAllocation(mode)).toList();
        groups.set(
                groups.size() - 1,
                new IngredientArrayData.Group(
                        alternatives,
                        group.chance(),
                        group.parallelUnaffected(),
                        group.selector(),
                        group.optional(),
                        group.tooltips(),
                        group.recipeModifiers()));
    }

    static void setLastGroupChance(List<IngredientArrayData.Group> groups, double chance) {
        var group = groups.getLast();
        replaceLastGroup(groups, group, chance, group.parallelUnaffected(), group.selector());
    }

    static void setLastGroupParallelUnaffected(List<IngredientArrayData.Group> groups, boolean unaffected) {
        var group = groups.getLast();
        replaceLastGroup(groups, group, group.chance(), unaffected, group.selector());
    }

    static void setLastGroupSelector(List<IngredientArrayData.Group> groups, String selector) {
        var group = groups.getLast();
        replaceLastGroup(groups, group, group.chance(), group.parallelUnaffected(), selector);
    }

    private static void replaceLastGroup(List<IngredientArrayData.Group> groups, IngredientArrayData.Group group, double chance, boolean unaffected, String selector) {
        groups.set(
                groups.size() - 1,
                new IngredientArrayData.Group(
                        group.alternatives(),
                        chance,
                        unaffected,
                        selector,
                        group.optional(),
                        group.tooltips(),
                        group.recipeModifiers()));
    }

    record GroupCallbacks(
                          Map<ResourceLocation, RecipeItemCallbacks.Checker> checkers,
                          Map<ResourceLocation, RecipeItemCallbacks.Modifier> modifiers) {

        GroupCallbacks {
            checkers = Map.copyOf(checkers);
            modifiers = Map.copyOf(modifiers);
        }
    }

    public static final class IngredientArrayPrimer {

        private final Thread owner = Thread.currentThread();
        private final List<Choice> alternatives = new ArrayList<>();
        private final Map<ResourceLocation, RecipeItemCallbacks.Checker> checkers = new LinkedHashMap<>();
        private final Map<ResourceLocation, RecipeItemCallbacks.Modifier> modifiers = new LinkedHashMap<>();
        private Choice last;

        private IngredientArrayPrimer() {}

        private void requireMutable() {
            if (Thread.currentThread() != owner) {
                throw new IllegalStateException("Ingredient arrays must be edited on their declaration thread");
            }
        }

        // Dispatch before Rhino can coerce a tag into a single ItemStack or FluidStack.
        public IngredientArrayPrimer addIngredient(Object value) {
            appendIngredient(value);
            return this;
        }

        public IngredientArrayPrimer addIngredient(Object value, Object amount) {
            var ingredient = KubeJSRecipeArguments.itemIngredient(value);
            long count = KubeJSRecipeArguments.itemAmount(amount);
            if (ingredient != null) {
                return addIngredient(ingredient, count);
            }
            if (value instanceof CharSequence chemical) {
                return addChemical(KubeJSRecipeArguments.identifier(chemical.toString(), "chemical ingredient"), count);
            }
            if (value instanceof ItemStack stack) {
                return addItem(stack, count);
            }
            throw new IllegalArgumentException(
                    "A counted ingredient requires an item stack, an item ingredient or a chemical ID");
        }

        @HideFromJS
        public IngredientArrayPrimer addIngredient(ItemStack stack) {
            Objects.requireNonNull(stack, "item ingredient");
            return addItem(stack, stack.getCount());
        }

        @HideFromJS
        public IngredientArrayPrimer addIngredient(String ingredient) {
            if (ingredient != null && ingredient.startsWith("#")) {
                return addIngredient(tagIngredient(ingredient));
            }
            var id = KubeJSRecipeArguments.identifier(ingredient, "item ingredient");
            return addIngredient(
                    new ItemStack(
                            BuiltInRegistries.ITEM.getOptional(id)
                                    .orElseThrow(() -> new IllegalArgumentException("Unknown item ingredient " + id))));
        }

        @HideFromJS
        public IngredientArrayPrimer addIngredient(Ingredient ingredient) {
            return addIngredient(ingredient, 1L);
        }

        @HideFromJS
        public IngredientArrayPrimer addIngredient(Ingredient ingredient, Number amount) {
            return addIngredient(ingredient, KubeJSRecipeArguments.integer(amount, "ingredient amount", 1, Long.MAX_VALUE));
        }

        @HideFromJS
        public IngredientArrayPrimer addIngredient(Ingredient ingredient, String amount) {
            return addIngredient(ingredient, KubeJSRecipeArguments.integer(amount, "ingredient amount", 1, Long.MAX_VALUE));
        }

        private IngredientArrayPrimer addIngredient(Ingredient ingredient, long amount) {
            requireMutable();
            var choice = new Choice("item", null, null, null, amount);
            choice.ingredient = Objects.requireNonNull(ingredient, "ingredient");
            return append(choice);
        }

        @HideFromJS
        public IngredientArrayPrimer addIngredient(FluidStack stack) {
            Objects.requireNonNull(stack, "fluid ingredient");
            requireMutable();
            if (stack.isEmpty()) {
                throw new IllegalArgumentException("An ingredient array cannot contain an empty fluid");
            }
            return append(new Choice("fluid", null, stack.copyWithAmount(1), null, stack.getAmount()));
        }

        @HideFromJS
        public IngredientArrayPrimer addIngredient(ChemicalStackData stack) {
            Objects.requireNonNull(stack, "chemical ingredient");
            return addChemical(stack.chemical(), stack.amount());
        }

        @HideFromJS
        public IngredientArrayPrimer addIngredient(ChemicalRequirement stack) {
            Objects.requireNonNull(stack, "chemical ingredient");
            return addChemical(stack.chemical(), stack.amount()).setChance(stack.chance());
        }

        @HideFromJS
        public IngredientArrayPrimer addIngredient(String chemical, Number amount) {
            if (chemical != null && chemical.startsWith("#")) {
                return addIngredient(tagIngredient(chemical), amount);
            }
            return addChemical(
                    KubeJSRecipeArguments.identifier(chemical, "chemical ingredient"),
                    KubeJSRecipeArguments.integer(amount, "chemical ingredient amount", 1, Long.MAX_VALUE));
        }

        @HideFromJS
        public IngredientArrayPrimer addIngredient(String chemical, String amount) {
            if (chemical != null && chemical.startsWith("#")) {
                return addIngredient(tagIngredient(chemical), amount);
            }
            return addChemical(
                    KubeJSRecipeArguments.identifier(chemical, "chemical ingredient"),
                    KubeJSRecipeArguments.integer(amount, "chemical ingredient amount", 1, Long.MAX_VALUE));
        }

        public IngredientArrayPrimer addIngredients(List<?> ingredients) {
            requireMutable();
            for (var ingredient : ingredients) {
                appendIngredient(ingredient);
            }
            return this;
        }

        private void appendIngredient(Object ingredient) {
            if (ingredient instanceof ItemStack item) {
                addIngredient(item);
            } else if (ingredient instanceof FluidStack fluid) {
                addIngredient(fluid);
            } else if (ingredient instanceof ChemicalStackData chemical) {
                addIngredient(chemical);
            } else if (ingredient instanceof ChemicalRequirement chemical) {
                addIngredient(chemical);
            } else if (ingredient instanceof Ingredient item) {
                addIngredient(item);
            } else if (ingredient instanceof CharSequence item) {
                addIngredient(item.toString());
            } else {
                throw new IllegalArgumentException("Ingredient arrays accept Item.of, Fluid.of or a chemical declaration");
            }
        }

        public IngredientArrayPrimer addChancedIngredient(Object ingredient, Object chance) {
            return addIngredient(ingredient).setChance(chance);
        }

        @HideFromJS
        public IngredientArrayPrimer addChancedIngredient(ItemStack stack, Object chance) {
            return addIngredient(stack).setChance(chance);
        }

        @HideFromJS
        public IngredientArrayPrimer addChancedIngredient(Ingredient ingredient, Object chance) {
            return addIngredient(ingredient).setChance(chance);
        }

        @HideFromJS
        public IngredientArrayPrimer addChancedIngredient(FluidStack stack, Object chance) {
            return addIngredient(stack).setChance(chance);
        }

        @HideFromJS
        public IngredientArrayPrimer addChancedIngredient(ChemicalStackData stack, Object chance) {
            return addIngredient(stack).setChance(chance);
        }

        @HideFromJS
        public IngredientArrayPrimer addChancedIngredient(ChemicalRequirement stack, Object chance) {
            return addIngredient(stack).setChance(chance);
        }

        public IngredientArrayPrimer addChancedIngredient(String chemical, Number amount, Object chance) {
            return addIngredient(chemical, amount).setChance(chance);
        }

        public IngredientArrayPrimer addChancedIngredient(String chemical, String amount, Object chance) {
            return addIngredient(chemical, amount).setChance(chance);
        }

        public IngredientArrayPrimer setChance(Object chance) {
            var choice = requireLast();
            choice.chance = KubeJSNumbers.probability(chance);
            return this;
        }

        public IngredientArrayPrimer setAllocation(String allocation) {
            requireItem().allocation = ItemAllocationMode.parse(allocation);
            return this;
        }

        public IngredientArrayPrimer setMinMaxAmount(Number min, Number max) {
            return setMinMaxAmount(
                    KubeJSRecipeArguments.integer(min, "minimum ingredient amount", 0, Long.MAX_VALUE),
                    KubeJSRecipeArguments.integer(max, "maximum ingredient amount", 1, Long.MAX_VALUE));
        }

        public IngredientArrayPrimer setMinMaxAmount(String min, String max) {
            return setMinMaxAmount(
                    KubeJSRecipeArguments.integer(min, "minimum ingredient amount", 0, Long.MAX_VALUE),
                    KubeJSRecipeArguments.integer(max, "maximum ingredient amount", 1, Long.MAX_VALUE));
        }

        private IngredientArrayPrimer setMinMaxAmount(long min, long max) {
            var choice = requireItem();
            if (min > max) {
                throw new IllegalArgumentException("Minimum ingredient amount cannot exceed the maximum");
            }
            choice.minAmount = min;
            choice.amount = max;
            return this;
        }

        public IngredientArrayPrimer setChecker(String id) {
            requireItem().checker = KubeJSRecipeArguments.identifier(id, "ingredient checker");
            return this;
        }

        public IngredientArrayPrimer setChecker(RecipeItemCallbacks.Checker handler) {
            var choice = requireItem();
            choice.checker = nextId("checker");
            checkers.put(choice.checker, Objects.requireNonNull(handler, "checker"));
            return this;
        }

        public IngredientArrayPrimer addItemModifier(String id) {
            requireItem().modifiers.add(KubeJSRecipeArguments.identifier(id, "ingredient modifier"));
            return this;
        }

        public IngredientArrayPrimer addItemModifier(RecipeItemCallbacks.Modifier handler) {
            var choice = requireItem();
            var id = nextId("modifier");
            choice.modifiers.add(id);
            modifiers.put(id, Objects.requireNonNull(handler, "modifier"));
            return this;
        }

        /** Old build was optional and returned the same primer. */
        public IngredientArrayPrimer build() {
            requireMutable();
            if (alternatives.isEmpty()) {
                throw new IllegalArgumentException("Add an ingredient before building its alternatives");
            }
            return this;
        }

        public IngredientArrayData.Group snapshot() {
            var server = ServerLifecycleHooks.getCurrentServer();
            return snapshot(server == null ? null : server.registryAccess());
        }

        IngredientArrayData.Group snapshot(HolderLookup.Provider registries) {
            return snapshot(registries, SnapshotUse.INPUT);
        }

        IngredientArrayData.Group snapshotForOutput(HolderLookup.Provider registries) {
            return snapshot(registries, SnapshotUse.OUTPUT);
        }

        private IngredientArrayData.Group snapshot(HolderLookup.Provider registries, SnapshotUse use) {
            requireMutable();
            var resolved = new ArrayList<IngredientArrayData.Choice>();
            for (var choice : alternatives) {
                choice.appendSnapshots(resolved, registries, use);
            }
            return new IngredientArrayData.Group(resolved, 1, false, "");
        }

        GroupCallbacks callbacksFor(IngredientArrayData.Group group) {
            var groupCheckers = new LinkedHashMap<ResourceLocation, RecipeItemCallbacks.Checker>();
            var groupModifiers = new LinkedHashMap<ResourceLocation, RecipeItemCallbacks.Modifier>();
            for (var choice : group.alternatives()) {
                choice.checker().filter(checkers::containsKey).ifPresent(id -> groupCheckers.put(id, checkers.get(id)));
                for (var id : choice.modifiers()) {
                    if (modifiers.containsKey(id)) {
                        groupModifiers.put(id, modifiers.get(id));
                    }
                }
            }
            return new GroupCallbacks(groupCheckers, groupModifiers);
        }

        private IngredientArrayPrimer addItem(ItemStack stack, long amount) {
            requireMutable();
            if (stack.isEmpty() || amount < 1) {
                throw new IllegalArgumentException("An ingredient array cannot contain an empty item");
            }
            return append(new Choice("item", stack.copyWithCount(1), null, null, amount));
        }

        private IngredientArrayPrimer addChemical(ResourceLocation chemical, long amount) {
            requireMutable();
            if (amount < 1) {
                throw new IllegalArgumentException("Chemical ingredient quantities must be positive");
            }
            return append(new Choice("chemical", null, null, chemical, amount));
        }

        private IngredientArrayPrimer append(Choice choice) {
            if (last != null && !last.resource.equals(choice.resource)) {
                throw new IllegalArgumentException("Ingredient groups must use one resource kind");
            }
            alternatives.add(choice);
            last = choice;
            return this;
        }

        private Choice requireLast() {
            requireMutable();
            if (last == null) {
                throw new IllegalArgumentException("Add an ingredient before setting its properties");
            }
            return last;
        }

        private Choice requireItem() {
            var choice = requireLast();
            if (!choice.resource.equals("item")) {
                throw new IllegalArgumentException("Item callbacks require an item ingredient");
            }
            return choice;
        }

        private static ResourceLocation nextId(String kind) {
            return ResourceLocation
                    .fromNamespaceAndPath("kubejs", "mmcece/ingredient_array/" + IDS.incrementAndGet() + "/" + kind);
        }
    }

    private static final class Choice {

        private final String resource;
        private final ItemStack item;
        private final FluidStack fluid;
        private final ResourceLocation chemical;
        private long amount;
        private long minAmount;
        private Ingredient ingredient;
        private double chance = 1;
        private ItemAllocationMode allocation = ItemAllocationMode.AUTO;
        private ResourceLocation checker;
        private final List<ResourceLocation> modifiers = new ArrayList<>();

        private Choice(String resource, ItemStack item, FluidStack fluid, ResourceLocation chemical, long amount) {
            this.resource = resource;
            this.item = item;
            this.fluid = fluid;
            this.chemical = chemical;
            this.amount = amount;
            this.minAmount = amount;
        }

        private void appendSnapshots(List<IngredientArrayData.Choice> resolved, HolderLookup.Provider registries, SnapshotUse use) {
            if (ingredient == null) {
                resolved.add(snapshot(Optional.ofNullable(item), "exact"));
                return;
            }
            if (use == SnapshotUse.INPUT) {
                resolved.add(
                        new IngredientArrayData.Choice(
                                resource,
                                RecipeStackPrototype.of(Optional.empty(), Optional.empty()),
                                Optional.empty(),
                                amount,
                                chance,
                                Optional.ofNullable(checker),
                                modifiers,
                                minAmount,
                                amount,
                                "item",
                                Optional.of(RecipeItemIngredients.capture(ingredient)),
                                allocation));
            } else {
                resolved.add(snapshot(Optional.of(itemCandidates(ingredient, registries).getFirst()), "exact"));
            }
        }

        private IngredientArrayData.Choice snapshot(Optional<ItemStack> prototype, String match) {
            return new IngredientArrayData.Choice(
                    resource,
                    prototype,
                    Optional.ofNullable(fluid),
                    Optional.ofNullable(chemical),
                    amount,
                    chance,
                    Optional.ofNullable(checker),
                    modifiers,
                    minAmount,
                    amount,
                    match).withAllocation(allocation);
        }
    }

    static List<ItemStack> itemCandidates(Ingredient ingredient, HolderLookup.Provider registries) {
        var items = new TreeMap<ResourceLocation, ItemStack>();
        collectItems(ingredient, registries, items, Collections.newSetFromMap(new IdentityHashMap<>()), 0);
        if (items.isEmpty()) {
            throw new IllegalArgumentException("Item ingredients need at least one resolved native item candidates");
        }

        return List.copyOf(items.values());
    }

    static Ingredient tagIngredient(String tag) {
        if (tag == null || !tag.startsWith("#")) {
            throw new IllegalArgumentException("An item tag must start with #");
        }
        return Ingredient
                .of(TagKey.create(Registries.ITEM, KubeJSRecipeArguments.identifier(tag.substring(1), "item tag")));
    }

    private static void collectItems(Ingredient ingredient, HolderLookup.Provider registries, Map<ResourceLocation, ItemStack> items, Set<Ingredient> active, int depth) {
        if (depth > 16 || !active.add(ingredient)) {
            throw new IllegalArgumentException("Item ingredients cannot be cyclic or deeply nested");
        }
        try {
            if (ingredient.getCustomIngredient() instanceof CompoundIngredient compound) {
                for (var child : compound.children()) {
                    collectItems(child, registries, items, active, depth + 1);
                }
                return;
            }
            if (ingredient.isCustom()) {
                throw new IllegalArgumentException("Custom item predicates require their own native recipe resource");
            }
            for (var value : ingredient.getValues()) {
                if (value instanceof Ingredient.ItemValue item) {
                    var stack = item.item();
                    if (!stack.isEmpty()) {
                        items.putIfAbsent(BuiltInRegistries.ITEM.getKey(stack.getItem()), stack.copyWithCount(1));
                    }
                } else if (value instanceof Ingredient.TagValue tag) {
                    if (registries == null) {
                        throw new IllegalStateException("Tag ingredients require an active recipe registry context");
                    }
                    registries.lookupOrThrow(Registries.ITEM).get(tag.tag())
                            .orElseThrow(() -> new IllegalArgumentException("Unknown item tag " + tag.tag().location())).stream()
                            .forEach(
                                    holder -> items
                                            .putIfAbsent(BuiltInRegistries.ITEM.getKey(holder.value()), new ItemStack(holder.value())));
                } else {
                    throw new IllegalArgumentException("Unknown native ingredient value");
                }
            }
        } finally {
            active.remove(ingredient);
        }
    }
}
