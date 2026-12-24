package com.lw.modularmachine.api.recipe;

import com.lw.modularmachine.machine.recipe.ingredient.ItemStackSnapshots;
import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import java.util.Objects;
import java.util.Optional;

/**
 * One item requirement with its original quantity, matching and output options.
 */
public final class ItemAmount {

    public static final Codec<ItemAmount> CODEC = RecordCodecBuilder.create(
            instance -> instance
                    .group(
                            ItemStack.SINGLE_ITEM_CODEC.optionalFieldOf("stack").forGetter(
                                    (ItemAmount value) -> value.matcher.isEmpty() ? Optional.of(value.prototype.stack()) : Optional
                                            .empty()),
                            Codec.LONG.fieldOf("amount").forGetter(ItemAmount::amount),
                            RecipeDecimals.PROBABILITY.optionalFieldOf("chance", 1.0D).forGetter(ItemAmount::chance),
                            Codec.STRING.optionalFieldOf("selector", "").forGetter(ItemAmount::selector),
                            Codec.STRING.optionalFieldOf("match").forGetter(
                                    value -> value.matcher.isPresent() || value.match.equals("exact") ? Optional.empty() : Optional
                                            .of(value.match)),
                            ItemStack.SINGLE_ITEM_CODEC.optionalFieldOf("preview_stack", ItemStack.EMPTY)
                                    .forGetter(value -> value.preview.stack()),
                            Codec.BOOL.optionalFieldOf("parallel_unaffected", false).forGetter(ItemAmount::parallelUnaffected),
                            Codec.LONG.optionalFieldOf("min_amount")
                                    .forGetter(value -> value.maxAmount == 0 ? Optional.empty() : Optional.of(value.minAmount)),
                            Codec.LONG.optionalFieldOf("max_amount")
                                    .forGetter(value -> value.maxAmount == 0 ? Optional.empty() : Optional.of(value.maxAmount)),
                            Codec.BOOL.optionalFieldOf("ignore_output_check", false).forGetter(ItemAmount::ignoreOutputCheck),
                            Codec.lazyInitialized(() -> ItemInputMatcher.CODEC).optionalFieldOf("ingredient")
                                    .forGetter(ItemAmount::matcher),
                            ItemAllocationMode.CODEC.optionalFieldOf("allocation", ItemAllocationMode.AUTO)
                                    .forGetter(ItemAmount::allocation),
                            RecipeStackPrototype.COMPONENT_OPS.forGetter(ignored -> NbtOps.INSTANCE))
                    .apply(
                            instance,
                            (stack, amount, chance, selector, match, preview, fixed, min, max, ignored, matcher, allocation, ops) -> decode(
                                    stack,
                                    amount,
                                    chance,
                                    selector,
                                    match,
                                    preview,
                                    fixed,
                                    min,
                                    max,
                                    ignored,
                                    matcher,
                                    allocation).capture(ops)));

    private static ItemAmount decode(Optional<ItemStack> stack, long amount, double chance, String selector, Optional<String> match, ItemStack preview, boolean fixed, Optional<Long> min, Optional<Long> max, boolean ignored, Optional<ItemInputMatcher> matcher, ItemAllocationMode allocation) {
        if (matcher.isPresent() && (stack.isPresent() || match.isPresent())) {
            throw new IllegalArgumentException("Item ingredient is mutually exclusive with stack and match");
        }
        if (matcher.isEmpty() && stack.isEmpty()) {
            throw new IllegalArgumentException("An item row requires stack or ingredient");
        }
        return new ItemAmount(
                stack.map(Prototype::of).orElse(Prototype.EMPTY),
                amount,
                chance,
                selector,
                match.orElse("exact"),
                Prototype.of(preview),
                fixed,
                min.orElse(0L),
                max.orElse(0L),
                ignored,
                matcher,
                allocation);
    }

    /**
     * Capture once with the declaration's registries and decode a private stack for
     * each component-bearing view.
     */
    record Prototype(ItemStack stack, DynamicOps<Tag> ops, Tag encoded) {

        private static final Prototype EMPTY = new Prototype(ItemStack.EMPTY, null, null);

        static Prototype of(ItemStack stack) {
            return stack.isEmpty() ? EMPTY : new Prototype(stack.copy(), null, null);
        }

        boolean needsCapture() {
            return encoded == null && !stack.isEmpty() && !stack.isComponentsPatchEmpty();
        }

        Prototype capture(DynamicOps<Tag> registryOps) {
            if (!needsCapture()) {
                return this;
            }
            var value = ItemStack.SINGLE_ITEM_CODEC.encodeStart(registryOps, stack).getOrThrow(IllegalArgumentException::new)
                    .copy();
            var detached = ItemStack.SINGLE_ITEM_CODEC.parse(registryOps, value.copy())
                    .getOrThrow(IllegalArgumentException::new);
            if (!ItemStack.matches(stack, detached)) {
                throw new IllegalArgumentException("Lossy or nonpersistent recipe item components");
            }
            return new Prototype(detached, registryOps, value);
        }

        ItemStack copy() {
            return encoded == null ? stack.copy() : ItemStack.SINGLE_ITEM_CODEC.parse(ops, encoded.copy())
                    .getOrThrow(IllegalArgumentException::new);
        }
    }

    private final Prototype prototype;
    private final long amount;
    private final double chance;
    private final String selector;
    private final String match;
    private final Prototype preview;
    private final boolean parallelUnaffected;
    private final long minAmount;
    private final long maxAmount;
    private final boolean ignoreOutputCheck;
    private final Optional<ItemInputMatcher> matcher;
    private final ItemAllocationMode allocation;

    public ItemAmount(ItemStack prototype, long amount, double chance, String selector, String match, ItemStack preview, boolean parallelUnaffected, long minAmount, long maxAmount, boolean ignoreOutputCheck) {
        this(Prototype.of(prototype), amount, chance, selector, match, Prototype.of(preview), parallelUnaffected, minAmount,
                maxAmount, ignoreOutputCheck);
    }

    /** A symbolic input needs no unrelated item prototype before tag staging. */
    public ItemAmount(ItemInputMatcher matcher, long amount, double chance, String selector) {
        this(Prototype.EMPTY, amount, chance, selector, "exact", Prototype.EMPTY, false, 0, 0, false,
                Optional.of(Objects.requireNonNull(matcher, "matcher")), ItemAllocationMode.AUTO);
    }

    private ItemAmount(Prototype prototype, long amount, double chance, String selector, String match, Prototype preview, boolean parallelUnaffected, long minAmount, long maxAmount, boolean ignoreOutputCheck) {
        this(prototype, amount, chance, selector, match, preview, parallelUnaffected, minAmount, maxAmount,
                ignoreOutputCheck, Optional.empty(), ItemAllocationMode.AUTO);
    }

    private ItemAmount(Prototype prototype, long amount, double chance, String selector, String match, Prototype preview, boolean parallelUnaffected, long minAmount, long maxAmount, boolean ignoreOutputCheck, Optional<ItemInputMatcher> matcher, ItemAllocationMode allocation) {
        Objects.requireNonNull(matcher, "matcher");
        if (matcher.isEmpty() && (prototype.stack().isEmpty() || prototype.stack().getCount() != 1) || amount <= 0 || !Double.isFinite(chance) || chance < 0 || chance > 1 || !("exact".equals(match) || "item".equals(match)) || !preview.stack().isEmpty() && preview.stack().getCount() != 1 || minAmount < 0 || maxAmount < minAmount || maxAmount > 0 && amount != maxAmount) {
            throw new IllegalArgumentException("Expected one prototype and positive long amount");
        }
        // A matcher is the only matching authority; this cached first member is
        // derived once for legacy display/prototype consumers, never serialized.
        var derived = matcher.map(ItemAmount::firstCandidate).map(Prototype::of).orElse(prototype);
        this.prototype = prototype.encoded() != null && ItemStack.matches(prototype.stack(), derived.stack()) ? prototype : derived;
        this.amount = amount;
        this.chance = chance;
        this.selector = ResourceSelector.require(selector);
        this.match = matcher.isPresent() ? "exact" : match;
        this.preview = preview;
        this.parallelUnaffected = parallelUnaffected;
        this.minAmount = minAmount;
        this.maxAmount = maxAmount;
        this.ignoreOutputCheck = ignoreOutputCheck;
        this.matcher = matcher;
        this.allocation = Objects.requireNonNull(allocation, "allocation");
    }

    private static ItemStack firstCandidate(ItemInputMatcher matcher) {
        if (matcher instanceof ItemInputMatcher.Exact exact) {
            return exact.prototype().item().orElseThrow();
        }
        if (matcher instanceof ItemInputMatcher.ItemId item) {
            return item.candidates().getFirst();
        }
        if (matcher instanceof ItemInputMatcher.Tag tag) {
            return tag.members().isEmpty() ? ItemStack.EMPTY : new ItemInputMatcher.ItemId(tag.members().getFirst())
                    .candidates().getFirst();
        }
        for (var value : ((ItemInputMatcher.AnyOf) matcher).values()) {
            var stack = firstCandidate(value);
            if (!stack.isEmpty()) {
                return stack;
            }
        }
        return ItemStack.EMPTY;
    }

    /**
     * Isolates component-bearing Java builder stacks before publishing or sharing
     * this row.
     */
    public ItemAmount capture(HolderLookup.Provider registries) {
        if (matcher.isEmpty() && !prototype.needsCapture() && !preview.needsCapture()) {
            return this;
        }
        return capture(registries.createSerializationContext(NbtOps.INSTANCE));
    }

    private ItemAmount capture(DynamicOps<Tag> ops) {
        var capturedMatcher = matcher.map(value -> value.capture(ops));
        var captured = prototype.capture(ops);
        var capturedPreview = preview.capture(ops);
        if (captured == prototype && capturedPreview == preview && capturedMatcher.orElse(null) == matcher.orElse(null)) {
            return this;
        }
        return new ItemAmount(
                captured,
                amount,
                chance,
                selector,
                match,
                capturedPreview,
                parallelUnaffected,
                minAmount,
                maxAmount,
                ignoreOutputCheck,
                capturedMatcher,
                allocation);
    }

    public ItemAmount withAmountsAndChance(long amount, double chance, long minAmount, long maxAmount) {
        return new ItemAmount(
                prototype,
                amount,
                chance,
                selector,
                match,
                preview,
                parallelUnaffected,
                minAmount,
                maxAmount,
                ignoreOutputCheck,
                matcher,
                allocation);
    }

    public ItemAmount withParallelUnaffected(boolean fixed) {
        return new ItemAmount(
                prototype,
                amount,
                chance,
                selector,
                match,
                preview,
                fixed,
                minAmount,
                maxAmount,
                ignoreOutputCheck,
                matcher,
                allocation);
    }

    /** The matcher is already resolved against the publishing catalog's tags. */
    public ItemAmount withInputMatcher(ItemInputMatcher matcher, ItemAllocationMode allocation) {
        return withInputMatcher(Optional.of(matcher), allocation);
    }

    private ItemAmount withInputMatcher(Optional<ItemInputMatcher> matcher, ItemAllocationMode allocation) {
        return new ItemAmount(
                prototype,
                amount,
                chance,
                selector,
                match,
                preview,
                parallelUnaffected,
                minAmount,
                maxAmount,
                ignoreOutputCheck,
                matcher,
                allocation);
    }

    public Optional<ItemInputMatcher> matcher() {
        return matcher;
    }

    public ItemAllocationMode allocation() {
        return allocation;
    }

    public ItemAmount withAllocation(ItemAllocationMode mode) {
        return withInputMatcher(matcher, mode);
    }

    public String match() {
        return match;
    }

    public boolean ignoresComponents() {
        return match.equals("item");
    }

    public String selector() {
        return selector;
    }

    public long amount() {
        return amount;
    }

    public long minimumAmount() {
        return maxAmount == 0 ? amount : minAmount;
    }

    public long minAmount() {
        return minAmount;
    }

    public long maxAmount() {
        return maxAmount;
    }

    public ItemStack previewStack() {
        return preview.copy();
    }

    public double chance() {
        return chance;
    }

    public boolean parallelUnaffected() {
        return parallelUnaffected;
    }

    public boolean ignoreOutputCheck() {
        return ignoreOutputCheck;
    }

    public ItemStack prototype(HolderLookup.Provider registries) {
        return ItemStackSnapshots.detached(prototype.stack(), registries);
    }

    /**
     * Client display copy; it is not an execution prototype or mutable recipe
     * state.
     */
    public ItemStack displayStack() {
        return preview.stack().isEmpty() ? prototype.copy() : preview.copy();
    }

    public ItemStack ingredientStack() {
        return prototype.copy();
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof ItemAmount value && amount == value.amount && chance == value.chance && parallelUnaffected == value.parallelUnaffected && ignoreOutputCheck == value.ignoreOutputCheck && minAmount == value.minAmount && maxAmount == value.maxAmount && selector.equals(value.selector) && match.equals(value.match) && matcher.equals(value.matcher) && allocation == value.allocation && ItemStack.matches(prototype.stack(), value.prototype.stack()) && ItemStack.matches(preview.stack(), value.preview.stack());
    }

    @Override
    public int hashCode() {
        return Objects.hash(
                prototype.stack().getItem(),
                prototype.stack().getComponents(),
                amount,
                chance == 0 ? 0.0D : chance,
                selector,
                match,
                preview.stack().getItem(),
                preview.stack().getComponents(),
                preview.stack().getCount(),
                parallelUnaffected,
                ignoreOutputCheck,
                matcher,
                allocation,
                minAmount,
                maxAmount);
    }
}
