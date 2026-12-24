package com.lw.modularmachine.machine.recipe.ingredient;

import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.Objects;
import java.util.Optional;

/**
 * Item resource identity, with an explicit item-only input mode. Physical slot
 * keys and output keys retain exact components; prototypes are never exposed.
 */
public final class ItemResourceKey {

    private final ItemStack prototype;
    private final int hash;
    private final int componentsHash;
    private final int maxStackSize;
    private final String selector;
    private final boolean ignoresComponents;
    private final ItemInputMatcher matcher;

    private ItemResourceKey(ItemStack stack, String selector) {
        if (stack.isEmpty()) {
            throw new IllegalArgumentException("Empty stacks do not have a resource key");
        }
        prototype = stack;
        maxStackSize = prototype.getMaxStackSize();
        if (maxStackSize <= 0) {
            throw new IllegalArgumentException("Invalid component-aware stack limit");
        }
        this.selector = ResourceSelector.require(selector);
        ignoresComponents = false;
        matcher = null;
        componentsHash = prototype.getComponents().hashCode();
        hash = 31 * (31 * System.identityHashCode(prototype.getItem()) + componentsHash) + selector.hashCode();
    }

    private ItemResourceKey(ItemResourceKey source, String selector, boolean ignoresComponents) {
        prototype = source.prototype;
        maxStackSize = source.maxStackSize;
        this.selector = ResourceSelector.require(selector);
        this.ignoresComponents = ignoresComponents;
        matcher = source.matcher;
        componentsHash = source.componentsHash;
        int keyHash = 31 * (31 * System
                .identityHashCode(prototype.getItem()) + (ignoresComponents ? 0 : componentsHash)) + selector.hashCode();
        if (ignoresComponents) {
            keyHash++;
        }
        hash = keyHash;
    }

    private ItemResourceKey(ItemInputMatcher matcher, String selector) {
        this.matcher = Objects.requireNonNull(matcher, "matcher");
        this.selector = ResourceSelector.require(selector);
        prototype = null;
        maxStackSize = 64;
        ignoresComponents = false;
        componentsHash = 0;
        hash = 31 * matcher.hashCode() + selector.hashCode();
    }

    /**
     * Complete equality is retained for exact members; item members ignore
     * components.
     */
    public boolean matchesKey(ItemResourceKey physical) {
        return selector.equals(physical.selector) && matchesValue(physical);
    }

    /**
     * Value matching for an already selector-qualified, detached choice domain.
     * Internal cross-package access for recipe orchestration.
     */
    public boolean matchesValue(ItemResourceKey physical) {
        if (physical.matcher != null || physical.ignoresComponents) {
            return false;
        }
        if (matcher != null) {
            return matcher.matches(physical.prototype);
        }
        if (ignoresComponents) {
            return prototype.is(physical.prototype.getItem());
        }

        return ItemStack.isSameItemSameComponents(prototype, physical.prototype);
    }

    /** A necessary-count alias. It cannot identify a debit or an output stack. */
    public static ItemResourceKey ofMatcher(ItemInputMatcher matcher, String selector) {
        return new ItemResourceKey(matcher, selector);
    }

    /** Private detached comparison key for a catalog's exact-condition lookup. */
    public static ItemResourceKey exactMatcherKey(ItemInputMatcher.Exact matcher, String selector) {
        var captured = (ItemInputMatcher.Exact) matcher.capture(NbtOps.INSTANCE);
        return new ItemResourceKey(captured.prototype().item().orElseThrow(), selector);
    }

    public Optional<ItemInputMatcher> matcher() {
        return Optional.ofNullable(matcher);
    }

    public boolean logicalMatcher() {
        return matcher != null;
    }

    /**
     * Converts an input key into the bounded matcher language used by catalog
     * compilation.
     */
    public ItemInputMatcher inputMatcher() {
        if (matcher != null) {
            return matcher;
        }
        if (ignoresComponents) {
            return new ItemInputMatcher.ItemId(
                    BuiltInRegistries.ITEM.getKey(prototype.getItem()));
        }
        return new ItemInputMatcher.Exact(prototype.copyWithCount(1));
    }

    /** Item identity of a physical or item-only key; matcher aliases have none. */
    public Item item() {
        if (matcher != null) {
            throw new IllegalStateException("A matcher alias has no single item identity");
        }
        return prototype.getItem();
    }

    /** Tests an immutable declaration without materializing the physical key. */
    public boolean matches(ItemInputMatcher declaration) {
        if (matcher != null) {
            throw new IllegalStateException("A matcher alias is not physical supply");
        }
        return declaration.matches(prototype);
    }

    public ItemResourceKey withSelector(String selector) {
        ResourceSelector.require(selector);

        return this.selector.equals(selector) ? this : matcher == null ? new ItemResourceKey(
                this,
                selector,
                ignoresComponents) : new ItemResourceKey(matcher, selector);
    }

    /** Logical input alias; never use this key as a physical debit or output. */
    public ItemResourceKey ignoringComponents() {
        return ignoresComponents || matcher != null ? this : new ItemResourceKey(this, selector, true);
    }

    public boolean ignoresComponents() {
        return ignoresComponents;
    }

    public String selector() {
        return selector;
    }

    /**
     * Server-thread convenience; registry-aware loaders may supply their captured
     * lookup explicitly.
     */
    public static ItemResourceKey of(ItemStack stack) {
        return of(stack, serverRegistries());
    }

    public static ItemResourceKey of(ItemStack stack, HolderLookup.Provider registries) {
        return new ItemResourceKey(ItemStackSnapshots.detached(stack.copyWithCount(1), registries), "");
    }

    public static ItemResourceKey itemOnlyAlias(ResourceLocation id, String selector) {
        var item = BuiltInRegistries.ITEM.getOptional(id)
                .orElseThrow(() -> new IllegalArgumentException("Unknown item alias: " + id));
        return new ItemResourceKey(new ItemStack(item), selector).ignoringComponents();
    }

    /**
     * Only for private, detached snapshot stacks whose components never escape.
     * Internal cross-package access for recipe orchestration.
     */
    public static ItemResourceKey fromSnapshot(ItemStack stack, String selector) {
        return new ItemResourceKey(stack.copyWithCount(1), selector);
    }

    public int maxStackSize() {
        return maxStackSize;
    }

    public String debugName() {
        if (matcher != null) {
            return matcher + (selector.isEmpty() ? "" : " [" + selector + "]");
        }
        var name = ignoresComponents ? prototype.getItem().toString() + " [match=item]" : prototype.toString();

        return selector.isEmpty() ? name : name + " [" + selector + "]";
    }

    /** Read-only client localization key; no stack materialization is needed. */
    public String descriptionId() {
        return matcher == null ? prototype.getItem().getDescriptionId() : "item.mmcece.ingredient";
    }

    public ItemStack stack(int count) {
        if (matcher != null) {
            throw new IllegalStateException("Matcher aliases cannot be materialized as physical resources");
        }
        if (count < 0 || count > maxStackSize()) {
            throw new IllegalArgumentException("Count exceeds this item's component-aware stack limit");
        }
        return count == 0 ? ItemStack.EMPTY : ItemStackSnapshots.detached(prototype, serverRegistries())
                .copyWithCount(count);
    }

    public boolean matches(ItemStack stack) {
        if (matcher != null) {
            return matcher.matches(stack);
        }
        if (stack.isEmpty()) {
            return false;
        }
        if (ignoresComponents) {
            return stack.is(prototype.getItem());
        }

        return ItemStack.isSameItemSameComponents(prototype, stack);
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof ItemResourceKey key) || !selector.equals(key.selector) || ignoresComponents != key.ignoresComponents) {
            return false;
        }
        if (matcher != null || key.matcher != null) {
            return Objects.equals(matcher, key.matcher);
        }
        if (ignoresComponents) {
            return prototype.is(key.prototype.getItem());
        }

        return ItemStack.isSameItemSameComponents(prototype, key.prototype);
    }

    @Override
    public int hashCode() {
        return hash;
    }

    @Override
    public String toString() {
        return debugName();
    }

    private static HolderLookup.Provider serverRegistries() {
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || !server.isSameThread()) {
            throw new IllegalStateException("Item key capture/materialization outside server thread");
        }
        return server.registryAccess();
    }
}
