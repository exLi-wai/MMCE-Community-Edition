package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeModifierRule;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.recipe.RecipeModifiers;

import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UpgradeModifierRulesTest {

    private static final RecipeModifier ADD = new RecipeModifier(
            RecipeModifier.Target.DURATION,
            RecipeModifier.Io.INPUT,
            RecipeModifier.Operation.ADD,
            2,
            false);
    private static final RecipeModifier MULTIPLY = new RecipeModifier(
            RecipeModifier.Target.DURATION,
            RecipeModifier.Io.INPUT,
            RecipeModifier.Operation.MULTIPLY,
            0.5,
            false);

    @Test
    void repeatedRulesStayCompactAcrossCompilationAndPersistence() {
        var entry = new UpgradeEntry(id("many"), 0, 1, 1, 1, 1, 1, 1, List.of(ADD));
        var snapshot = entry.multipliedBy(100_000_000).snapshot(0);
        var restored = UpgradeSnapshotCodec.read(UpgradeSnapshotCodec.write(snapshot));
        assertEquals(snapshot, restored);
        assertEquals(200_000_001, new RecipeModifiers(restored.recipeModifiers()).duration(1));
        var repeated = entry.multipliedBy(257).recipeModifiers();
        assertEquals(Collections.nCopies(257, ADD).hashCode(), repeated.hashCode());
        var discounted = keyed("discount", true, "duration", MULTIPLY).multipliedBy(257).snapshot(0);
        assertEquals(1, new RecipeModifiers(discounted.recipeModifiers()).duration(Integer.MAX_VALUE));
    }

    @Test
    void appliesLongDecimalProductsAcrossStacksWithoutIntermediateRounding() {
        var stack = durationFactor("discount", 0.99, 64);
        var extra = durationFactor("extra", 0.99, 1);
        assertEquals(28, duration(List.of(stack, stack)));
        assertEquals(27, duration(List.of(stack, stack, extra)));
        assertEquals(100, duration(List.of(durationFactor("small", 0.99999, 51))));
        assertEquals(100, duration(List.of(durationFactor("small", 0.99999, 52))));
    }

    @Test
    void cancelsDecimalPowersAcrossBusesInEitherOrderAndAfterPersistence() {
        var half = UpgradeCatalog.compile(Collections.nCopies(5, durationFactor("half", 0.5, 64)), 1);
        var twice = UpgradeCatalog.compile(Collections.nCopies(5, durationFactor("twice", 2, 64)), 1);
        for (var buses : List.of(List.of(half, twice), List.of(twice, half))) {
            var snapshot = UpgradeCatalog.compose(buses);
            assertEquals(100, new RecipeModifiers(snapshot.recipeModifiers()).duration(100));
            var restored = UpgradeSnapshotCodec.read(UpgradeSnapshotCodec.write(snapshot));
            assertEquals(100, new RecipeModifiers(restored.recipeModifiers()).duration(100));
        }
    }

    private static UpgradeEntry durationFactor(String name, double value, int count) {
        var factor = new RecipeModifier(
                RecipeModifier.Target.DURATION,
                RecipeModifier.Io.INPUT,
                RecipeModifier.Operation.MULTIPLY,
                value,
                false);
        return new UpgradeEntry(id(name), 0, 1, 1, 1, 1, 1, 1, List.of(factor)).multipliedBy(count);
    }

    private static int duration(List<UpgradeEntry> entries) {
        return new RecipeModifiers(UpgradeCatalog.compile(entries, 1).snapshot().recipeModifiers()).duration(100);
    }

    @Test
    void readsLegacyUnkeyedRulesAndRejectsInvalidRepetitions() {
        var snapshot = new UpgradeEntry(id("saved"), 0, 1, 1, 1, 1, 1, 1, List.of(ADD, MULTIPLY)).snapshot(4);
        var tag = UpgradeSnapshotCodec.write(snapshot);
        var block = tag.getList("recipe_modifiers", Tag.TAG_COMPOUND).getCompound(0);
        block.putInt("repeat", 0);
        assertThrows(IllegalArgumentException.class, () -> UpgradeSnapshotCodec.read(tag));
        tag.putInt("schema", 2);
        for (String name : List.of("speed", "energy", "fluid")) {
            tag.remove(name);
            tag.putInt(name + "_num", 1);
            tag.putInt(name + "_den", 1);
        }
        tag.put("recipe_modifiers", block.get("rules"));
        var restored = UpgradeSnapshotCodec.read(tag);
        assertEquals(snapshot, restored);
        var resaved = UpgradeSnapshotCodec.write(restored);
        assertEquals(3, resaved.getInt("schema"));
        var effectiveOnly = UpgradeSnapshotCodec.read(resaved);
        assertEquals(100, effectiveOnly.energyPerTick(100));
        assertThrows(IllegalArgumentException.class, () -> UpgradeSnapshot.compose(List.of(effectiveOnly, snapshot)));
    }

    @Test
    void legacyRulesContinueRepeatingForEveryItem() {
        var entry = new UpgradeEntry(id("legacy"), 0, 1, 1, 1, 1, 1, 1, List.of(ADD));
        assertEquals(List.of(ADD, ADD, ADD), entry.multipliedBy(3).snapshot(0).recipeModifiers());
    }

    @Test
    void nonStackingKeyedRuleAppliesOnlyOnceForWholeStack() {
        var entry = keyed("fixed", false, "duration", ADD).multipliedBy(64);
        assertEquals(List.of(ADD), entry.snapshot(0).recipeModifiers());
    }

    @Test
    void stackingKeyedRuleRepeatsItsActualOperation() {
        var entry = keyed("stacked", true, "duration", MULTIPLY).multipliedBy(3);
        assertEquals(List.of(MULTIPLY, MULTIPLY, MULTIPLY), entry.snapshot(0).recipeModifiers());
        var compiled = new RecipeModifiers(entry.snapshot(0).recipeModifiers());
        assertEquals(1, compiled.duration(8));
    }

    @Test
    void firstSourceWinsAcrossBusCompositionAndWinnerRemovalRecomputes() {
        var first = UpgradeCatalog.compile(List.of(keyed("a", true, "shared", ADD).multipliedBy(2)), 3).snapshot();
        var second = UpgradeCatalog.compile(List.of(keyed("b", false, "shared", MULTIPLY)), 7).snapshot();
        var composed = UpgradeSnapshot.compose(List.of(first, second));
        assertEquals(List.of(ADD, ADD), composed.recipeModifiers());
        assertEquals(List.of(MULTIPLY), UpgradeSnapshot.compose(List.of(second, first)).recipeModifiers());
        assertEquals(List.of(MULTIPLY), UpgradeSnapshot.compose(List.of(second)).recipeModifiers());
        assertEquals(List.of(ADD, ADD), composed.withRevision(20).recipeModifiers());
    }

    @Test
    void unkeyedRulesAndDifferentKeysRemainIndependent() {
        var entry = new UpgradeEntry(
                id("mixed"),
                0,
                1,
                1,
                1,
                1,
                1,
                1,
                List.of(ADD),
                List.of(new UpgradeModifierRule(false, "first", ADD), new UpgradeModifierRule(false, "second", MULTIPLY)));
        assertEquals(List.of(ADD, ADD, ADD, MULTIPLY), entry.multipliedBy(2).snapshot(0).recipeModifiers());
    }

    @Test
    void snapshotRecoveryPreservesKeysWithoutDoubleApplyingRules() {
        var snapshot = keyed("saved", true, "duration", ADD).multipliedBy(4).snapshot(7);
        var saved = UpgradeSnapshotCodec.write(snapshot);
        var restored = UpgradeSnapshotCodec.read(saved);
        assertEquals(snapshot, restored);
        assertEquals(snapshot.recipeModifiers(), restored.recipeModifiers());
        assertEquals(snapshot.recipeModifiers(), UpgradeSnapshot.compose(List.of(restored, snapshot)).recipeModifiers());
        saved.remove("schema");
        assertThrows(IllegalArgumentException.class, () -> UpgradeSnapshotCodec.read(saved));
    }

    @Test
    void longKeysSurviveBinaryNbtAndStillDeduplicateByTheEntireKey() {
        String prefix = "升".repeat(21844) + "🚀" + "级".repeat(16000);
        var snapshot = keyed("large", true, prefix, ADD).withFixedModifiers(
                List.of(
                        new UpgradeModifierRule(true, prefix + "a", ADD),
                        new UpgradeModifierRule(true, prefix + "b", MULTIPLY),
                        new UpgradeModifierRule(true, prefix + "a", MULTIPLY)))
                .snapshot(7);
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            buffer.writeNbt(UpgradeSnapshotCodec.write(snapshot));
            var restored = UpgradeSnapshotCodec.read(buffer.readNbt());
            assertEquals(List.of(ADD, MULTIPLY), restored.recipeModifiers());
            assertEquals(snapshot, restored);
        } finally {
            buffer.release();
        }
    }

    @Test
    void invalidKeysRejectButStackedRulesSurviveRoundTrip() {
        assertThrows(IllegalArgumentException.class, () -> new UpgradeModifierRule(false, " ", ADD));
        var entry = keyed("too_many", true, "one", ADD).withFixedModifiers(
                List.of(new UpgradeModifierRule(true, "one", ADD), new UpgradeModifierRule(true, "two", ADD)));
        var snapshot = entry.multipliedBy(257).snapshot(0);
        assertEquals(514, snapshot.recipeModifiers().size());
        assertEquals(1029, new RecipeModifiers(snapshot.recipeModifiers()).duration(1));
        assertEquals(snapshot, UpgradeSnapshotCodec.read(UpgradeSnapshotCodec.write(snapshot)));
    }

    private static UpgradeEntry keyed(String name, boolean stackAble, String key, RecipeModifier modifier) {
        return new UpgradeEntry(
                id(name),
                0,
                1,
                1,
                1,
                1,
                1,
                1,
                List.of(),
                List.of(new UpgradeModifierRule(stackAble, key, modifier)));
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("test", path);
    }

    @Test
    void largeModifierSetKeepsEveryRuleAndIgnoresInsignificantZeros() {
        var rules = Collections.nCopies(257, ADD);
        var entry = new UpgradeEntry(id("large"), 0, 1, 1, 1, 1, 1, 1, rules);
        assertEquals(515, new RecipeModifiers(entry.snapshot(0).recipeModifiers()).duration(1));
        var identity = new RecipeModifier(
                RecipeModifier.Target.DURATION,
                RecipeModifier.Io.INPUT,
                RecipeModifier.Operation.MULTIPLY,
                1.0,
                false);
        assertEquals(5, new RecipeModifiers(Collections.nCopies(257, identity)).duration(5));
    }
}
