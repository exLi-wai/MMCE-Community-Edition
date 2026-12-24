package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.RecipeModifier;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Internal immutable ordered rule list. Keep repeated declarations compact
 * through catalog lookup and persistence.
 */
public final class ModifierSequence extends AbstractList<RecipeModifier> {

    public record Block(List<RecipeModifier> rules, int count) {

        public Block {
            rules = freeze(rules);
            if (rules.isEmpty() || count < 1)
                throw new IllegalArgumentException("Invalid modifier repetition");
        }
    }

    private final List<Block> blocks;
    private final int[] ends;
    private final int hash;

    private ModifierSequence(List<Block> source) {
        blocks = List.copyOf(source);
        ends = new int[blocks.size()];
        int size = 0, result = 1;
        for (int i = 0; i < blocks.size(); i++) {
            var block = blocks.get(i);
            size = Math.addExact(size, Math.multiplyExact(block.rules().size(), block.count()));
            ends[i] = size;
            // List.hashCode applies h -> 31^length * h + offset. Compose this affine map by
            // squaring.
            int factor = power31(block.rules().size());
            int offset = block.rules().hashCode() - factor;
            for (int times = block.count(); times > 0; times >>>= 1) {
                if ((times & 1) != 0)
                    result = result * factor + offset;
                offset *= factor + 1;
                factor *= factor;
            }
        }
        hash = result;
    }

    private static int power31(int n) {
        int result = 1;
        for (int base = 31; n > 0; n >>>= 1, base *= base)
            if ((n & 1) != 0)
                result *= base;
        return result;
    }

    public static List<RecipeModifier> freeze(List<RecipeModifier> rules) {
        return rules instanceof ModifierSequence ? rules : List.copyOf(rules);
    }

    public static List<Block> blocks(List<RecipeModifier> rules) {
        if (rules instanceof ModifierSequence sequence)
            return sequence.blocks;
        return rules.isEmpty() ? List.of() : List.of(new Block(rules, 1));
    }

    public static List<RecipeModifier> repeat(List<RecipeModifier> rules, int count) {
        if (count < 1)
            throw new IllegalArgumentException("Nonpositive repetition");
        if (rules.isEmpty() || count == 1)
            return freeze(rules);
        if (rules instanceof ModifierSequence sequence && sequence.blocks.size() == 1) {
            var only = sequence.blocks.getFirst();
            return repeat(only.rules(), Math.multiplyExact(count, only.count()));
        }
        return new ModifierSequence(List.of(new Block(rules, count)));
    }

    public static final class Builder {

        private final List<Block> parts = new ArrayList<>();

        public void append(List<RecipeModifier> rules) {
            parts.addAll(blocks(rules));
        }

        public List<RecipeModifier> build() {
            if (parts.isEmpty())
                return List.of();
            if (parts.size() == 1 && parts.getFirst().count() == 1)
                return parts.getFirst().rules();
            return new ModifierSequence(parts);
        }
    }

    @SafeVarargs
    public static List<RecipeModifier> concat(List<RecipeModifier>... groups) {
        var builder = new Builder();
        for (var group : groups)
            builder.append(group);
        return builder.build();
    }

    @Override
    public int hashCode() {
        return hash;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other)
            return true;
        if (other instanceof ModifierSequence that) {
            if (hash != that.hash || size() != that.size())
                return false;
            if (blocks.equals(that.blocks)) {
                return true;
            }
            int left = 0, right = 0;
            for (int start = 0; start < size();) {
                int end = Math.min(ends[left], that.ends[right]);
                var a = blocks.get(left).rules();
                var b = that.blocks.get(right).rules();
                int offsetA = (start - (left == 0 ? 0 : ends[left - 1])) % a.size();
                int offsetB = (start - (right == 0 ? 0 : that.ends[right - 1])) % b.size();
                if (!sameRange(a, offsetA, b, offsetB, end - start)) {
                    return false;
                }
                if (end == ends[left]) {
                    left++;
                }
                if (end == that.ends[right]) {
                    right++;
                }
                start = end;
            }
            return true;
        }
        return super.equals(other);
    }

    // Both ranges are periodic. Agreement for p + q symbols suffices by
    // Fine-Wilf, or just one period if their lengths match. Never accept a
    // matching hash as proof. Descend nested blocks without expanding repeats.
    private static boolean sameRange(List<RecipeModifier> a, int i, List<RecipeModifier> b, int j, int length) {
        if (a == b && i == j) {
            return true;
        }
        int p = a.size(), q = b.size();
        length = (int) Math.min(length, p == q ? p : (long) p + q);
        if (a instanceof ModifierSequence sequence && (p >= q || !(b instanceof ModifierSequence))) {
            return sequence.sameBlocks(i, b, j, length);
        }
        if (b instanceof ModifierSequence sequence) {
            return sequence.sameBlocks(j, a, i, length);
        }
        for (int k = 0; k < length; k++) {
            if (!a.get(i).equals(b.get(j))) {
                return false;
            }
            if (++i == p) {
                i = 0;
            }
            if (++j == q) {
                j = 0;
            }
        }
        return true;
    }

    private boolean sameBlocks(int index, List<RecipeModifier> other, int offset, int length) {
        int block = blockAt(index);
        while (length > 0) {
            var rules = blocks.get(block).rules();
            int local = (index - (block == 0 ? 0 : ends[block - 1])) % rules.size();
            int span = Math.min(length, ends[block] - index);
            if (!sameRange(rules, local, other, offset, span)) {
                return false;
            }
            length -= span;
            offset = (int) (((long) offset + span) % other.size());
            index += span;
            if (++block == blocks.size()) {
                block = 0;
                index = 0;
            }
        }
        return true;
    }

    private int blockAt(int index) {
        int block = Arrays.binarySearch(ends, index + 1);
        return block < 0 ? ~block : block;
    }

    @Override
    public int size() {
        return ends[ends.length - 1];
    }

    @Override
    public RecipeModifier get(int index) {
        Objects.checkIndex(index, size());
        int block = blockAt(index);
        var rules = blocks.get(block).rules();
        return rules.get((index - (block == 0 ? 0 : ends[block - 1])) % rules.size());
    }
}
