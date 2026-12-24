package com.lw.modularmachine.api.upgrade;

import com.lw.modularmachine.util.math.ExactIntegers;

import net.minecraft.world.item.ItemStack;

import dev.latvian.mods.rhino.util.HideFromJS;

import java.util.Objects;

/** A per-run slot cost for either startup or a paid tick. */
public record UpgradeStartCost(int durability, int consume) {

    /** Accept the original script values before integer coercion. */
    public UpgradeStartCost(ScriptArgument durability, Object consume) {
        this(durability.nonNegativeInt("durability"), ExactIntegers.intValueExact(consume, "consume", 0));
    }

    @HideFromJS
    public UpgradeStartCost {
        if (durability < 0 || consume < 0 || durability > 0 && consume > 0) {
            throw new IllegalArgumentException("Invalid upgrade start cost");
        }
    }

    public boolean present() {
        return durability > 0 || consume > 0;
    }

    public int maxRuns(ItemStack stack) {
        return new Total(durability, consume).maxRuns(stack);
    }

    public ItemStack apply(ItemStack stack, Object runs) {
        return apply(stack, ExactIntegers.intValueExact(runs, "runs", 1));
    }

    @HideFromJS
    public ItemStack apply(ItemStack stack, int runs) {
        return new Total(durability, consume).apply(stack, runs);
    }

    /** Combined obligations on the same physical stack for one run. */
    public record Total(int durability, int consume) {

        public Total {
            if (durability < 0 || consume < 0) {
                throw new IllegalArgumentException("Negative upgrade cost");
            }
        }

        public Total plus(UpgradeStartCost cost) {
            return new Total(Math.addExact(durability, cost.durability()), Math.addExact(consume, cost.consume()));
        }

        public int maxRuns(ItemStack stack) {
            Objects.requireNonNull(stack, "stack");
            int limit = consume == 0 ? Integer.MAX_VALUE : stack.getCount() / consume;
            if (durability == 0) {
                return limit;
            }
            if (stack.getCount() != 1 || !stack.isDamageableItem()) {
                return 0;
            }
            long remaining = Math.max(0L, (long) stack.getMaxDamage() - stack.getDamageValue());
            // A broken tool cannot also pay a separate item consumption in this
            // transaction.
            long payable = consume == 0 ? (remaining + durability - 1) / durability : Math.max(0, remaining - 1) / durability;
            return (int) Math.min(limit, payable);
        }

        public ItemStack apply(ItemStack stack, int runs) {
            if (runs < 1 || runs > maxRuns(stack)) {
                throw new IllegalArgumentException("Upgrade cannot pay requested cost");
            }
            var remaining = stack.getCount() - Math.multiplyExact(consume, runs);
            long damage = stack.getDamageValue() + (long) durability * runs;
            if (remaining == 0 || durability > 0 && damage >= stack.getMaxDamage()) {
                return ItemStack.EMPTY;
            }
            var replacement = stack.copyWithCount(remaining);
            if (durability > 0) {
                replacement.setDamageValue(Math.toIntExact(damage));
            }
            return replacement;
        }
    }
}
