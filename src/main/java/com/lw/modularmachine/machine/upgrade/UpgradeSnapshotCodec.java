package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.upgrade.UpgradeModifierRule;
import com.lw.modularmachine.api.upgrade.UpgradeRatio;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.recipe.ModifierSequence;
import com.lw.modularmachine.util.NbtText;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Strict bounded NBT codec for a published factory upgrade snapshot. */
public final class UpgradeSnapshotCodec {

    private UpgradeSnapshotCodec() {}

    public static CompoundTag write(UpgradeSnapshot snapshot) {
        if (snapshot == null) {
            throw new IllegalArgumentException("Missing factory upgrade snapshot");
        }
        var tag = new CompoundTag();
        boolean sources = snapshot.speed().hasSource();
        tag.putInt("schema", sources ? 4 : 3);
        tag.putLong("revision", snapshot.revision());
        tag.putInt("parallel_limit", snapshot.parallelLimit());
        writeRatio(tag, "speed", snapshot.speed());
        writeRatio(tag, "energy", snapshot.energy());
        writeRatio(tag, "fluid", snapshot.fluid());
        tag.put("recipe_modifiers", writeBlocks(snapshot.unkeyedRecipeModifiers()));
        var keyed = new ListTag();
        for (var rule : snapshot.fixedModifiers()) {
            var saved = new CompoundTag();
            saved.putBoolean("stack_able", rule.stackAble());
            saved.put("modifier_key", NbtText.encode(rule.modifierKey()));
            saved.putInt("applications", rule.applications());
            saved.put("modifier", writeRule(rule.modifier()));
            keyed.add(saved);
        }
        tag.put("fixed_modifiers", keyed);
        return tag;
    }

    private static void writeRatio(CompoundTag tag, String name, UpgradeRatio ratio) {
        if (!ratio.hasSource()) {
            // Preserve a legacy snapshot as effective only, including after a resave.
            tag.putInt(name + "_num", ratio.numerator());
            tag.putInt(name + "_den", ratio.denominator());
            return;
        }
        var factors = ratio.sourceFactors();
        // A count followed by fixed triples (base, exponent high, exponent low).
        // No compound allocation per base and no second copy of the effective value.
        int[] data = new int[1 + 3 * factors.size()];
        data[0] = factors.size();
        int index = 1;
        for (var factor : factors) {
            data[index++] = factor.base();
            data[index++] = (int) (factor.power() >>> 32);
            data[index++] = (int) factor.power();
        }
        tag.putIntArray(name, data);
    }

    private static List<UpgradeRatio.Factor> readFactors(CompoundTag tag, String name) {
        int[] data = tag.getIntArray(name);
        if (data.length == 0 || data[0] < 0 || data[0] > UpgradeRatio.MAX_FACTORS || data.length != 1 + 3 * data[0]) {
            throw new IllegalArgumentException("Invalid upgrade factor count for " + name);
        }
        var result = new ArrayList<UpgradeRatio.Factor>(data[0]);
        int previous = 1;
        for (int i = 1; i < data.length; i += 3) {
            if (data[i] <= previous) {
                throw new IllegalArgumentException("Duplicate or unordered upgrade factor for " + name);
            }
            long power = ((long) data[i + 1] << 32) | Integer.toUnsignedLong(data[i + 2]);
            result.add(new UpgradeRatio.Factor(data[i], power));
            previous = data[i];
        }

        return result;
    }

    private static UpgradeRatio legacy(CompoundTag tag, String name) {
        if (!tag.contains(name + "_num", Tag.TAG_INT) || !tag.contains(name + "_den", Tag.TAG_INT)) {
            throw new IllegalArgumentException("Missing legacy upgrade fraction for " + name);
        }
        return UpgradeRatio.legacyFraction(tag.getInt(name + "_num"), tag.getInt(name + "_den"));
    }

    public static UpgradeSnapshot read(CompoundTag tag) {
        if (tag == null || !tag.contains("schema", Tag.TAG_INT) || tag.getInt("schema") < 2 || tag.getInt("schema") > 4 || !tag.contains("revision", Tag.TAG_LONG) || !tag.contains("parallel_limit", Tag.TAG_INT) || tag.getLong("revision") < 0 || tag.getInt("parallel_limit") < 1 || !tag.contains("recipe_modifiers", Tag.TAG_LIST) || !tag.contains("fixed_modifiers", Tag.TAG_LIST)) {
            throw new IllegalArgumentException("Incomplete factory upgrade snapshot");
        }
        var savedRules = (ListTag) tag.get("recipe_modifiers");
        if (!savedRules.isEmpty() && savedRules.getElementType() != Tag.TAG_COMPOUND) {
            throw new IllegalArgumentException("Invalid saved recipe modifier list");
        }
        var rules = readBlocks(savedRules, tag.getInt("schema") == 2);
        var savedKeyed = (ListTag) tag.get("fixed_modifiers");
        if (!savedKeyed.isEmpty() && savedKeyed.getElementType() != Tag.TAG_COMPOUND) {
            throw new IllegalArgumentException("Invalid saved keyed upgrade modifier list");
        }
        var keyed = new ArrayList<UpgradeModifierRule>();
        var keys = new HashSet<String>();
        for (var element : savedKeyed) {
            var rule = (CompoundTag) element;
            String key = NbtText.decode(rule.get("modifier_key"));
            if (!rule.getAllKeys().equals(Set.of("stack_able", "modifier_key", "applications", "modifier")) || !rule.contains("stack_able", Tag.TAG_BYTE) || rule.getByte("stack_able") < 0 || rule.getByte("stack_able") > 1 || !keys.add(key) || !rule.contains("applications", Tag.TAG_INT) || !rule.contains("modifier", Tag.TAG_COMPOUND)) {
                throw new IllegalArgumentException("Invalid saved keyed upgrade modifier");
            }
            keyed.add(
                    new UpgradeModifierRule(
                            rule.getBoolean("stack_able"),
                            key,
                            readRule(rule.getCompound("modifier")),
                            rule.getInt("applications")));
        }

        long revision = tag.getLong("revision");
        int parallel = tag.getInt("parallel_limit");
        if (tag.getInt("schema") < 4) {
            return new UpgradeSnapshot(
                    revision,
                    parallel,
                    legacy(tag, "speed"),
                    legacy(tag, "energy"),
                    legacy(tag, "fluid"),
                    rules,
                    keyed);
        }
        if (!tag.getAllKeys().equals(
                Set.of(
                        "schema",
                        "revision",
                        "parallel_limit",
                        "speed",
                        "energy",
                        "fluid",
                        "recipe_modifiers",
                        "fixed_modifiers"))) {
            throw new IllegalArgumentException("Unexpected upgrade snapshot fields");
        }
        // Validate all three lengths and source records before any exponentiation.
        var speed = readFactors(tag, "speed");
        var energy = readFactors(tag, "energy");
        var fluid = readFactors(tag, "fluid");

        return new UpgradeSnapshot(
                revision,
                parallel,
                UpgradeRatio.restore(speed),
                UpgradeRatio.restore(energy),
                UpgradeRatio.restore(fluid),
                rules,
                keyed);
    }

    private static ListTag writeBlocks(List<RecipeModifier> rules) {
        var list = new ListTag();
        for (var block : ModifierSequence.blocks(rules)) {
            var entry = new CompoundTag();
            entry.putInt("repeat", block.count());
            if (block.rules() instanceof ModifierSequence) {
                entry.put("blocks", writeBlocks(block.rules()));
            } else {
                var values = new ListTag();
                for (var rule : block.rules()) {
                    values.add(writeRule(rule));
                }
                entry.put("rules", values);
            }
            list.add(entry);
        }
        return list;
    }

    private static List<RecipeModifier> readBlocks(ListTag list, boolean legacy) {
        if (legacy) {
            var rules = new ArrayList<RecipeModifier>();
            for (var element : list) {
                rules.add(readRule((CompoundTag) element));
            }
            return rules;
        }
        var result = new ModifierSequence.Builder();
        for (var element : list) {
            var block = (CompoundTag) element;
            boolean nested = block.contains("blocks");
            String name = nested ? "blocks" : "rules";
            if (!block.getAllKeys().equals(Set.of("repeat", name)) || !block.contains("repeat", Tag.TAG_INT) || !(block.get(name) instanceof ListTag values) || values.isEmpty() || values.getElementType() != Tag.TAG_COMPOUND) {
                throw new IllegalArgumentException("Invalid stored modifier block");
            }
            result.append(ModifierSequence.repeat(readBlocks(values, !nested), block.getInt("repeat")));
        }
        return result.build();
    }

    private static CompoundTag writeRule(RecipeModifier rule) {
        var saved = new CompoundTag();
        saved.putString("target", rule.target().serialized());
        saved.putString("io", rule.io().serialized());
        saved.putString("operation", rule.operation().serialized());
        saved.putDouble("value", rule.value());
        saved.putBoolean("affect_chance", rule.affectChance());
        return saved;
    }

    private static RecipeModifier readRule(CompoundTag rule) {
        if (!rule.getAllKeys().equals(Set.of("target", "io", "operation", "value", "affect_chance")) || !rule.contains("target", Tag.TAG_STRING) || !rule.contains("io", Tag.TAG_STRING) || !rule.contains("operation", Tag.TAG_STRING) || !rule.contains("value", Tag.TAG_DOUBLE) || !rule.contains("affect_chance", Tag.TAG_BYTE) || rule.getByte("affect_chance") < 0 || rule.getByte("affect_chance") > 1) {
            throw new IllegalArgumentException("Invalid saved recipe modifier");
        }
        return new RecipeModifier(
                RecipeModifier.Target.parse(rule.getString("target")),
                RecipeModifier.Io.parse(rule.getString("io")),
                RecipeModifier.Operation.parse(rule.getString("operation")),
                rule.getDouble("value"),
                rule.getBoolean("affect_chance"));
    }
}
